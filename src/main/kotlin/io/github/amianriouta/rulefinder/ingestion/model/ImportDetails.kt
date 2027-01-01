package io.github.amianriouta.rulefinder.ingestion.model

import io.github.amianriouta.rulefinder.ingestion.parser.ImportWarning
import java.time.OffsetDateTime

data class ImportDetails(
    val id: Long,
    val ruleset: String,
    val scope: String,
    val status: ImportStatus,
    /** Percentage of the parsing done; 100 once parsed. */
    val progress: Int?,
    /** Set when the status is FAILED. */
    val failure: ImportFailure?,
    val profile: String?,
    val document: DocumentInfo,
    val createdAt: OffsetDateTime,
    val publishedAt: OffsetDateTime?,
    /** The release that published it. */
    val release: Int?,
    val ruleCount: Int,
    val warnings: List<ImportWarning>,
)
