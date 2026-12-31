package io.github.amianriouta.rulefinder.search.model

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties("rulefinder.search")
data class SearchProperties(
    /** Results returned by a search. */
    val limit: Int = 10,
    /** Results taken from each retrieval method before fusion. */
    val candidates: Int = 50,
    /** Minimum trigram word similarity (0 to 1) for a title to match. */
    val titleSimilarity: Double = 0.5,
    /** Minimum cosine similarity (-1 to 1) for a rule to be found by its vector. */
    val vectorSimilarity: Double = 0.4,
    /** Reciprocal Rank Fusion constant. */
    val fusionK: Int = 60,
    val maxQueryLength: Int = 200,
    val excerptLength: Int = 240,
) {
    init {
        require(limit in 1..100 && candidates >= limit) { "rulefinder.search: need 1 <= limit <= 100 and candidates >= limit" }
        require(titleSimilarity in 0.0..1.0) { "rulefinder.search.title-similarity must be between 0 and 1" }
    }
}
