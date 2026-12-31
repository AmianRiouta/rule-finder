package io.github.amianriouta.rulefinder.search.model

/** A text to embed, identified by the hash under which its vector is stored. */
data class EmbeddingText(
    val hash: String,
    val text: String,
)
