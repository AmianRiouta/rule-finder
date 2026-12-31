--liquibase formatted sql

-- Additions to the rules schema: structured attributes, review warnings, search indexes and embeddings.

--changeset rule-finder:20261231120619-1-extensions
-- pgvector for embeddings, pg_trgm for typo-tolerant title matching.
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pg_trgm;
--rollback DROP EXTENSION IF EXISTS pg_trgm;
--rollback DROP EXTENSION IF EXISTS vector;

--changeset rule-finder:20261231120619-2-attributes-and-warnings
-- Free-form structured data attached to a rule, compared in the diff.
ALTER TABLE rule_version
    ADD COLUMN attributes jsonb NOT NULL DEFAULT '{}' CHECK (jsonb_typeof(attributes) = 'object');
CREATE INDEX rule_version_title_trgm ON rule_version USING gin (title gin_trgm_ops);

-- Name of the import profile that produced the batch.
ALTER TABLE import_batch ADD COLUMN profile text;

-- Review warnings: duplicate keys, suspicious lengths, unresolved references.
CREATE TABLE import_warning (
    id       bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    batch_id bigint NOT NULL REFERENCES import_batch ON DELETE CASCADE,
    rule_key text,
    code     text NOT NULL,
    detail   text NOT NULL
);
CREATE INDEX import_warning_batch ON import_warning (batch_id);
--rollback DROP TABLE import_warning;
--rollback ALTER TABLE import_batch DROP COLUMN profile;
--rollback DROP INDEX rule_version_title_trgm;
--rollback ALTER TABLE rule_version DROP COLUMN attributes;

--changeset rule-finder:20261231120619-3-current-rule-effective
-- Adds attributes, language, batch and the hash of the effective text (override included).
CREATE OR REPLACE VIEW current_rule AS
SELECT r.id AS rule_version_id, b.ruleset_id, s.slug AS ruleset_slug, b.scope, r.rule_key, r.section, r.title,
       coalesce(o.body, r.body) AS body,
       r.page, r.position, r.content_hash,
       d.title AS source_title, d.version AS source_version, d.published_on,
       o.rule_key IS NOT NULL AS overridden,
       coalesce(o.base_hash <> r.content_hash, false) AS override_stale,
       r.attributes, r.lang, b.id AS batch_id,
       encode(sha256(convert_to(r.title || E'\n' || coalesce(o.body, r.body), 'UTF8')), 'hex') AS effective_hash
FROM rule_version r
JOIN import_batch b ON b.id = r.batch_id AND b.status = 'PUBLISHED'
JOIN ruleset s ON s.id = b.ruleset_id
JOIN source_document d ON d.id = b.document_id
LEFT JOIN rule_override o ON o.ruleset_id = b.ruleset_id AND o.rule_key = r.rule_key;
--rollback DROP VIEW current_rule;
--rollback CREATE VIEW current_rule AS
--rollback SELECT r.id AS rule_version_id, b.ruleset_id, s.slug AS ruleset_slug, b.scope, r.rule_key, r.section, r.title,
--rollback        coalesce(o.body, r.body) AS body,
--rollback        r.page, r.position, r.content_hash,
--rollback        d.title AS source_title, d.version AS source_version, d.published_on,
--rollback        o.rule_key IS NOT NULL AS overridden,
--rollback        coalesce(o.base_hash <> r.content_hash, false) AS override_stale
--rollback FROM rule_version r
--rollback JOIN import_batch b ON b.id = r.batch_id AND b.status = 'PUBLISHED'
--rollback JOIN ruleset s ON s.id = b.ruleset_id
--rollback JOIN source_document d ON d.id = b.document_id
--rollback LEFT JOIN rule_override o ON o.ruleset_id = b.ruleset_id AND o.rule_key = r.rule_key;

--changeset rule-finder:20261231120619-4-batch-diff-attributes splitStatements:false
-- Same as the original diff, plus titles and attributes: an attribute change alone is a CHANGED row.
DROP FUNCTION batch_diff(bigint);
CREATE FUNCTION batch_diff(p_batch bigint)
RETURNS TABLE (rule_key text, change text, old_title text, new_title text, old_body text, new_body text,
               old_attributes jsonb, new_attributes jsonb)
LANGUAGE sql STABLE AS $$
    WITH target AS (SELECT id, ruleset_id, scope FROM import_batch WHERE id = p_batch),
    n AS (SELECT r.* FROM rule_version r JOIN target t ON r.batch_id = t.id),
    o AS (SELECT r.* FROM rule_version r
          JOIN import_batch b ON b.id = r.batch_id AND b.status = 'PUBLISHED'
          JOIN target t ON t.ruleset_id = b.ruleset_id AND t.scope = b.scope)
    SELECT coalesce(n.rule_key, o.rule_key),
           CASE WHEN o.id IS NULL THEN 'ADDED'
                WHEN n.id IS NULL THEN 'REMOVED' ELSE 'CHANGED' END,
           o.title, n.title, o.body, n.body, o.attributes, n.attributes
    FROM n FULL JOIN o ON o.rule_key = n.rule_key
    WHERE n.content_hash IS DISTINCT FROM o.content_hash
       OR n.attributes IS DISTINCT FROM o.attributes
    ORDER BY 1
$$;
--rollback DROP FUNCTION batch_diff(bigint);
--rollback CREATE FUNCTION batch_diff(p_batch bigint)
--rollback RETURNS TABLE (rule_key text, change text, old_body text, new_body text)
--rollback LANGUAGE sql STABLE AS $$
--rollback     WITH target AS (SELECT id, ruleset_id, scope FROM import_batch WHERE id = p_batch),
--rollback     n AS (SELECT r.* FROM rule_version r JOIN target t ON r.batch_id = t.id),
--rollback     o AS (SELECT r.* FROM rule_version r
--rollback           JOIN import_batch b ON b.id = r.batch_id AND b.status = 'PUBLISHED'
--rollback           JOIN target t ON t.ruleset_id = b.ruleset_id AND t.scope = b.scope)
--rollback     SELECT coalesce(n.rule_key, o.rule_key),
--rollback            CASE WHEN o.id IS NULL THEN 'ADDED'
--rollback                 WHEN n.id IS NULL THEN 'REMOVED' ELSE 'CHANGED' END,
--rollback            o.body, n.body
--rollback     FROM n FULL JOIN o ON o.rule_key = n.rule_key
--rollback     WHERE n.content_hash IS DISTINCT FROM o.content_hash
--rollback     ORDER BY 1
--rollback $$;

--changeset rule-finder:20261231120619-5-rule-embedding
-- Keyed by the hash of the effective text and the model, so unchanged text is embedded once.
-- The dimension must match the configured embedding model (checked at startup).
CREATE TABLE rule_embedding (
    text_hash  char(64) NOT NULL,
    model      text NOT NULL,
    embedding  vector(1024) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (text_hash, model)
);
CREATE INDEX rule_embedding_hnsw ON rule_embedding USING hnsw (embedding vector_cosine_ops);
--rollback DROP TABLE rule_embedding;
