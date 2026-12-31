package io.github.amianriouta.rulefinder.ingestion.model

data class ImportRequest(
    val profile: String,
    val title: String,
    val version: String? = null,
    val publishedOn: java.time.LocalDate? = null,
    val scope: String? = null,
)
