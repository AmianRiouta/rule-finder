package io.github.amianriouta.rulefinder.ruleset.repository

import io.github.amianriouta.rulefinder.config.db.attributes
import io.github.amianriouta.rulefinder.config.db.generated.tables.records.CurrentRuleRecord
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.CURRENT_RULE
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RELEASE_RULE
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULE_REFERENCE
import io.github.amianriouta.rulefinder.release.model.ReleaseRef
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
        release: ReleaseRef,
    ): Rule? =
        dsl
            .selectFrom(CURRENT_RULE)
            .where(CURRENT_RULE.RULESET_ID.eq(rulesetId).and(CURRENT_RULE.RULE_KEY.eq(key)))
            .fetchOne()
            ?.withReferences(release)

    /** The rule as it was in a release, rebuilt from the publications and overrides up to it. */
    fun findAt(
        rulesetId: Long,
        key: String,
        release: ReleaseRef,
    ): Rule? =
        dsl
            .selectFrom(RELEASE_RULE.call(rulesetId, release.number))
            .where(RELEASE_RULE.RULE_KEY.eq(key))
            .fetchOne()
            // Same columns as the view, except the ruleset slug that the rule does not need.
            ?.into(CURRENT_RULE)
            ?.withReferences(release)

    private fun CurrentRuleRecord.withReferences(release: ReleaseRef): Rule {
        val references =
            dsl
                .select(RULE_REFERENCE.TARGET_KEY)
                .from(RULE_REFERENCE)
                .where(RULE_REFERENCE.RULE_VERSION_ID.eq(ruleVersionId))
                .orderBy(RULE_REFERENCE.TARGET_KEY)
                .fetch(RULE_REFERENCE.TARGET_KEY)
                .filterNotNull()
        return toRule(references, release)
    }

    private fun CurrentRuleRecord.toRule(
        references: List<String>,
        release: ReleaseRef,
    ) = Rule(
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
        release = release,
    )
}
