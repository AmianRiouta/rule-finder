package io.github.amianriouta.rulefinder.publication.repository

import io.github.amianriouta.rulefinder.config.db.generated.routines.references.createRelease
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.CURRENT_RULE
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULESET
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULE_OVERRIDE
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULE_OVERRIDE_REVISION
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULE_VERSION
import io.github.amianriouta.rulefinder.publication.model.OverrideResult
import io.github.amianriouta.rulefinder.publication.model.OverrideState
import io.github.amianriouta.rulefinder.release.model.ReleaseCause
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional

/**
 * Every change to an override creates a release and an override revision, in the same transaction as the
 * change to the current override, under the ruleset lock that publications take. Revisions are only ever
 * inserted; `rule_override` holds the current state that search, questions and snapshots read.
 */
@Repository
class OverrideRepository(
    private val dsl: DSLContext,
) {
    @Transactional
    fun set(
        rulesetId: Long,
        key: String,
        body: String,
        reason: String,
    ): OverrideResult {
        lock(rulesetId)
        // Read under the lock, so a concurrent publication cannot change the source text in between.
        val baseHash =
            dsl
                .select(CURRENT_RULE.CONTENT_HASH)
                .from(CURRENT_RULE)
                .where(CURRENT_RULE.RULESET_ID.eq(rulesetId).and(CURRENT_RULE.RULE_KEY.eq(key)))
                .fetchOne(CURRENT_RULE.CONTENT_HASH) ?: return OverrideResult.RULE_NOT_FOUND
        val current = find(rulesetId, key)
        if (current != null && current.body == body && current.reason == reason && current.baseHash == baseHash) {
            return OverrideResult.UNCHANGED
        }
        val cause = if (current == null) ReleaseCause.OVERRIDE_CREATED else ReleaseCause.OVERRIDE_UPDATED
        val release = createRelease(dsl.configuration(), rulesetId, cause.name, null, key)!!
        dsl
            .insertInto(RULE_OVERRIDE_REVISION)
            .set(RULE_OVERRIDE_REVISION.RULESET_ID, rulesetId)
            .set(RULE_OVERRIDE_REVISION.RELEASE_NUMBER, release)
            .set(RULE_OVERRIDE_REVISION.RULE_KEY, key)
            .set(RULE_OVERRIDE_REVISION.BODY, body)
            .set(RULE_OVERRIDE_REVISION.REASON, reason)
            .set(RULE_OVERRIDE_REVISION.BASE_HASH, baseHash)
            .execute()
        dsl
            .insertInto(RULE_OVERRIDE)
            .set(RULE_OVERRIDE.RULESET_ID, rulesetId)
            .set(RULE_OVERRIDE.RULE_KEY, key)
            .set(RULE_OVERRIDE.BODY, body)
            .set(RULE_OVERRIDE.REASON, reason)
            .set(RULE_OVERRIDE.BASE_HASH, baseHash)
            .onConflict(RULE_OVERRIDE.RULESET_ID, RULE_OVERRIDE.RULE_KEY)
            .doUpdate()
            .set(RULE_OVERRIDE.BODY, body)
            .set(RULE_OVERRIDE.REASON, reason)
            .set(RULE_OVERRIDE.BASE_HASH, baseHash)
            .set(RULE_OVERRIDE.UPDATED_AT, DSL.currentOffsetDateTime())
            .execute()
        return OverrideResult.SAVED
    }

    /** False when the rule has no override. */
    @Transactional
    fun delete(
        rulesetId: Long,
        key: String,
    ): Boolean {
        lock(rulesetId)
        val deleted =
            dsl
                .deleteFrom(RULE_OVERRIDE)
                .where(RULE_OVERRIDE.RULESET_ID.eq(rulesetId).and(RULE_OVERRIDE.RULE_KEY.eq(key)))
                .execute() == 1
        if (!deleted) return false
        val release = createRelease(dsl.configuration(), rulesetId, ReleaseCause.OVERRIDE_DELETED.name, null, key)!!
        dsl
            .insertInto(RULE_OVERRIDE_REVISION)
            .set(RULE_OVERRIDE_REVISION.RULESET_ID, rulesetId)
            .set(RULE_OVERRIDE_REVISION.RELEASE_NUMBER, release)
            .set(RULE_OVERRIDE_REVISION.RULE_KEY, key)
            .execute()
        return true
    }

    /** The source text of a published rule and its override, or null when the rule is not published. */
    fun state(
        rulesetId: Long,
        key: String,
    ): OverrideState? {
        val source =
            dsl
                .select(RULE_VERSION.BODY, RULE_VERSION.CONTENT_HASH)
                .from(CURRENT_RULE)
                .join(RULE_VERSION)
                .on(RULE_VERSION.ID.eq(CURRENT_RULE.RULE_VERSION_ID))
                .where(CURRENT_RULE.RULESET_ID.eq(rulesetId).and(CURRENT_RULE.RULE_KEY.eq(key)))
                .fetchOne() ?: return null
        val override =
            find(rulesetId, key)?.let {
                OverrideState.CurrentOverride(it.body, it.reason, it.updatedAt!!, it.baseHash != source.value2())
            }
        return OverrideState(source.value1()!!, override)
    }

    private fun lock(rulesetId: Long) {
        dsl
            .select(RULESET.ID)
            .from(RULESET)
            .where(RULESET.ID.eq(rulesetId))
            .forUpdate()
            .execute()
    }

    private fun find(
        rulesetId: Long,
        key: String,
    ) = dsl
        .selectFrom(RULE_OVERRIDE)
        .where(RULE_OVERRIDE.RULESET_ID.eq(rulesetId).and(RULE_OVERRIDE.RULE_KEY.eq(key)))
        .fetchOne()
}
