package io.github.amianriouta.rulefinder.ingestion.repository

import io.github.amianriouta.rulefinder.config.api.Paging
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.CURRENT_RULE
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.IMPORT_BATCH
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.IMPORT_WARNING
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULESET
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULESET_RELEASE
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULE_REFERENCE
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULE_VERSION
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.SOURCE_DOCUMENT
import io.github.amianriouta.rulefinder.ingestion.model.DocumentInfo
import io.github.amianriouta.rulefinder.ingestion.model.FailureCode
import io.github.amianriouta.rulefinder.ingestion.model.ImportDetails
import io.github.amianriouta.rulefinder.ingestion.model.ImportFailure
import io.github.amianriouta.rulefinder.ingestion.model.ImportStatus
import io.github.amianriouta.rulefinder.ingestion.model.ImportSummary
import io.github.amianriouta.rulefinder.ingestion.model.NewDraft
import io.github.amianriouta.rulefinder.ingestion.model.NewImport
import io.github.amianriouta.rulefinder.ingestion.parser.ImportWarning
import io.github.amianriouta.rulefinder.ingestion.parser.ParsedRule
import io.github.amianriouta.rulefinder.ingestion.parser.WarningCode
import org.jooq.DSLContext
import org.jooq.JSONB
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

enum class PreviousImport { NONE, FAILED, EXISTS }

