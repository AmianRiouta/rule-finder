package io.github.amianriouta.rulefinder.release.repository

import io.github.amianriouta.rulefinder.config.api.Paging
import io.github.amianriouta.rulefinder.config.db.attributes
import io.github.amianriouta.rulefinder.config.db.generated.tables.ReleaseRule
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.IMPORT_BATCH
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RELEASE_RULE
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULESET_RELEASE
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULE_TIMELINE
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULE_VERSION
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.SOURCE_DOCUMENT
import io.github.amianriouta.rulefinder.publication.model.ChangeType
import io.github.amianriouta.rulefinder.release.model.Release
import io.github.amianriouta.rulefinder.release.model.ReleaseCause
import io.github.amianriouta.rulefinder.release.model.ReleaseDocument
import io.github.amianriouta.rulefinder.release.model.ReleaseRef
import io.github.amianriouta.rulefinder.release.model.RuleChange
import io.github.amianriouta.rulefinder.release.model.RuleState
import io.github.amianriouta.rulefinder.release.model.RuleVersion
import io.github.amianriouta.rulefinder.ruleset.model.RuleSource
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

/** How many versions a rule has had up to a release, and the release that made its current version. */
data class VersionStats(
    val versionCount: Int,
    val lastChangedRelease: Int,
)

/**
 * Reads releases. Only published content has releases, so drafts, failed and rejected imports can never
 * appear here. Past content is rebuilt by `release_rule` and `rule_timeline`, never copied.
 */
