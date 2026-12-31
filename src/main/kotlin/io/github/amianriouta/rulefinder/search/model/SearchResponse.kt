package io.github.amianriouta.rulefinder.search.model

data class SearchResponse(
    val query: String,
    val scope: String?,
    val results: List<SearchHit>,
    /** True when the embedding model was unavailable: the results come from full-text and title matching only. */
    val degraded: Boolean,
)
