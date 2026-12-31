package io.github.amianriouta.rulefinder.ask.repository

import io.github.amianriouta.rulefinder.ask.model.ContextRule
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.CURRENT_RULE
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULE_REFERENCE
import io.github.amianriouta.rulefinder.ruleset.model.RuleSource
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

@Repository
class AskRepository(
    private val dsl: DSLContext,
) {
    /** Published rules with their effective text, in the order of [keys]; unknown keys are skipped. */
    fun rules(
        rulesetId: Long,
        keys: Collection<String>,
    ): List<ContextRule> {
        if (keys.isEmpty()) return emptyList()
        val records =
            dsl
                .selectFrom(CURRENT_RULE)
                .where(CURRENT_RULE.RULESET_ID.eq(rulesetId).and(CURRENT_RULE.RULE_KEY.`in`(keys)))
                .fetch()
        val references =
            dsl
                .select(RULE_REFERENCE.RULE_VERSION_ID, RULE_REFERENCE.TARGET_KEY)
                .from(RULE_REFERENCE)
                .where(RULE_REFERENCE.RULE_VERSION_ID.`in`(records.map { it.ruleVersionId }))
                .orderBy(RULE_REFERENCE.TARGET_KEY)
                .fetchGroups(RULE_REFERENCE.RULE_VERSION_ID, RULE_REFERENCE.TARGET_KEY)
        val byKey =
            records.associate { rule ->
                rule.ruleKey!! to
                    ContextRule(
                        key = rule.ruleKey!!,
                        scope = rule.scope!!,
                        section = rule.section!!,
                        title = rule.title!!,
                        body = rule.body!!,
                        page = rule.page,
                        references = references[rule.ruleVersionId].orEmpty().filterNotNull(),
                        source = RuleSource(rule.sourceTitle!!, rule.sourceVersion, rule.publishedOn),
                    )
            }
        return keys.mapNotNull { byKey[it] }
    }
}
