package io.github.amianriouta.rulefinder.publication.repository

import io.github.amianriouta.rulefinder.config.db.attributes
import io.github.amianriouta.rulefinder.config.db.generated.routines.references.batchDiff
import io.github.amianriouta.rulefinder.config.db.generated.routines.references.publishBatch
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.IMPORT_BATCH
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULESET
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULESET_RELEASE
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULE_OVERRIDE
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULE_VERSION
import io.github.amianriouta.rulefinder.ingestion.model.ImportStatus
import io.github.amianriouta.rulefinder.publication.model.ChangeType
import io.github.amianriouta.rulefinder.publication.model.DiffEntry
import io.github.amianriouta.rulefinder.publication.model.RuleSide
import io.github.amianriouta.rulefinder.release.model.ReleaseCause
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

private val DRAFT = IMPORT_BATCH.`as`("draft")

@Repository
class PublicationRepository(
    private val dsl: DSLContext,
    private val jsonMapper: JsonMapper,
) {
    fun rulesetOf(batchId: Long): Long? =
        dsl
            .select(IMPORT_BATCH.RULESET_ID)
            .from(IMPORT_BATCH)
            .where(IMPORT_BATCH.ID.eq(batchId))
            .fetchOne(IMPORT_BATCH.RULESET_ID)

    fun diff(batchId: Long): List<DiffEntry> {
        val rulesetId = rulesetOf(batchId) ?: return emptyList()
        val overridden =
            dsl
                .select(RULE_OVERRIDE.RULE_KEY)
                .from(RULE_OVERRIDE)
                .where(RULE_OVERRIDE.RULESET_ID.eq(rulesetId))
                .fetchSet(RULE_OVERRIDE.RULE_KEY)
        val newPages =
            dsl
                .select(RULE_VERSION.RULE_KEY, RULE_VERSION.PAGE)
                .from(RULE_VERSION)
                .where(RULE_VERSION.BATCH_ID.eq(batchId))
                .fetchMap(RULE_VERSION.RULE_KEY, RULE_VERSION.PAGE)
        val oldPages =
            dsl
                .select(RULE_VERSION.RULE_KEY, RULE_VERSION.PAGE)
                .from(RULE_VERSION)
                .join(IMPORT_BATCH)
                .on(IMPORT_BATCH.ID.eq(RULE_VERSION.BATCH_ID))
                .where(publishedInScopeOf(batchId))
                .fetchMap(RULE_VERSION.RULE_KEY, RULE_VERSION.PAGE)
        return dsl.selectFrom(batchDiff(batchId)).fetch { row ->
            DiffEntry(
                ruleKey = row.ruleKey!!,
                change = ChangeType.valueOf(row.change!!),
                old = row.oldTitle?.let { RuleSide(it, row.oldBody!!, jsonMapper.attributes(row.oldAttributes), oldPages[row.ruleKey]) },
                new = row.newTitle?.let { RuleSide(it, row.newBody!!, jsonMapper.attributes(row.newAttributes), newPages[row.ruleKey]) },
                overridden = row.ruleKey in overridden,
            )
        }
    }

    /** Rules now published in the scope that an import would replace. */
    fun publishedRuleCount(batchId: Long): Int =
        dsl.fetchCount(
            dsl
                .selectOne()
                .from(RULE_VERSION)
                .join(IMPORT_BATCH)
                .on(IMPORT_BATCH.ID.eq(RULE_VERSION.BATCH_ID))
                .where(publishedInScopeOf(batchId)),
        )

    /** The published import of the same ruleset and scope as [batchId]. */
    private fun publishedInScopeOf(batchId: Long) =
        IMPORT_BATCH.STATUS.eq(ImportStatus.PUBLISHED.name).and(
            DSL.row(IMPORT_BATCH.RULESET_ID, IMPORT_BATCH.SCOPE).eq(
                DSL.select(DRAFT.RULESET_ID, DRAFT.SCOPE).from(DRAFT).where(DRAFT.ID.eq(batchId)),
            ),
        )

    /** The latest release of the ruleset of an import, 0 before the first. */
    fun latestRelease(rulesetId: Long): Int =
        dsl
            .select(DSL.coalesce(DSL.max(RULESET_RELEASE.NUMBER), 0))
            .from(RULESET_RELEASE)
            .where(RULESET_RELEASE.RULESET_ID.eq(rulesetId))
            .fetchSingle()
            .value1()!!

    /** Whether the ruleset was published after a moment, such as the creation of a draft. */
    fun publishedAfter(
        rulesetId: Long,
        moment: OffsetDateTime,
    ): Boolean =
        dsl.fetchExists(
            RULESET_RELEASE,
            RULESET_RELEASE.RULESET_ID
                .eq(rulesetId)
                .and(RULESET_RELEASE.CAUSE.eq(ReleaseCause.PUBLICATION.name))
                .and(RULESET_RELEASE.CREATED_AT.gt(moment)),
        )

    /**
     * Switches versions atomically; the procedure serializes publications within a ruleset. With
     * [reviewedRelease], the latest release the reviewer saw, it returns false without publishing when the
     * ruleset was published again since then: the diff changed, and must be reviewed again. The check is made
     * under the ruleset lock, so no publication can slip in between.
     */
    @Transactional
    fun publish(
        batchId: Long,
        reviewedRelease: Int?,
    ): Boolean {
        if (reviewedRelease != null) {
            val rulesetId = rulesetOf(batchId) ?: return false
            dsl
                .select(RULESET.ID)
                .from(RULESET)
                .where(RULESET.ID.eq(rulesetId))
                .forUpdate()
                .execute()
            val publishedSince =
                dsl.fetchExists(
                    RULESET_RELEASE,
                    RULESET_RELEASE.RULESET_ID
                        .eq(rulesetId)
                        .and(RULESET_RELEASE.CAUSE.eq(ReleaseCause.PUBLICATION.name))
                        .and(RULESET_RELEASE.NUMBER.gt(reviewedRelease)),
                )
            if (publishedSince) return false
        }
        publishBatch(dsl.configuration(), batchId)
        return true
    }

    @Transactional
    fun reject(batchId: Long): Boolean =
        dsl
            .update(IMPORT_BATCH)
            .set(IMPORT_BATCH.STATUS, ImportStatus.REJECTED.name)
            .where(IMPORT_BATCH.ID.eq(batchId).and(IMPORT_BATCH.STATUS.eq(ImportStatus.DRAFT.name)))
            .execute() == 1
}
