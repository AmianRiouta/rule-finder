package io.github.amianriouta.rulefinder.ingestion.model

import java.time.LocalDate

data class DocumentInfo(
    val title: String,
    val version: String?,
    val publishedOn: LocalDate?,
)
