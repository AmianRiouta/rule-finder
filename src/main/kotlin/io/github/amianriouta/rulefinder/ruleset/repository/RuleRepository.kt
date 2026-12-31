package io.github.amianriouta.rulefinder.ruleset.repository

import io.github.amianriouta.rulefinder.config.db.attributes
import io.github.amianriouta.rulefinder.config.db.generated.tables.records.CurrentRuleRecord
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.CURRENT_RULE
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULE_REFERENCE
import io.github.amianriouta.rulefinder.ruleset.model.Rule
import io.github.amianriouta.rulefinder.ruleset.model.RuleSource
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import tools.jackson.databind.json.JsonMapper

@Repository
class RuleRepository(
    private val dsl: DSLContext,
    private val jsonMapper: JsonMapper,
) {
    fun findCurrent(
        rulesetId: Long,
        key: String,
    ): Rule? {
        val record =
            dsl
                .selectFrom(CURRENT_RULE)
                .where(CURRENT_RULE.RULESET_ID.eq(rulesetId).and(CURRENT_RULE.RULE_KEY.eq(key)))
                .fetchOne() ?: return null
        val references =
            dsl
                .select(RULE_REFERENCE.TARGET_KEY)
                .from(RULE_REFERENCE)
                .where(RULE_REFERENCE.RULE_VERSION_ID.eq(record.ruleVersionId))
                .orderBy(RULE_REFERENCE.TARGET_KEY)
                .fetch(RULE_REFERENCE.TARGET_KEY)
                .filterNotNull()
        return record.toRule(references)
    }

    /** Hash of the source text of the published rule, which an override records as its base. */
    fun contentHash(
        rulesetId: Long,
        key: String,
    ): String? =
        dsl
            .select(CURRENT_RULE.CONTENT_HASH)
            .from(CURRENT_RULE)
            .where(CURRENT_RULE.RULESET_ID.eq(rulesetId).and(CURRENT_RULE.RULE_KEY.eq(key)))
            .fetchOne(CURRENT_RULE.CONTENT_HASH)

    private fun CurrentRuleRecord.toRule(references: List<String>) =
        Rule(
            key = ruleKey!!,
            scope = scope!!,
            section = section!!,
            title = title!!,
            body = body!!,
            page = page,
            position = position!!,
            attributes = jsonMapper.attributes(attributes),
            references = references,
            source = RuleSource(sourceTitle!!, sourceVersion, publishedOn),
            overridden = overridden!!,
            overrideStale = overrideStale!!,
        )
}