@Repository
class ReleaseRepository(
    private val dsl: DSLContext,
    private val jsonMapper: JsonMapper,
) {
    fun latest(rulesetId: Long): ReleaseRef? =
        dsl
            .select(RULESET_RELEASE.NUMBER, RULESET_RELEASE.CREATED_AT)
            .from(RULESET_RELEASE)
            .where(RULESET_RELEASE.RULESET_ID.eq(rulesetId))
            .orderBy(RULESET_RELEASE.NUMBER.desc())
            .limit(1)
            .fetchOne { ReleaseRef(it.value1()!!, it.value2()!!) }

    fun find(
        rulesetId: Long,
        number: Int,
    ): ReleaseRef? =
        dsl
            .select(RULESET_RELEASE.NUMBER, RULESET_RELEASE.CREATED_AT)
            .from(RULESET_RELEASE)
            .where(RULESET_RELEASE.RULESET_ID.eq(rulesetId).and(RULESET_RELEASE.NUMBER.eq(number)))
            .fetchOne { ReleaseRef(it.value1()!!, it.value2()!!) }

    /** Newest first. */
    fun list(
        rulesetId: Long,
        paging: Paging,
    ): List<Release> = releases(RULESET_RELEASE.RULESET_ID.eq(rulesetId), paging)

    /** One release with its cause and source document. */
    fun describe(
        rulesetId: Long,
        number: Int,
    ): Release? = releases(RULESET_RELEASE.RULESET_ID.eq(rulesetId).and(RULESET_RELEASE.NUMBER.eq(number)), Paging(0, 1)).singleOrNull()

    private fun releases(
        condition: Condition,
        paging: Paging,
    ): List<Release> =
        dsl
            .select(
                RULESET_RELEASE.NUMBER,
                RULESET_RELEASE.CAUSE,
                RULESET_RELEASE.CREATED_AT,
                RULESET_RELEASE.RULE_KEY,
                IMPORT_BATCH.SCOPE,
                SOURCE_DOCUMENT.TITLE,
                SOURCE_DOCUMENT.VERSION,
                SOURCE_DOCUMENT.PUBLISHED_ON,
            ).from(RULESET_RELEASE)
            .leftJoin(IMPORT_BATCH)
            .on(IMPORT_BATCH.ID.eq(RULESET_RELEASE.BATCH_ID))
            .leftJoin(SOURCE_DOCUMENT)
            .on(SOURCE_DOCUMENT.ID.eq(IMPORT_BATCH.DOCUMENT_ID))
            .where(condition)
            .orderBy(RULESET_RELEASE.NUMBER.desc())
            .limit(paging.size)
            .offset(paging.offset)
            .fetch { row ->
                Release(
                    number = row.get(RULESET_RELEASE.NUMBER)!!,
                    cause = ReleaseCause.valueOf(row.get(RULESET_RELEASE.CAUSE)!!),
                    releasedAt = row.get(RULESET_RELEASE.CREATED_AT)!!,
                    document =
                        row.get(IMPORT_BATCH.SCOPE)?.let {
                            ReleaseDocument(
                                it,
                                row.get(SOURCE_DOCUMENT.TITLE)!!,
                                row.get(SOURCE_DOCUMENT.VERSION),
                                row.get(SOURCE_DOCUMENT.PUBLISHED_ON),
                            )
                        },
                    ruleKey = row.get(RULESET_RELEASE.RULE_KEY),
                )
            }

    fun count(rulesetId: Long): Long = dsl.fetchCount(RULESET_RELEASE, RULESET_RELEASE.RULESET_ID.eq(rulesetId)).toLong()

    /** The rules that differ between release `number - 1` and release `number`, in document order. */
    fun changes(
        rulesetId: Long,
        number: Int,
        paging: Paging,
    ): Pair<List<RuleChange>, Long> {
        val old = RELEASE_RULE.call(rulesetId, number - 1).`as`("old")
        val new = RELEASE_RULE.call(rulesetId, number).`as`("new")
        val total = DSL.count().over().`as`("total")
        val rows =
            dsl
                .select(old.fields().toList() + new.fields().toList() + total)
                .from(old)
                .fullJoin(new)
                .on(old.RULE_KEY.eq(new.RULE_KEY))
                .where(
                    DSL
                        .row(old.EFFECTIVE_HASH, old.ATTRIBUTES)
                        .isDistinctFrom(DSL.row(new.EFFECTIVE_HASH, new.ATTRIBUTES)),
                ).orderBy(
                    DSL.coalesce(new.SCOPE, old.SCOPE),
                    DSL.coalesce(new.POSITION, old.POSITION),
                    DSL.coalesce(new.RULE_KEY, old.RULE_KEY),
                ).limit(paging.size)
                .offset(paging.offset)
                .fetch()
        val changes =
            rows.map { row ->
                val before = state(row, old)
                val after = state(row, new)
                val change =
                    when {
                        before == null -> ChangeType.ADDED
                        after == null -> ChangeType.REMOVED
                        else -> ChangeType.CHANGED
                    }
                RuleChange(row.get(new.RULE_KEY) ?: row.get(old.RULE_KEY)!!, change, before, after)
            }
        // Past the last page there is no row to carry the total.
        val totalItems = rows.firstOrNull()?.get(total)?.toLong() ?: countChanges(rulesetId, number)
        return changes to totalItems
    }

    private fun countChanges(
        rulesetId: Long,
        number: Int,
    ): Long {
        val old = RELEASE_RULE.call(rulesetId, number - 1).`as`("old")
        val new = RELEASE_RULE.call(rulesetId, number).`as`("new")
        return dsl
            .fetchCount(
                dsl
                    .selectOne()
                    .from(old)
                    .fullJoin(new)
                    .on(old.RULE_KEY.eq(new.RULE_KEY))
                    .where(DSL.row(old.EFFECTIVE_HASH, old.ATTRIBUTES).isDistinctFrom(DSL.row(new.EFFECTIVE_HASH, new.ATTRIBUTES))),
            ).toLong()
    }

    private fun state(
        row: Record,
        side: ReleaseRule,
    ): RuleState? {
        row.get(side.RULE_KEY) ?: return null
        return RuleState(
            scope = row.get(side.SCOPE)!!,
            section = row.get(side.SECTION)!!,
            title = row.get(side.TITLE)!!,
            body = row.get(side.BODY)!!,
            page = row.get(side.PAGE),
            attributes = jsonMapper.attributes(row.get(side.ATTRIBUTES)),
            source = RuleSource(row.get(side.SOURCE_TITLE)!!, row.get(side.SOURCE_VERSION), row.get(side.PUBLISHED_ON)),
            overridden = row.get(side.OVERRIDDEN)!!,
        )
    }

    /** The versions of one rule up to a release, newest first. */
    fun history(
        rulesetId: Long,
        key: String,
        upto: Int,
        paging: Paging,
    ): Pair<List<RuleVersion>, Long> {
        val timeline = RULE_TIMELINE.call(rulesetId, upto, key)
        val first = RULESET_RELEASE.`as`("first")
        val removed = RULESET_RELEASE.`as`("removed")
        val total = DSL.count().over().`as`("total")
        val rows =
            dsl
                .select(
                    timeline.FIRST_RELEASE,
                    timeline.LAST_RELEASE,
                    timeline.REMOVED_IN,
                    timeline.TITLE,
                    timeline.BODY,
                    timeline.ATTRIBUTES,
                    timeline.OVERRIDDEN,
                    RULE_VERSION.SECTION,
                    RULE_VERSION.PAGE,
                    IMPORT_BATCH.SCOPE,
                    SOURCE_DOCUMENT.TITLE,
                    SOURCE_DOCUMENT.VERSION,
                    SOURCE_DOCUMENT.PUBLISHED_ON,
                    first.CREATED_AT,
                    removed.CREATED_AT,
                    total,
                ).from(timeline)
                .join(RULE_VERSION)
                .on(RULE_VERSION.ID.eq(timeline.RULE_VERSION_ID))
                .join(IMPORT_BATCH)
                .on(IMPORT_BATCH.ID.eq(RULE_VERSION.BATCH_ID))
                .join(SOURCE_DOCUMENT)
                .on(SOURCE_DOCUMENT.ID.eq(IMPORT_BATCH.DOCUMENT_ID))
                .join(first)
                .on(first.RULESET_ID.eq(rulesetId).and(first.NUMBER.eq(timeline.FIRST_RELEASE)))
                .leftJoin(removed)
                .on(removed.RULESET_ID.eq(rulesetId).and(removed.NUMBER.eq(timeline.REMOVED_IN)))
                .orderBy(timeline.FIRST_RELEASE.desc())
                .limit(paging.size)
                .offset(paging.offset)
                .fetch()
        val versions =
            rows.map { row ->
                val last = row.get(timeline.LAST_RELEASE)
                RuleVersion(
                    title = row.get(timeline.TITLE)!!,
                    body = row.get(timeline.BODY)!!,
                    scope = row.get(IMPORT_BATCH.SCOPE)!!,
                    section = row.get(RULE_VERSION.SECTION)!!,
                    page = row.get(RULE_VERSION.PAGE),
                    attributes = jsonMapper.attributes(row.get(timeline.ATTRIBUTES)),
                    source =
                        RuleSource(
                            row.get(SOURCE_DOCUMENT.TITLE)!!,
                            row.get(SOURCE_DOCUMENT.VERSION),
                            row.get(SOURCE_DOCUMENT.PUBLISHED_ON),
                        ),
                    overridden = row.get(timeline.OVERRIDDEN)!!,
                    firstRelease = row.get(timeline.FIRST_RELEASE)!!,
                    firstReleasedAt = row.get(first.CREATED_AT)!!,
                    lastRelease = last ?: upto,
                    current = last == null,
                    removedInRelease = row.get(timeline.REMOVED_IN),
                    removedAt = row.get(removed.CREATED_AT),
                )
            }
        val totalItems = rows.firstOrNull()?.get(total)?.toLong() ?: dsl.fetchCount(timeline).toLong()
        return versions to totalItems
    }

    /** For each rule in release `upto`: its number of versions so far, and the release of its current version. */
    fun versionStats(
        rulesetId: Long,
        upto: Int,
    ): Map<String, VersionStats> {
        val timeline = RULE_TIMELINE.call(rulesetId, upto, null)
        val current = DSL.max(timeline.FIRST_RELEASE).filterWhere(timeline.LAST_RELEASE.isNull)
        return dsl
            .select(timeline.RULE_KEY, DSL.count(), current)
            .from(timeline)
            .groupBy(timeline.RULE_KEY)
            .having(current.isNotNull)
            .fetch()
            .associate { it.value1()!! to VersionStats(it.value2(), it.value3()!!) }
    }

    /** Creation dates of the releases of a ruleset, by number. */
    fun releaseDates(rulesetId: Long): Map<Int, OffsetDateTime> =
        dsl
            .select(RULESET_RELEASE.NUMBER, RULESET_RELEASE.CREATED_AT)
            .from(RULESET_RELEASE)
            .where(RULESET_RELEASE.RULESET_ID.eq(rulesetId))
            .fetchMap({ it.value1()!! }, { it.value2()!! })
}
