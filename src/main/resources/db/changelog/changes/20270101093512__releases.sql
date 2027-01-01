--liquibase formatted sql

-- Releases: every change to the published content of a ruleset creates an immutable, numbered release.
-- A release stores no rule text: the content of release N is rebuilt from the publications and override
-- revisions up to N (see release_rule).

--changeset rule-finder:20270101093512-1-release-tables
-- Numbered 1, 2, 3... per ruleset by create_release, under the ruleset lock. created_at is the date of the
-- release here; the official date of the source document is source_document.published_on.
CREATE TABLE ruleset_release (
    ruleset_id bigint NOT NULL REFERENCES ruleset,
    number     int NOT NULL CHECK (number > 0),
    cause      text NOT NULL
               CHECK (cause IN ('PUBLICATION', 'OVERRIDE_CREATED', 'OVERRIDE_UPDATED', 'OVERRIDE_DELETED')),
    batch_id   bigint UNIQUE REFERENCES import_batch,   -- the published import, for a publication
    rule_key   text,                                    -- the overridden rule, for an override change
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (ruleset_id, number),
    CHECK ((cause = 'PUBLICATION') = (batch_id IS NOT NULL)),
    CHECK ((cause = 'PUBLICATION') = (rule_key IS NULL))
);

-- Every revision of an override, one per override release. A deletion is a revision without a body.
CREATE TABLE rule_override_revision (
    ruleset_id     bigint NOT NULL,
    release_number int NOT NULL,
    rule_key       text NOT NULL,
    body           text,
    reason         text,
    base_hash      text,
    PRIMARY KEY (ruleset_id, release_number),
    FOREIGN KEY (ruleset_id, release_number) REFERENCES ruleset_release (ruleset_id, number),
    CHECK ((body IS NULL) = (reason IS NULL) AND (body IS NULL) = (base_hash IS NULL))
);
CREATE INDEX rule_override_revision_key ON rule_override_revision (ruleset_id, rule_key, release_number);
--rollback DROP TABLE rule_override_revision;
--rollback DROP TABLE ruleset_release;

--changeset rule-finder:20270101093512-2-release-functions splitStatements:false
-- Creates the next release of a ruleset. The row lock on the ruleset serializes releases, so numbers have
-- no gaps or duplicates; publish_batch takes the same lock.
CREATE FUNCTION create_release(p_ruleset bigint, p_cause text, p_batch bigint, p_rule_key text)
RETURNS int
LANGUAGE plpgsql AS $$
DECLARE
    v_number int;
BEGIN
    PERFORM 1 FROM ruleset WHERE id = p_ruleset FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Ruleset % not found', p_ruleset;
    END IF;
    SELECT coalesce(max(number), 0) + 1 INTO v_number FROM ruleset_release WHERE ruleset_id = p_ruleset;
    INSERT INTO ruleset_release (ruleset_id, number, cause, batch_id, rule_key)
    VALUES (p_ruleset, v_number, p_cause, p_batch, p_rule_key);
    RETURN v_number;
END
$$;

-- The effective content of a release, overrides included, with the same columns as current_rule.
-- For each scope, the active import is the one of the latest publication up to the release; for each
-- rule, the override is its latest revision up to the release, unless that revision is a deletion.
CREATE FUNCTION release_rule(p_ruleset bigint, p_release int)
RETURNS TABLE (rule_version_id bigint, ruleset_id bigint, scope text, rule_key text, section text, title text,
               body text, page int, "position" int, content_hash text, source_title text, source_version text,
               published_on date, overridden boolean, override_stale boolean, attributes jsonb, lang regconfig,
               batch_id bigint, effective_hash text)
LANGUAGE sql STABLE AS $$
    WITH active AS (
        SELECT DISTINCT ON (b.scope) b.id, b.scope, b.document_id
        FROM ruleset_release rr
        JOIN import_batch b ON b.id = rr.batch_id
        WHERE rr.ruleset_id = p_ruleset AND rr.number <= p_release
        ORDER BY b.scope, rr.number DESC
    ),
    override AS (
        SELECT DISTINCT ON (v.rule_key) v.rule_key, v.body, v.base_hash
        FROM rule_override_revision v
        WHERE v.ruleset_id = p_ruleset AND v.release_number <= p_release
        ORDER BY v.rule_key, v.release_number DESC
    )
    SELECT r.id, p_ruleset, a.scope, r.rule_key, r.section, r.title,
           coalesce(o.body, r.body),
           r.page, r.position, r.content_hash,
           d.title, d.version, d.published_on,
           o.body IS NOT NULL,
           coalesce(o.base_hash <> r.content_hash, false),
           r.attributes, r.lang, a.id,
           encode(sha256(convert_to(r.title || E'\n' || coalesce(o.body, r.body), 'UTF8')), 'hex')
    FROM active a
    JOIN rule_version r ON r.batch_id = a.id
    JOIN source_document d ON d.id = a.document_id
    LEFT JOIN override o ON o.rule_key = r.rule_key AND o.body IS NOT NULL
