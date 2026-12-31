package io.github.amianriouta.rulefinder.publication.repository

import io.github.amianriouta.rulefinder.config.db.attributes
import io.github.amianriouta.rulefinder.config.db.generated.routines.references.batchDiff
import io.github.amianriouta.rulefinder.config.db.generated.routines.references.publishBatch
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.IMPORT_BATCH
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULE_OVERRIDE
import io.github.amianriouta.rulefinder.ingestion.model.ImportStatus
import io.github.amianriouta.rulefinder.publication.model.ChangeType
import io.github.amianriouta.rulefinder.publication.model.DiffEntry
import io.github.amianriouta.rulefinder.publication.model.RuleSide
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper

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
        return dsl.selectFrom(batchDiff(batchId)).fetch { row ->
            DiffEntry(
                ruleKey = row.ruleKey!!,
                change = ChangeType.valueOf(row.change!!),
                old = row.oldTitle?.let { RuleSide(it, row.oldBody!!, jsonMapper.attributes(row.oldAttributes)) },
                new = row.newTitle?.let { RuleSide(it, row.newBody!!, jsonMapper.attributes(row.newAttributes)) },
                overridden = row.ruleKey in overridden,
            )
        }
    }

    /** Switches versions atomically; the procedure serializes publications within a ruleset. */
    @Transactional
    fun publish(batchId: Long) = publishBatch(dsl.configuration(), batchId)

    @Transactional
    fun reject(batchId: Long): Boolean =
        dsl
            .update(IMPORT_BATCH)
            .set(IMPORT_BATCH.STATUS, ImportStatus.REJECTED.name)
            .where(IMPORT_BATCH.ID.eq(batchId).and(IMPORT_BATCH.STATUS.eq(ImportStatus.DRAFT.name)))
            .execute() == 1
}
