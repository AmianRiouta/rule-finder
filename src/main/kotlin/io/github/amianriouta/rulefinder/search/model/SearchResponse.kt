package io.github.amianriouta.rulefinder.search.model

data class SearchResponse(
    val query: String,
    val scope: String?,
    val results: List<SearchHit>,
)
