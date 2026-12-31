package io.github.amianriouta.rulefinder.publication.repository

import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULE_OVERRIDE
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository

@Repository
class OverrideRepository(
    private val dsl: DSLContext,
) {
    fun upsert(
        rulesetId: Long,
        key: String,
        body: String,
        reason: String,
        baseHash: String,
    ) {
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
    }

    fun delete(
        rulesetId: Long,
        key: String,
    ): Boolean =
        dsl
            .deleteFrom(RULE_OVERRIDE)
            .where(RULE_OVERRIDE.RULESET_ID.eq(rulesetId).and(RULE_OVERRIDE.RULE_KEY.eq(key)))
            .execute() == 1
}
