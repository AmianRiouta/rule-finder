package io.github.amianriouta.rulefinder.snapshot.model

import java.time.LocalDate

/** The published source document of one scope. */
data class SnapshotDocument(
    val scope: String,
    val title: String,
    val version: String?,
    val publishedOn: LocalDate?,
)