@Repository
class ImportRepository(
    private val dsl: DSLContext,
    private val jsonMapper: JsonMapper,
) {
    /** Whether the same file was imported before, and if so whether every attempt failed. */
    fun previousImport(
        rulesetId: Long,
        sha256: String,
    ): PreviousImport {
        val statuses =
            dsl
                .select(IMPORT_BATCH.STATUS)
                .from(SOURCE_DOCUMENT)
                .join(IMPORT_BATCH)
                .on(IMPORT_BATCH.DOCUMENT_ID.eq(SOURCE_DOCUMENT.ID))
                .where(SOURCE_DOCUMENT.RULESET_ID.eq(rulesetId).and(SOURCE_DOCUMENT.SHA256.eq(sha256)))
                .fetch(IMPORT_BATCH.STATUS)
        return when {
            statuses.isEmpty() -> PreviousImport.NONE
            statuses.all { it == ImportStatus.FAILED.name } -> PreviousImport.FAILED
            else -> PreviousImport.EXISTS
        }
    }

    /** Removes the failed attempts at importing a file, so it can be imported again. They hold no rules. */
    @Transactional
    fun deleteFailed(
        rulesetId: Long,
        sha256: String,
    ) {
        val document =
            dsl
                .select(SOURCE_DOCUMENT.ID)
                .from(SOURCE_DOCUMENT)
                .where(SOURCE_DOCUMENT.RULESET_ID.eq(rulesetId).and(SOURCE_DOCUMENT.SHA256.eq(sha256)))
                .forUpdate()
                .fetchOne(SOURCE_DOCUMENT.ID) ?: return
        dsl
            .deleteFrom(IMPORT_BATCH)
            .where(IMPORT_BATCH.DOCUMENT_ID.eq(document).and(IMPORT_BATCH.STATUS.eq(ImportStatus.FAILED.name)))
            .execute()
        if (!dsl.fetchExists(IMPORT_BATCH, IMPORT_BATCH.DOCUMENT_ID.eq(document))) {
            dsl.deleteFrom(SOURCE_DOCUMENT).where(SOURCE_DOCUMENT.ID.eq(document)).execute()
        }
    }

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

    /** The accepted upload, before parsing: its document and a PARSING import. */
    @Transactional
    fun insertParsing(upload: NewImport): Long {
        val documentId =
            dsl
                .insertInto(SOURCE_DOCUMENT)
                .set(SOURCE_DOCUMENT.RULESET_ID, upload.rulesetId)
                .set(SOURCE_DOCUMENT.SCOPE, upload.scope)
                .set(SOURCE_DOCUMENT.TITLE, upload.document.title)
                .set(SOURCE_DOCUMENT.VERSION, upload.document.version)
                .set(SOURCE_DOCUMENT.PUBLISHED_ON, upload.document.publishedOn)
                .set(SOURCE_DOCUMENT.SHA256, upload.sha256)
                .returningResult(SOURCE_DOCUMENT.ID)
                .fetchSingle()
                .value1()!!
        return dsl
            .insertInto(IMPORT_BATCH)
            .set(IMPORT_BATCH.DOCUMENT_ID, documentId)
            .set(IMPORT_BATCH.RULESET_ID, upload.rulesetId)
            .set(IMPORT_BATCH.SCOPE, upload.scope)
            .set(IMPORT_BATCH.PROFILE, upload.profile)
            .set(IMPORT_BATCH.STATUS, ImportStatus.PARSING.name)
            .set(IMPORT_BATCH.PROGRESS, 0.toShort())
            .returningResult(IMPORT_BATCH.ID)
            .fetchSingle()
            .value1()!!
    }

    fun progress(
        batchId: Long,
        percent: Int,
    ) {
        dsl
            .update(IMPORT_BATCH)
            .set(IMPORT_BATCH.PROGRESS, percent.coerceIn(0, 100).toShort())
            .where(IMPORT_BATCH.ID.eq(batchId).and(IMPORT_BATCH.STATUS.eq(ImportStatus.PARSING.name)))
            .execute()
    }

    /**
     * Saves the parsed rules and makes the import a DRAFT, in one transaction: a failure leaves nothing behind.
     * False when the import is no longer PARSING, for example marked FAILED after a restart.
     */
    @Transactional
    fun completeDraft(
        batchId: Long,
        draft: NewDraft,
    ): Boolean {
        val parsing =
            dsl
                .select(IMPORT_BATCH.ID)
                .from(IMPORT_BATCH)
                .where(IMPORT_BATCH.ID.eq(batchId).and(IMPORT_BATCH.STATUS.eq(ImportStatus.PARSING.name)))
                .forUpdate()
                .fetchOne()
        if (parsing == null) return false
        draft.rules.chunked(500).forEach { chunk -> insertRules(batchId, draft.lang, chunk) }
        if (draft.warnings.isNotEmpty()) {
            dsl
                .insertInto(IMPORT_WARNING, IMPORT_WARNING.BATCH_ID, IMPORT_WARNING.RULE_KEY, IMPORT_WARNING.CODE, IMPORT_WARNING.DETAIL)
                .valuesOfRows(draft.warnings.map { DSL.row(batchId, it.ruleKey, it.code.name, it.detail) })
                .execute()
        }
        dsl
            .update(IMPORT_BATCH)
            .set(IMPORT_BATCH.STATUS, ImportStatus.DRAFT.name)
            .set(IMPORT_BATCH.PROGRESS, 100.toShort())
            .where(IMPORT_BATCH.ID.eq(batchId))
            .execute()
        return true
    }

    /** Marks a PARSING import as FAILED. */
    fun fail(
        batchId: Long,
        failure: ImportFailure,
    ): Boolean =
        dsl
            .update(IMPORT_BATCH)
            .set(IMPORT_BATCH.STATUS, ImportStatus.FAILED.name)
            .set(IMPORT_BATCH.FAILURE_CODE, failure.code.name)
            .set(IMPORT_BATCH.FAILURE_REASON, failure.reason)
            .where(IMPORT_BATCH.ID.eq(batchId).and(IMPORT_BATCH.STATUS.eq(ImportStatus.PARSING.name)))
            .execute() == 1

    /** Marks as FAILED every import still PARSING that was created before this server started. */
    fun failInterrupted(
        startedAt: OffsetDateTime,
        failure: ImportFailure,
    ): List<Long> =
        dsl
            .update(IMPORT_BATCH)
            .set(IMPORT_BATCH.STATUS, ImportStatus.FAILED.name)
            .set(IMPORT_BATCH.FAILURE_CODE, failure.code.name)
            .set(IMPORT_BATCH.FAILURE_REASON, failure.reason)
            .where(IMPORT_BATCH.STATUS.eq(ImportStatus.PARSING.name).and(IMPORT_BATCH.CREATED_AT.lt(startedAt)))
            .returningResult(IMPORT_BATCH.ID)
            .fetch { it.value1()!! }

    /**
     * For each text search language with stop words, the share of the words of a sample that are stop
     * words of that language: the language of a text has the highest share. Uses PostgreSQL's dictionaries.
     */
    fun stopWordShares(sample: String): Map<String, Double> =
        dsl
            .resultQuery(
                """
                SELECT c.cfgname::text, avg(CASE WHEN d.lexemes = '{}' THEN 1.0 ELSE 0.0 END)::float8
                FROM pg_ts_config c
                CROSS JOIN LATERAL ts_debug(c.oid::regconfig, {0}) d
                WHERE c.cfgname <> 'simple' AND d.alias IN ('asciiword', 'word')
                GROUP BY c.cfgname
                """.trimIndent(),
                DSL.value(sample),
            ).fetchMap({ it.get(0, String::class.java) }, { it.get(1, Double::class.java) })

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

    fun list(
        rulesetId: Long,
        paging: Paging,
    ): List<ImportSummary> {
        val ruleCount = ruleCount()
        return dsl
            .select(
                IMPORT_BATCH.ID,
                IMPORT_BATCH.SCOPE,
                IMPORT_BATCH.STATUS,
                IMPORT_BATCH.PROGRESS,
                IMPORT_BATCH.PROFILE,
                IMPORT_BATCH.CREATED_AT,
                IMPORT_BATCH.PUBLISHED_AT,
                SOURCE_DOCUMENT.TITLE,
                SOURCE_DOCUMENT.VERSION,
                SOURCE_DOCUMENT.PUBLISHED_ON,
                RULESET_RELEASE.NUMBER,
                ruleCount,
            ).from(IMPORT_BATCH)
            .join(SOURCE_DOCUMENT)
            .on(SOURCE_DOCUMENT.ID.eq(IMPORT_BATCH.DOCUMENT_ID))
            .leftJoin(RULESET_RELEASE)
            .on(RULESET_RELEASE.BATCH_ID.eq(IMPORT_BATCH.ID))
            .where(IMPORT_BATCH.RULESET_ID.eq(rulesetId))
            .orderBy(IMPORT_BATCH.CREATED_AT.desc(), IMPORT_BATCH.ID.desc())
            .limit(paging.size)
            .offset(paging.offset)
            .fetch { row ->
                ImportSummary(
                    id = row.get(IMPORT_BATCH.ID)!!,
                    scope = row.get(IMPORT_BATCH.SCOPE)!!,
                    status = ImportStatus.valueOf(row.get(IMPORT_BATCH.STATUS)!!),
                    progress = row.get(IMPORT_BATCH.PROGRESS)?.toInt(),
                    document =
                        DocumentInfo(
                            row.get(SOURCE_DOCUMENT.TITLE)!!,
                            row.get(SOURCE_DOCUMENT.VERSION),
                            row.get(SOURCE_DOCUMENT.PUBLISHED_ON),
                        ),
                    profile = row.get(IMPORT_BATCH.PROFILE),
                    createdAt = row.get(IMPORT_BATCH.CREATED_AT)!!,
                    publishedAt = row.get(IMPORT_BATCH.PUBLISHED_AT),
                    ruleCount = row.get(ruleCount),
                    release = row.get(RULESET_RELEASE.NUMBER),
                )
            }
    }

    fun count(rulesetId: Long): Long = dsl.fetchCount(IMPORT_BATCH, IMPORT_BATCH.RULESET_ID.eq(rulesetId)).toLong()

    private fun ruleCount() =
        DSL
            .selectCount()
            .from(RULE_VERSION)
            .where(RULE_VERSION.BATCH_ID.eq(IMPORT_BATCH.ID))
            .asField<Int>("rule_count")

    fun find(batchId: Long): ImportDetails? {
        val ruleCount = ruleCount()
        val row =
            dsl
                .select(
                    IMPORT_BATCH.ID,
                    RULESET.SLUG,
                    IMPORT_BATCH.SCOPE,
                    IMPORT_BATCH.STATUS,
                    IMPORT_BATCH.PROGRESS,
                    IMPORT_BATCH.FAILURE_CODE,
                    IMPORT_BATCH.FAILURE_REASON,
                    IMPORT_BATCH.PROFILE,
                    SOURCE_DOCUMENT.TITLE,
                    SOURCE_DOCUMENT.VERSION,
                    SOURCE_DOCUMENT.PUBLISHED_ON,
                    IMPORT_BATCH.CREATED_AT,
                    IMPORT_BATCH.PUBLISHED_AT,
                    RULESET_RELEASE.NUMBER,
                    ruleCount,
                ).from(IMPORT_BATCH)
                .join(RULESET)
                .on(RULESET.ID.eq(IMPORT_BATCH.RULESET_ID))
                .join(SOURCE_DOCUMENT)
                .on(SOURCE_DOCUMENT.ID.eq(IMPORT_BATCH.DOCUMENT_ID))
                .leftJoin(RULESET_RELEASE)
                .on(RULESET_RELEASE.BATCH_ID.eq(IMPORT_BATCH.ID))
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
            progress = row.get(IMPORT_BATCH.PROGRESS)?.toInt(),
            failure =
                row
                    .get(
                        IMPORT_BATCH.FAILURE_CODE,
                    )?.let { ImportFailure(FailureCode.valueOf(it), row.get(IMPORT_BATCH.FAILURE_REASON)!!) },
            profile = row.get(IMPORT_BATCH.PROFILE),
            document =
                DocumentInfo(
                    row.get(SOURCE_DOCUMENT.TITLE)!!,
                    row.get(SOURCE_DOCUMENT.VERSION),
                    row.get(SOURCE_DOCUMENT.PUBLISHED_ON),
                ),
            createdAt = row.get(IMPORT_BATCH.CREATED_AT)!!,
            publishedAt = row.get(IMPORT_BATCH.PUBLISHED_AT),
            release = row.get(RULESET_RELEASE.NUMBER),
            ruleCount = row.get(ruleCount),
            warnings = warnings,
        )
    }
}