$$;

-- The releases in which each published import was active. last_release is null while it still is.
CREATE VIEW batch_activity AS
SELECT rr.ruleset_id, b.scope, rr.batch_id, rr.number AS first_release,
       lead(rr.number) OVER (PARTITION BY rr.ruleset_id, b.scope ORDER BY rr.number) - 1 AS last_release
FROM ruleset_release rr
JOIN import_batch b ON b.id = rr.batch_id;
--rollback DROP VIEW batch_activity;
--rollback DROP FUNCTION release_rule(bigint, int);
--rollback DROP FUNCTION create_release(bigint, text, bigint, text);

--changeset rule-finder:20270101093512-3-backfill-releases
-- Existing publications (superseded ones included) and current overrides become releases, in chronological
-- order. An override is dated by its last update: its earlier texts, and overrides deleted before this
-- migration, were never stored and cannot be recovered.
WITH event AS (
    SELECT b.ruleset_id, coalesce(b.published_at, b.created_at) AS at, 0 AS kind, b.id AS batch_id,
           NULL::text AS rule_key
    FROM import_batch b
    WHERE b.status IN ('PUBLISHED', 'SUPERSEDED')
    UNION ALL
    SELECT o.ruleset_id, o.updated_at, 1, NULL, o.rule_key
    FROM rule_override o
)
INSERT INTO ruleset_release (ruleset_id, number, cause, batch_id, rule_key, created_at)
SELECT ruleset_id,
       row_number() OVER (PARTITION BY ruleset_id ORDER BY at, kind, batch_id, rule_key),
       CASE kind WHEN 0 THEN 'PUBLICATION' ELSE 'OVERRIDE_CREATED' END,
       batch_id, rule_key, at
FROM event;
INSERT INTO rule_override_revision (ruleset_id, release_number, rule_key, body, reason, base_hash)
SELECT rr.ruleset_id, rr.number, o.rule_key, o.body, o.reason, o.base_hash
FROM ruleset_release rr
JOIN rule_override o ON o.ruleset_id = rr.ruleset_id AND o.rule_key = rr.rule_key
WHERE rr.cause = 'OVERRIDE_CREATED';
--rollback DELETE FROM rule_override_revision;
--rollback DELETE FROM ruleset_release;

--changeset rule-finder:20270101093512-4-publish-batch-release splitStatements:false rollbackSplitStatements:false
-- Same as the original procedure, plus the release: created in the same transaction, under the same lock,
-- and the import's published_at is the release date.
CREATE OR REPLACE PROCEDURE publish_batch(p_batch bigint)
LANGUAGE plpgsql AS $$
DECLARE
    v_ruleset  bigint;
    v_scope    text;
    v_conflict text;
    v_release  int;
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

    v_release := create_release(v_ruleset, 'PUBLICATION', p_batch, NULL);

    UPDATE import_batch SET status = 'SUPERSEDED'
    WHERE ruleset_id = v_ruleset AND scope = v_scope AND status = 'PUBLISHED';
    UPDATE import_batch SET status = 'PUBLISHED',
           published_at = (SELECT created_at FROM ruleset_release WHERE ruleset_id = v_ruleset AND number = v_release)
    WHERE id = p_batch;
END
$$;
--rollback CREATE OR REPLACE PROCEDURE publish_batch(p_batch bigint)
--rollback LANGUAGE plpgsql AS $$
--rollback DECLARE
--rollback     v_ruleset  bigint;
--rollback     v_scope    text;
--rollback     v_conflict text;
--rollback BEGIN
--rollback     -- Serializes publications within a ruleset.
--rollback     PERFORM 1 FROM ruleset
--rollback     WHERE id = (SELECT ruleset_id FROM import_batch WHERE id = p_batch) FOR UPDATE;
--rollback
--rollback     SELECT ruleset_id, scope INTO v_ruleset, v_scope FROM import_batch
--rollback     WHERE id = p_batch AND status = 'DRAFT' FOR UPDATE;
--rollback     IF NOT FOUND THEN
--rollback         RAISE EXCEPTION 'Import % not found or already processed', p_batch;
--rollback     END IF;
--rollback     IF NOT EXISTS (SELECT 1 FROM rule_version WHERE batch_id = p_batch) THEN
--rollback         RAISE EXCEPTION 'Import % is empty', p_batch;
--rollback     END IF;
--rollback
--rollback     SELECT n.rule_key INTO v_conflict
--rollback     FROM rule_version n
--rollback     JOIN rule_version r ON r.rule_key = n.rule_key
--rollback     JOIN import_batch b ON b.id = r.batch_id
--rollback     WHERE n.batch_id = p_batch AND b.status = 'PUBLISHED'
--rollback       AND b.ruleset_id = v_ruleset AND b.scope <> v_scope
--rollback     LIMIT 1;
--rollback     IF FOUND THEN
--rollback         RAISE EXCEPTION 'Rule key % is already published in another scope', v_conflict;
--rollback     END IF;
--rollback
--rollback     UPDATE import_batch SET status = 'SUPERSEDED'
--rollback     WHERE ruleset_id = v_ruleset AND scope = v_scope AND status = 'PUBLISHED';
--rollback     UPDATE import_batch SET status = 'PUBLISHED', published_at = now() WHERE id = p_batch;
--rollback END
--rollback $$;

