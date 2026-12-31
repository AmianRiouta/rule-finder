package io.github.amianriouta.rulefinder.ingestion.model

import io.github.amianriouta.rulefinder.ingestion.parser.ImportWarning
import java.time.OffsetDateTime

data class ImportDetails(
    val id: Long,
    val ruleset: String,
    val scope: String,
    val status: ImportStatus,
    val profile: String?,
    val document: DocumentInfo,
    val createdAt: OffsetDateTime,
    val publishedAt: OffsetDateTime?,
    val ruleCount: Int,
    val warnings: List<ImportWarning>,
)
