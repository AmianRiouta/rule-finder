package io.github.amianriouta.rulefinder.search.model

data class SearchHit(
    val key: String,
    val scope: String,
    val section: String,
    val title: String,
    val page: Int?,
    /** The beginning of the effective body; the full rule is at `/rules/{key}`. */
    val excerpt: String,
    /** Reciprocal Rank Fusion score: only meaningful to compare hits of the same search. */
    val score: Double,
    val matchedBy: Set<MatchSource>,
)