--changeset rule-finder:20270101093512-5-append-only splitStatements:false
-- Published history is append-only. Releases and override revisions never change; a published or
-- superseded import, its rules, references and document are frozen. The only change left to an import
-- is the status switch made by publish_batch (DRAFT -> PUBLISHED -> SUPERSEDED).
CREATE FUNCTION reject_history_change() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Published history is append-only: % on % is not allowed', TG_OP, TG_TABLE_NAME;
END
$$;

CREATE FUNCTION is_published_batch(p_batch bigint) RETURNS boolean
LANGUAGE sql STABLE AS $$
    SELECT EXISTS (SELECT 1 FROM import_batch WHERE id = p_batch AND status IN ('PUBLISHED', 'SUPERSEDED'))
$$;

CREATE FUNCTION guard_import_batch() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status NOT IN ('PUBLISHED', 'SUPERSEDED') THEN
        RETURN CASE TG_OP WHEN 'DELETE' THEN OLD ELSE NEW END;
    END IF;
    IF TG_OP = 'UPDATE' AND OLD.status = 'PUBLISHED' AND NEW.status = 'SUPERSEDED'
       AND (to_jsonb(NEW) - 'status') = (to_jsonb(OLD) - 'status') THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'Published history is append-only: % of published import % is not allowed', TG_OP, OLD.id;
END
$$;

CREATE FUNCTION guard_rule_version() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF is_published_batch(OLD.batch_id) THEN
        RAISE EXCEPTION 'Published history is append-only: % of a published rule is not allowed', TG_OP;
    END IF;
    RETURN CASE TG_OP WHEN 'DELETE' THEN OLD ELSE NEW END;
END
$$;

CREATE FUNCTION guard_rule_reference() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF is_published_batch((SELECT batch_id FROM rule_version WHERE id = OLD.rule_version_id)) THEN
        RAISE EXCEPTION 'Published history is append-only: % of a published reference is not allowed', TG_OP;
    END IF;
    RETURN CASE TG_OP WHEN 'DELETE' THEN OLD ELSE NEW END;
END
$$;

CREATE FUNCTION guard_source_document() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM import_batch WHERE document_id = OLD.id AND status IN ('PUBLISHED', 'SUPERSEDED')) THEN
        RAISE EXCEPTION 'Published history is append-only: % of a published document is not allowed', TG_OP;
    END IF;
    RETURN CASE TG_OP WHEN 'DELETE' THEN OLD ELSE NEW END;
END
$$;

CREATE TRIGGER ruleset_release_append_only BEFORE UPDATE OR DELETE ON ruleset_release
    FOR EACH ROW EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER ruleset_release_no_truncate BEFORE TRUNCATE ON ruleset_release
    FOR EACH STATEMENT EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER rule_override_revision_append_only BEFORE UPDATE OR DELETE ON rule_override_revision
    FOR EACH ROW EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER rule_override_revision_no_truncate BEFORE TRUNCATE ON rule_override_revision
    FOR EACH STATEMENT EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER import_batch_history BEFORE UPDATE OR DELETE ON import_batch
    FOR EACH ROW EXECUTE FUNCTION guard_import_batch();
CREATE TRIGGER rule_version_history BEFORE UPDATE OR DELETE ON rule_version
    FOR EACH ROW EXECUTE FUNCTION guard_rule_version();
CREATE TRIGGER rule_reference_history BEFORE UPDATE OR DELETE ON rule_reference
    FOR EACH ROW EXECUTE FUNCTION guard_rule_reference();
CREATE TRIGGER source_document_history BEFORE UPDATE OR DELETE ON source_document
    FOR EACH ROW EXECUTE FUNCTION guard_source_document();
--rollback DROP TRIGGER source_document_history ON source_document;
--rollback DROP TRIGGER rule_reference_history ON rule_reference;
--rollback DROP TRIGGER rule_version_history ON rule_version;
--rollback DROP TRIGGER import_batch_history ON import_batch;
--rollback DROP TRIGGER rule_override_revision_no_truncate ON rule_override_revision;
--rollback DROP TRIGGER rule_override_revision_append_only ON rule_override_revision;
--rollback DROP TRIGGER ruleset_release_no_truncate ON ruleset_release;
--rollback DROP TRIGGER ruleset_release_append_only ON ruleset_release;
--rollback DROP FUNCTION guard_source_document();
--rollback DROP FUNCTION guard_rule_reference();
--rollback DROP FUNCTION guard_rule_version();
--rollback DROP FUNCTION guard_import_batch();
--rollback DROP FUNCTION is_published_batch(bigint);
--rollback DROP FUNCTION reject_history_change();
