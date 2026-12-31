package io.github.amianriouta.rulefinder.search.model

/** The retrieval method that found a rule. */
enum class MatchSource {
    /** Language-aware full-text search on the title and the effective body. */
    FULL_TEXT,

    /** Trigram similarity on the title, which tolerates typos. */
    TITLE,

    /** Semantic similarity of the embedding vectors, which finds rules worded differently from the query. */
    VECTOR,
}
