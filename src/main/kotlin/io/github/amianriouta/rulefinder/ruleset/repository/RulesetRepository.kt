package io.github.amianriouta.rulefinder.ruleset.repository

import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULESET
import io.github.amianriouta.rulefinder.ruleset.model.Ruleset
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository

@Repository
class RulesetRepository(
    private val dsl: DSLContext,
) {
    fun findAll(): List<Ruleset> = dsl.selectFrom(RULESET).orderBy(RULESET.SLUG).fetch { it.toRuleset() }

    fun findBySlug(slug: String): Ruleset? = dsl.selectFrom(RULESET).where(RULESET.SLUG.eq(slug)).fetchOne { it.toRuleset() }

    fun existsBySlug(slug: String): Boolean = dsl.fetchExists(RULESET, RULESET.SLUG.eq(slug))

    /** A text search configuration installed in the database, such as `english` or `simple`. */
    fun isTextSearchConfig(name: String): Boolean = dsl.fetchExists(DSL.table("pg_ts_config"), DSL.field("cfgname").eq(name))

    fun insert(
        slug: String,
        name: String,
        defaultLang: String,
    ): Ruleset =
        dsl
            .insertInto(RULESET)
            .set(RULESET.SLUG, slug)
            .set(RULESET.NAME, name)
            .set(RULESET.DEFAULT_LANG, defaultLang)
            .returning()
            .fetchSingle { it.toRuleset() }

    private fun io.github.amianriouta.rulefinder.config.db.generated.tables.records.RulesetRecord.toRuleset() =
        Ruleset(id!!, slug, name, defaultLang!!, createdAt!!)
}
