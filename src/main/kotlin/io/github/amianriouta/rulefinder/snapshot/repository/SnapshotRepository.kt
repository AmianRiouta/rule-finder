package io.github.amianriouta.rulefinder.snapshot.repository

import io.github.amianriouta.rulefinder.config.db.attributes
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.CURRENT_RULE
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.IMPORT_BATCH
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULE_OVERRIDE
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULE_REFERENCE
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.SOURCE_DOCUMENT
import io.github.amianriouta.rulefinder.ingestion.model.ImportStatus
import io.github.amianriouta.rulefinder.snapshot.model.SnapshotDocument
import io.github.amianriouta.rulefinder.snapshot.model.SnapshotRule
import io.github.amianriouta.rulefinder.snapshot.model.VersionInputs
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import tools.jackson.databind.json.JsonMapper

@Repository
class SnapshotRepository(
    private val dsl: DSLContext,
    private val jsonMapper: JsonMapper,
) {
    fun versionInputs(rulesetId: Long): VersionInputs {
        val batches =
            dsl
                .select(IMPORT_BATCH.SCOPE, IMPORT_BATCH.ID)
                .from(IMPORT_BATCH)
                .where(IMPORT_BATCH.RULESET_ID.eq(rulesetId).and(IMPORT_BATCH.STATUS.eq(ImportStatus.PUBLISHED.name)))
                .orderBy(IMPORT_BATCH.SCOPE)
                .fetch { it.value1()!! to it.value2()!! }
        val overrides =
            dsl
                .select(RULE_OVERRIDE.RULE_KEY, RULE_OVERRIDE.UPDATED_AT, RULE_OVERRIDE.BODY)
                .from(RULE_OVERRIDE)
                .where(RULE_OVERRIDE.RULESET_ID.eq(rulesetId))
                .orderBy(RULE_OVERRIDE.RULE_KEY)
                .fetch { VersionInputs.OverrideStamp(it.value1()!!, it.value2()!!, it.value3()!!) }
        return VersionInputs(batches, overrides)
    }

    fun documents(rulesetId: Long): List<SnapshotDocument> =
        dsl
            .select(IMPORT_BATCH.SCOPE, SOURCE_DOCUMENT.TITLE, SOURCE_DOCUMENT.VERSION, SOURCE_DOCUMENT.PUBLISHED_ON)
            .from(IMPORT_BATCH)
            .join(SOURCE_DOCUMENT)
            .on(SOURCE_DOCUMENT.ID.eq(IMPORT_BATCH.DOCUMENT_ID))
            .where(IMPORT_BATCH.RULESET_ID.eq(rulesetId).and(IMPORT_BATCH.STATUS.eq(ImportStatus.PUBLISHED.name)))
            .orderBy(IMPORT_BATCH.SCOPE)
            .fetch { SnapshotDocument(it.value1()!!, it.value2()!!, it.value3(), it.value4()) }

    fun rules(rulesetId: Long): List<SnapshotRule> {
        val references =
            dsl
                .select(RULE_REFERENCE.RULE_VERSION_ID, RULE_REFERENCE.TARGET_KEY)
                .from(RULE_REFERENCE)
                .join(CURRENT_RULE)
                .on(CURRENT_RULE.RULE_VERSION_ID.eq(RULE_REFERENCE.RULE_VERSION_ID))
                .where(CURRENT_RULE.RULESET_ID.eq(rulesetId))
                .orderBy(RULE_REFERENCE.TARGET_KEY)
                .fetchGroups(RULE_REFERENCE.RULE_VERSION_ID, RULE_REFERENCE.TARGET_KEY)
        return dsl
            .selectFrom(CURRENT_RULE)
            .where(CURRENT_RULE.RULESET_ID.eq(rulesetId))
            .orderBy(CURRENT_RULE.SCOPE, CURRENT_RULE.POSITION)
            .fetch { rule ->
                SnapshotRule(
                    key = rule.ruleKey!!,
                    scope = rule.scope!!,
                    section = rule.section!!,
                    title = rule.title!!,
                    body = rule.body!!,
                    page = rule.page,
                    position = rule.position!!,
                    attributes = jsonMapper.attributes(rule.attributes),
                    references = references[rule.ruleVersionId].orEmpty().filterNotNull(),
                    overridden = rule.overridden!!,
                )
            }
    }
}
