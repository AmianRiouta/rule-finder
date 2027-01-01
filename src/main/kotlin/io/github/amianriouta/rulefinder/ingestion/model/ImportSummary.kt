package io.github.amianriouta.rulefinder.ingestion.model

import java.time.OffsetDateTime

/** An import in a list. */
data class ImportSummary(
    val id: Long,
    val scope: String,
    val status: ImportStatus,
    val progress: Int?,
    val document: DocumentInfo,
    val profile: String?,
    val createdAt: OffsetDateTime,
    val publishedAt: OffsetDateTime?,
    val ruleCount: Int,
    /** The release that published it. */
    val release: Int?,
)
