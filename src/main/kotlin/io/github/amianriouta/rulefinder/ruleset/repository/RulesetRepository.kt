package io.github.amianriouta.rulefinder.ruleset.repository

import io.github.amianriouta.rulefinder.config.db.generated.tables.records.RulesetRecord
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.IMPORT_BATCH
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULESET
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULESET_RELEASE
import io.github.amianriouta.rulefinder.ruleset.model.Ruleset
import io.github.amianriouta.rulefinder.ruleset.model.RulesetOverview
import org.jooq.Condition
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

    /** The text search configurations installed in the database, in name order. */
    fun textSearchConfigs(): List<String> =
        dsl
            .select(DSL.field("cfgname::text", String::class.java))
            .from(DSL.table("pg_ts_config"))
            .orderBy(1)
            .fetch { it.value1()!! }

    fun overview(slug: String): RulesetOverview? = overview(RULESET.SLUG.eq(slug)).singleOrNull()

    /** Every ruleset with its number of imports (any status) and its latest release. */
    fun overview(): List<RulesetOverview> = overview(DSL.noCondition())

    private fun overview(condition: Condition): List<RulesetOverview> {
        val imports =
            DSL
                .selectCount()
                .from(IMPORT_BATCH)
                .where(IMPORT_BATCH.RULESET_ID.eq(RULESET.ID))
                .asField<Int>("imports")
        val latest =
            DSL
                .select(DSL.max(RULESET_RELEASE.NUMBER))
                .from(RULESET_RELEASE)
                .where(RULESET_RELEASE.RULESET_ID.eq(RULESET.ID))
                .asField<Int>("latest_release")
        return dsl
            .select(RULESET.asterisk(), imports, latest)
            .from(RULESET)
            .where(condition)
            .orderBy(RULESET.SLUG)
            .fetch { RulesetOverview(it.into(RULESET).toRuleset(), it.get(imports), it.get(latest)) }
    }

    /** Changes the language of a ruleset that has no import yet; false if it has one. */
    fun changeLanguage(
        id: Long,
        defaultLang: String,
    ): Boolean =
        dsl
            .update(RULESET)
            .set(RULESET.DEFAULT_LANG, defaultLang)
            .where(RULESET.ID.eq(id).andNotExists(DSL.selectOne().from(IMPORT_BATCH).where(IMPORT_BATCH.RULESET_ID.eq(id))))
            .execute() == 1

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

    private fun RulesetRecord.toRuleset() = Ruleset(id!!, slug, name, defaultLang!!, createdAt!!)
}
