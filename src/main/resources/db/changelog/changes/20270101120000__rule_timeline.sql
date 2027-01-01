--liquibase formatted sql

--changeset rule-finder:20270101120000-1-rule-timeline splitStatements:false
-- The distinct versions of the rules of a ruleset up to a release: one row per period in which a rule kept
-- the same effective content (title, effective body and attributes). Consecutive releases that did not
-- change it are merged; a rule that was removed and restored has one period before and one after.
-- last_release is null while the version is still in effect at p_upto; removed_in is the release that
-- removed the rule, if the version ended that way. p_key limits the result to one rule (null: all rules).
-- Only publications (of the old and new imports' rules) and override changes can change a rule, so the
-- content is computed at those releases only.
CREATE FUNCTION rule_timeline(p_ruleset bigint, p_upto int, p_key text)
RETURNS TABLE (rule_key text, first_release int, last_release int, removed_in int, rule_version_id bigint,
               title text, body text, attributes jsonb, overridden boolean)
LANGUAGE sql STABLE AS $$
    WITH rel AS (
        SELECT rr.number, rr.batch_id, rr.rule_key
        FROM ruleset_release rr
        WHERE rr.ruleset_id = p_ruleset AND rr.number <= p_upto
    ),
    pub AS (
        SELECT r.number, r.batch_id, b.scope,
               lag(r.batch_id) OVER (PARTITION BY b.scope ORDER BY r.number) AS previous_batch
        FROM rel r
        JOIN import_batch b ON b.id = r.batch_id
    ),
    event AS (
        SELECT p.number, v.rule_key
        FROM pub p
        JOIN rule_version v ON v.batch_id IN (p.batch_id, p.previous_batch)
        WHERE p_key IS NULL OR v.rule_key = p_key
        UNION
        SELECT r.number, r.rule_key
        FROM rel r
        WHERE r.rule_key IS NOT NULL AND (p_key IS NULL OR r.rule_key = p_key)
    ),
    state AS (
        SELECT e.number, e.rule_key, v.id AS rule_version_id, v.title,
               coalesce(o.body, v.body) AS body, v.attributes, o.body IS NOT NULL AS overridden
        FROM event e
        LEFT JOIN LATERAL (
            SELECT rv.id, rv.title, rv.body, rv.attributes
            FROM rule_version rv
            WHERE rv.rule_key = e.rule_key
              AND rv.batch_id IN (SELECT DISTINCT ON (a.scope) a.batch_id
                                  FROM pub a
                                  WHERE a.number <= e.number
                                  ORDER BY a.scope, a.number DESC)
            LIMIT 1
        ) v ON true
        LEFT JOIN LATERAL (
            SELECT ov.body
            FROM rule_override_revision ov
            WHERE ov.ruleset_id = p_ruleset AND ov.rule_key = e.rule_key AND ov.release_number <= e.number
            ORDER BY ov.release_number DESC
            LIMIT 1
        ) o ON v.id IS NOT NULL
    ),
    compared AS (
        SELECT s.*,
               lag(s.rule_version_id IS NOT NULL) OVER w AS was_present,
               lag(s.title) OVER w AS previous_title,
               lag(s.body) OVER w AS previous_body,
               lag(s.attributes) OVER w AS previous_attributes
        FROM state s
        WINDOW w AS (PARTITION BY s.rule_key ORDER BY s.number)
    ),
    -- The releases where a rule appears, disappears or changes content.
    boundary AS (
        SELECT c.*
        FROM compared c
        WHERE (c.was_present IS NULL AND c.rule_version_id IS NOT NULL)
           OR (c.was_present IS NOT NULL AND c.was_present <> (c.rule_version_id IS NOT NULL))
           OR (c.rule_version_id IS NOT NULL AND c.was_present
               AND (c.title, c.body, c.attributes)
                   IS DISTINCT FROM (c.previous_title, c.previous_body, c.previous_attributes))
    ),
    period AS (
        SELECT bd.*,
               lead(bd.number) OVER w AS next_number,
               lead(bd.rule_version_id IS NULL) OVER w AS next_is_removal
        FROM boundary bd
        WINDOW w AS (PARTITION BY bd.rule_key ORDER BY bd.number)
    )
    SELECT pd.rule_key, pd.number, pd.next_number - 1, CASE WHEN pd.next_is_removal THEN pd.next_number END,
           pd.rule_version_id, pd.title, pd.body, pd.attributes, pd.overridden
    FROM period pd
    WHERE pd.rule_version_id IS NOT NULL
$$;

-- The source documents of the imports active in a release, one per scope.
CREATE FUNCTION release_document(p_ruleset bigint, p_release int)
RETURNS TABLE (scope text, batch_id bigint, title text, version text, published_on date)
LANGUAGE sql STABLE AS $$
    SELECT DISTINCT ON (b.scope) b.scope, b.id, d.title, d.version, d.published_on
    FROM ruleset_release rr
    JOIN import_batch b ON b.id = rr.batch_id
    JOIN source_document d ON d.id = b.document_id
    WHERE rr.ruleset_id = p_ruleset AND rr.number <= p_release
    ORDER BY b.scope, rr.number DESC
$$;
--rollback DROP FUNCTION release_document(bigint, int);
--rollback DROP FUNCTION rule_timeline(bigint, int, text);
