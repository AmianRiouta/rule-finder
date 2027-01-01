package io.github.amianriouta.rulefinder.snapshot.repository

import io.github.amianriouta.rulefinder.config.db.attributes
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RELEASE_DOCUMENT
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RELEASE_RULE
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULE_REFERENCE
import io.github.amianriouta.rulefinder.release.repository.ReleaseRepository
import io.github.amianriouta.rulefinder.snapshot.model.SnapshotDocument
import io.github.amianriouta.rulefinder.snapshot.model.SnapshotRule
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import tools.jackson.databind.json.JsonMapper

/** The content of one release, rebuilt from its publications and overrides. The latest release is the current content. */
@Repository
class SnapshotRepository(
    private val dsl: DSLContext,
    private val jsonMapper: JsonMapper,
    private val releases: ReleaseRepository,
) {
    fun documents(
        rulesetId: Long,
        release: Int,
    ): List<SnapshotDocument> {
        val document = RELEASE_DOCUMENT.call(rulesetId, release)
        return dsl
            .selectFrom(document)
            .orderBy(document.SCOPE)
            .fetch { SnapshotDocument(it.scope!!, it.title!!, it.version, it.publishedOn) }
    }

    fun rules(
        rulesetId: Long,
        release: Int,
    ): List<SnapshotRule> {
        val rule = RELEASE_RULE.call(rulesetId, release)
        val records = dsl.selectFrom(rule).orderBy(rule.SCOPE, rule.POSITION).fetch()
        val references =
            dsl
                .select(RULE_REFERENCE.RULE_VERSION_ID, RULE_REFERENCE.TARGET_KEY)
                .from(RULE_REFERENCE)
                .where(RULE_REFERENCE.RULE_VERSION_ID.`in`(records.map { it.ruleVersionId }))
                .orderBy(RULE_REFERENCE.TARGET_KEY)
                .fetchGroups(RULE_REFERENCE.RULE_VERSION_ID, RULE_REFERENCE.TARGET_KEY)
        val stats = releases.versionStats(rulesetId, release)
        val dates = releases.releaseDates(rulesetId)
        return records.map { record ->
            val stat = stats.getValue(record.ruleKey!!)
            SnapshotRule(
                key = record.ruleKey!!,
                scope = record.scope!!,
                section = record.section!!,
                title = record.title!!,
                body = record.body!!,
                page = record.page,
                position = record.position!!,
                attributes = jsonMapper.attributes(record.attributes),
                references = references[record.ruleVersionId].orEmpty().filterNotNull(),
                overridden = record.overridden!!,
                versionCount = stat.versionCount,
                lastChangedRelease = stat.lastChangedRelease,
                lastChangedAt = dates.getValue(stat.lastChangedRelease),
            )
        }
    }
}
