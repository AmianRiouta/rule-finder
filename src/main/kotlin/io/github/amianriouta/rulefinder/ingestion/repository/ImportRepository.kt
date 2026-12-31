package io.github.amianriouta.rulefinder.ingestion.repository

import io.github.amianriouta.rulefinder.config.db.generated.tables.references.CURRENT_RULE
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.IMPORT_BATCH
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.IMPORT_WARNING
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULESET
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULE_REFERENCE
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULE_VERSION
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.SOURCE_DOCUMENT
import io.github.amianriouta.rulefinder.ingestion.model.DocumentInfo
import io.github.amianriouta.rulefinder.ingestion.model.ImportDetails
import io.github.amianriouta.rulefinder.ingestion.model.ImportStatus
import io.github.amianriouta.rulefinder.ingestion.model.NewDraft
import io.github.amianriouta.rulefinder.ingestion.parser.ImportWarning
import io.github.amianriouta.rulefinder.ingestion.parser.ParsedRule
import io.github.amianriouta.rulefinder.ingestion.parser.WarningCode
import org.jooq.DSLContext
import org.jooq.JSONB
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper

@Repository
class ImportRepository(
    private val dsl: DSLContext,
    private val jsonMapper: JsonMapper,
) {
    fun documentExists(
        rulesetId: Long,
        sha256: String,
    ): Boolean = dsl.fetchExists(SOURCE_DOCUMENT, SOURCE_DOCUMENT.RULESET_ID.eq(rulesetId).and(SOURCE_DOCUMENT.SHA256.eq(sha256)))

    /** Keys published in the other scopes of the ruleset: valid targets for references. */
    fun publishedKeysOutside(
        rulesetId: Long,
        scope: String,
    ): Set<String> =
        dsl
            .select(CURRENT_RULE.RULE_KEY)
            .from(CURRENT_RULE)
            .where(CURRENT_RULE.RULESET_ID.eq(rulesetId).and(CURRENT_RULE.SCOPE.ne(scope)))
            .fetchSet(CURRENT_RULE.RULE_KEY)
            .filterNotNull()
            .toSet()

    fun isTextSearchConfig(name: String): Boolean = dsl.fetchExists(DSL.table("pg_ts_config"), DSL.field("cfgname").eq(name))

    /** Writes the whole draft in one transaction: a failure leaves nothing behind. */
    @Transactional
    fun insertDraft(draft: NewDraft): Long {
        val documentId =
            dsl
                .insertInto(SOURCE_DOCUMENT)
                .set(SOURCE_DOCUMENT.RULESET_ID, draft.rulesetId)
                .set(SOURCE_DOCUMENT.SCOPE, draft.scope)
                .set(SOURCE_DOCUMENT.TITLE, draft.document.title)
                .set(SOURCE_DOCUMENT.VERSION, draft.document.version)
                .set(SOURCE_DOCUMENT.PUBLISHED_ON, draft.document.publishedOn)
                .set(SOURCE_DOCUMENT.SHA256, draft.sha256)
                .returningResult(SOURCE_DOCUMENT.ID)
                .fetchSingle()
                .value1()!!
        val batchId =
            dsl
                .insertInto(IMPORT_BATCH)
                .set(IMPORT_BATCH.DOCUMENT_ID, documentId)
                .set(IMPORT_BATCH.RULESET_ID, draft.rulesetId)
                .set(IMPORT_BATCH.SCOPE, draft.scope)
                .set(IMPORT_BATCH.PROFILE, draft.profile)
                .returningResult(IMPORT_BATCH.ID)
                .fetchSingle()
                .value1()!!

        draft.rules.chunked(500).forEach { chunk -> insertRules(batchId, draft.lang, chunk) }
        if (draft.warnings.isNotEmpty()) {
            dsl
                .insertInto(IMPORT_WARNING, IMPORT_WARNING.BATCH_ID, IMPORT_WARNING.RULE_KEY, IMPORT_WARNING.CODE, IMPORT_WARNING.DETAIL)
                .valuesOfRows(draft.warnings.map { DSL.row(batchId, it.ruleKey, it.code.name, it.detail) })
                .execute()
        }
        return batchId
    }

    private fun insertRules(
        batchId: Long,
        lang: String,
        rules: List<ParsedRule>,
    ) {
        var insert =
            dsl.insertInto(
                RULE_VERSION,
                RULE_VERSION.BATCH_ID,
                RULE_VERSION.RULE_KEY,
                RULE_VERSION.SECTION,
                RULE_VERSION.TITLE,
                RULE_VERSION.BODY,
                RULE_VERSION.PAGE,
                RULE_VERSION.POSITION,
                RULE_VERSION.LANG,
                RULE_VERSION.ATTRIBUTES,
            )
        rules.forEach { rule ->
            insert =
                insert.values(
                    batchId,
                    rule.key,
                    rule.section,
                    rule.title,
                    rule.body,
                    rule.page,
                    rule.position,
                    lang,
                    JSONB.valueOf(jsonMapper.writeValueAsString(rule.attributes)),
                )
        }
        val ids = insert.returningResult(RULE_VERSION.RULE_KEY, RULE_VERSION.ID).fetchMap(RULE_VERSION.RULE_KEY, RULE_VERSION.ID)
        val references = rules.flatMap { rule -> rule.references.sorted().map { DSL.row(ids.getValue(rule.key), it) } }
        if (references.isNotEmpty()) {
            dsl
                .insertInto(RULE_REFERENCE, RULE_REFERENCE.RULE_VERSION_ID, RULE_REFERENCE.TARGET_KEY)
                .valuesOfRows(references)
                .execute()
        }
    }

    fun find(batchId: Long): ImportDetails? {
        val ruleCount =
            DSL
                .selectCount()
                .from(RULE_VERSION)
                .where(RULE_VERSION.BATCH_ID.eq(IMPORT_BATCH.ID))
                .asField<Int>("rule_count")
        val row =
            dsl
                .select(
                    IMPORT_BATCH.ID,
                    RULESET.SLUG,
                    IMPORT_BATCH.SCOPE,
                    IMPORT_BATCH.STATUS,
                    IMPORT_BATCH.PROFILE,
                    SOURCE_DOCUMENT.TITLE,
                    SOURCE_DOCUMENT.VERSION,
                    SOURCE_DOCUMENT.PUBLISHED_ON,
                    IMPORT_BATCH.CREATED_AT,
                    IMPORT_BATCH.PUBLISHED_AT,
                    ruleCount,
                ).from(IMPORT_BATCH)
                .join(RULESET)
                .on(RULESET.ID.eq(IMPORT_BATCH.RULESET_ID))
                .join(SOURCE_DOCUMENT)
                .on(SOURCE_DOCUMENT.ID.eq(IMPORT_BATCH.DOCUMENT_ID))
                .where(IMPORT_BATCH.ID.eq(batchId))
                .fetchOne() ?: return null
        val warnings =
            dsl
                .selectFrom(IMPORT_WARNING)
                .where(IMPORT_WARNING.BATCH_ID.eq(batchId))
                .orderBy(IMPORT_WARNING.ID)
                .fetch { ImportWarning(WarningCode.valueOf(it.code), it.ruleKey, it.detail) }
        return ImportDetails(
            id = row.get(IMPORT_BATCH.ID)!!,
            ruleset = row.get(RULESET.SLUG)!!,
            scope = row.get(IMPORT_BATCH.SCOPE)!!,
            status = ImportStatus.valueOf(row.get(IMPORT_BATCH.STATUS)!!),
            profile = row.get(IMPORT_BATCH.PROFILE),
            document =
                DocumentInfo(
                    row.get(SOURCE_DOCUMENT.TITLE)!!,
                    row.get(SOURCE_DOCUMENT.VERSION),
                    row.get(SOURCE_DOCUMENT.PUBLISHED_ON),
                ),
            createdAt = row.get(IMPORT_BATCH.CREATED_AT)!!,
            publishedAt = row.get(IMPORT_BATCH.PUBLISHED_AT),
            ruleCount = row.get(ruleCount),
            warnings = warnings,
        )
    }
}
