package io.github.amianriouta.rulefinder.search.repository

import io.github.amianriouta.rulefinder.config.db.PgSql
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.CURRENT_RULE
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULE_VERSION
import io.github.amianriouta.rulefinder.search.model.SearchCandidate
import org.jooq.Condition
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** Every query reads `current_rule`: only published rules, with their effective text (override included). */
@Repository
class SearchRepository(
    private val dsl: DSLContext,
) {
    private val rule = CURRENT_RULE

    private fun published(
        rulesetId: Long,
        scope: String?,
    ): Condition = rule.RULESET_ID.eq(rulesetId).let { if (scope != null) it.and(rule.SCOPE.eq(scope)) else it }

    /** Keys ranked by full-text relevance, in the language of each rule. */
    fun fullText(
        rulesetId: Long,
        scope: String?,
        query: String,
        limit: Int,
    ): List<String> {
        val vector = PgSql.effectiveSearchVector(rule.OVERRIDDEN, rule.LANG, rule.TITLE, rule.BODY, RULE_VERSION.SEARCH)
        val tsQuery = PgSql.websearchQuery(rule.LANG, query)
        val rank = PgSql.textRank(vector, tsQuery)
        return dsl
            .select(rule.RULE_KEY)
            .from(rule)
            .join(RULE_VERSION)
            .on(RULE_VERSION.ID.eq(rule.RULE_VERSION_ID))
            .where(published(rulesetId, scope))
            .and(PgSql.matches(vector, tsQuery))
            .orderBy(rank.desc(), rule.POSITION)
            .limit(limit)
            .fetch(rule.RULE_KEY)
            .filterNotNull()
    }

    /** Keys whose title resembles the query, typos included. */
    fun titles(
        rulesetId: Long,
        scope: String?,
        query: String,
        minSimilarity: Double,
        limit: Int,
    ): List<String> {
        val similarity = PgSql.wordSimilarity(query, rule.TITLE)
        return dsl
            .select(rule.RULE_KEY)
            .from(rule)
            .where(published(rulesetId, scope))
            .and(similarity.ge(minSimilarity))
            .orderBy(similarity.desc(), rule.POSITION)
            .limit(limit)
            .fetch(rule.RULE_KEY)
            .filterNotNull()
    }

    fun candidates(
        rulesetId: Long,
        keys: Collection<String>,
    ): Map<String, SearchCandidate> {
        if (keys.isEmpty()) return emptyMap()
        return dsl
            .select(rule.RULE_KEY, rule.SCOPE, rule.SECTION, rule.TITLE, rule.PAGE, rule.POSITION, rule.BODY)
            .from(rule)
            .where(rule.RULESET_ID.eq(rulesetId).and(rule.RULE_KEY.`in`(keys)))
            .fetch {
                SearchCandidate(
                    it.value1()!!,
                    it.value2()!!,
                    it.value3()!!,
                    it.value4()!!,
                    it.value5(),
                    it.value6()!!,
                    it.value7()!!,
                )
            }.associateBy { it.key }
    }
}
