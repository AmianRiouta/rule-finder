--liquibase formatted sql

--changeset rule-finder:20270102090000-1-import-parsing-and-failed
-- Imports are parsed in the background: PARSING until the rules are saved as a DRAFT, or FAILED with a
-- readable reason. progress is a percentage while parsing. Neither status ever has rules.
-- failure_code says why in a form an interface can translate; failure_reason gives the details.
ALTER TABLE import_batch DROP CONSTRAINT import_batch_status_check;
ALTER TABLE import_batch ADD CONSTRAINT import_batch_status_check
    CHECK (status IN ('PARSING', 'FAILED', 'DRAFT', 'PUBLISHED', 'SUPERSEDED', 'REJECTED'));
ALTER TABLE import_batch
    ADD COLUMN progress smallint CHECK (progress BETWEEN 0 AND 100),
    ADD COLUMN failure_code text,
    ADD COLUMN failure_reason text,
    ADD CONSTRAINT import_batch_failure CHECK (
        (status = 'FAILED') = (failure_code IS NOT NULL) AND (failure_code IS NULL) = (failure_reason IS NULL));
CREATE INDEX import_batch_ruleset ON import_batch (ruleset_id, created_at);
-- The previous schema knows neither status: its imports in progress or failed are removed with their
-- documents. They hold no rules.
--rollback DROP INDEX import_batch_ruleset;
--rollback CREATE TEMPORARY TABLE unparsed_document ON COMMIT DROP AS
--rollback     SELECT document_id AS id FROM import_batch WHERE status IN ('PARSING', 'FAILED');
--rollback DELETE FROM import_batch WHERE status IN ('PARSING', 'FAILED');
--rollback DELETE FROM source_document d USING unparsed_document u
--rollback     WHERE d.id = u.id AND NOT EXISTS (SELECT 1 FROM import_batch b WHERE b.document_id = d.id);
--rollback ALTER TABLE import_batch DROP CONSTRAINT import_batch_failure,
--rollback     DROP COLUMN failure_reason, DROP COLUMN failure_code, DROP COLUMN progress;
--rollback ALTER TABLE import_batch DROP CONSTRAINT import_batch_status_check;
--rollback ALTER TABLE import_batch ADD CONSTRAINT import_batch_status_check
--rollback     CHECK (status IN ('DRAFT', 'PUBLISHED', 'SUPERSEDED', 'REJECTED'));
