--liquibase formatted sql

-- PostgreSQL 16. Place in src/main/resources/db/changelog/changes.
-- Workflow: import (DRAFT) -> review the differences -> publish (PUBLISHED).

--changeset rule-finder:20261231112317-1-tables
-- One ruleset per game, sport or regulation. Everything below belongs to a ruleset.
CREATE TABLE ruleset (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    slug         text NOT NULL UNIQUE CHECK (slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
    name         text NOT NULL,
    default_lang regconfig NOT NULL DEFAULT 'english',
    created_at   timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE source_document (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    ruleset_id   bigint NOT NULL REFERENCES ruleset,
    scope        text NOT NULL,              -- free-form, e.g. 'core', 'appendix', 'expansion:one'
    title        text NOT NULL,
    version      text,
    published_on date,
    sha256       char(64) NOT NULL,
    UNIQUE (ruleset_id, sha256),             -- prevents importing the same file twice
    UNIQUE (id, ruleset_id, scope)
);

CREATE TABLE import_batch (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    document_id  bigint NOT NULL,
    ruleset_id   bigint NOT NULL,
    scope        text NOT NULL,
    status       text NOT NULL DEFAULT 'DRAFT'
                 CHECK (status IN ('DRAFT', 'PUBLISHED', 'SUPERSEDED', 'REJECTED')),
    created_at   timestamptz NOT NULL DEFAULT now(),
    published_at timestamptz,
    FOREIGN KEY (document_id, ruleset_id, scope) REFERENCES source_document (id, ruleset_id, scope)
);
-- Only one published version at a time per ruleset and scope.
CREATE UNIQUE INDEX one_published_per_scope ON import_batch (ruleset_id, scope) WHERE status = 'PUBLISHED';

CREATE TABLE rule_version (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    batch_id     bigint NOT NULL REFERENCES import_batch ON DELETE CASCADE,
    rule_key     text NOT NULL,              -- stable across imports, e.g. 'core.movement'
    section      text NOT NULL,
    title        text NOT NULL,
    body         text NOT NULL,
    page         int,
    position     int NOT NULL,               -- order within the document
    lang         regconfig NOT NULL,        -- usually ruleset.default_lang
    content_hash text GENERATED ALWAYS AS (md5(title || E'\n' || body)) STORED,
    search       tsvector GENERATED ALWAYS AS (
                     setweight(to_tsvector(lang, title), 'A') ||
                     setweight(to_tsvector(lang, body), 'B')) STORED,
    UNIQUE (batch_id, rule_key)
);
CREATE INDEX rule_version_search ON rule_version USING gin (search);

-- "See also" references. target_key has no foreign key: the target may be missing.
CREATE TABLE rule_reference (
    rule_version_id bigint NOT NULL REFERENCES rule_version ON DELETE CASCADE,
    target_key      text NOT NULL,
    PRIMARY KEY (rule_version_id, target_key)
);

-- Manual correction. base_hash = content_hash of the source text being corrected.
CREATE TABLE rule_override (
    ruleset_id bigint NOT NULL REFERENCES ruleset,
    rule_key   text NOT NULL,
    body       text NOT NULL,
    reason     text NOT NULL,
    base_hash  text NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (ruleset_id, rule_key)
);

--rollback DROP TABLE rule_override;
--rollback DROP TABLE rule_reference;
--rollback DROP TABLE rule_version;
--rollback DROP TABLE import_batch;
--rollback DROP TABLE source_document;
--rollback DROP TABLE ruleset;

--changeset rule-finder:20261231112317-2-current-rule-view
-- What clients receive. override_stale: the source changed since the correction.
CREATE VIEW current_rule AS
SELECT r.id AS rule_version_id, b.ruleset_id, s.slug AS ruleset_slug, b.scope, r.rule_key, r.section, r.title,
       coalesce(o.body, r.body) AS body,
       r.page, r.position, r.content_hash,
       d.title AS source_title, d.version AS source_version, d.published_on,
       o.rule_key IS NOT NULL AS overridden,
       coalesce(o.base_hash <> r.content_hash, false) AS override_stale
FROM rule_version r
JOIN import_batch b ON b.id = r.batch_id AND b.status = 'PUBLISHED'
JOIN ruleset s ON s.id = b.ruleset_id
JOIN source_document d ON d.id = b.document_id
LEFT JOIN rule_override o ON o.ruleset_id = b.ruleset_id AND o.rule_key = r.rule_key;

--rollback DROP VIEW current_rule;

--changeset rule-finder:20261231112317-3-batch-diff splitStatements:false
-- Differences between an import and the published version of the same ruleset and scope.
CREATE FUNCTION batch_diff(p_batch bigint)
RETURNS TABLE (rule_key text, change text, old_body text, new_body text)
LANGUAGE sql STABLE AS $$
    WITH target AS (SELECT id, ruleset_id, scope FROM import_batch WHERE id = p_batch),
    n AS (SELECT r.* FROM rule_version r JOIN target t ON r.batch_id = t.id),
    o AS (SELECT r.* FROM rule_version r
          JOIN import_batch b ON b.id = r.batch_id AND b.status = 'PUBLISHED'
          JOIN target t ON t.ruleset_id = b.ruleset_id AND t.scope = b.scope)
    SELECT coalesce(n.rule_key, o.rule_key),
           CASE WHEN o.id IS NULL THEN 'ADDED'
                WHEN n.id IS NULL THEN 'REMOVED' ELSE 'CHANGED' END,
           o.body, n.body
    FROM n FULL JOIN o ON o.rule_key = n.rule_key
    WHERE n.content_hash IS DISTINCT FROM o.content_hash
    ORDER BY 1
$$;

--rollback DROP FUNCTION batch_diff(bigint);

--changeset rule-finder:20261231112317-4-publish-batch splitStatements:false
-- Publishes a draft atomically. A rule key is unique across the published scopes of a ruleset.
CREATE PROCEDURE publish_batch(p_batch bigint)
LANGUAGE plpgsql AS $$
DECLARE
    v_ruleset  bigint;
    v_scope    text;
    v_conflict text;
BEGIN
    -- Serializes publications within a ruleset.
    PERFORM 1 FROM ruleset
    WHERE id = (SELECT ruleset_id FROM import_batch WHERE id = p_batch) FOR UPDATE;

    SELECT ruleset_id, scope INTO v_ruleset, v_scope FROM import_batch
    WHERE id = p_batch AND status = 'DRAFT' FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Import % not found or already processed', p_batch;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM rule_version WHERE batch_id = p_batch) THEN
        RAISE EXCEPTION 'Import % is empty', p_batch;
    END IF;

    SELECT n.rule_key INTO v_conflict
    FROM rule_version n
    JOIN rule_version r ON r.rule_key = n.rule_key
    JOIN import_batch b ON b.id = r.batch_id
    WHERE n.batch_id = p_batch AND b.status = 'PUBLISHED'
      AND b.ruleset_id = v_ruleset AND b.scope <> v_scope
    LIMIT 1;
    IF FOUND THEN
        RAISE EXCEPTION 'Rule key % is already published in another scope', v_conflict;
    END IF;

    UPDATE import_batch SET status = 'SUPERSEDED'
    WHERE ruleset_id = v_ruleset AND scope = v_scope AND status = 'PUBLISHED';
    UPDATE import_batch SET status = 'PUBLISHED', published_at = now() WHERE id = p_batch;
END
$$;
--rollback DROP PROCEDURE publish_batch(bigint);
