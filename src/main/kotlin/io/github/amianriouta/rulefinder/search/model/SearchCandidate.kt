package io.github.amianriouta.rulefinder.search.model

/** A published rule found by one of the retrieval methods, before it becomes a hit. */
data class SearchCandidate(
    val key: String,
    val scope: String,
    val section: String,
    val title: String,
    val page: Int?,
    val position: Int,
    val body: String,
)
