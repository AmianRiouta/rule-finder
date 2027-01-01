package io.github.amianriouta.rulefinder.publication.model

data class RuleSide(
    val title: String,
    val body: String,
    val attributes: Map<String, Any?>,
    /** Page in its source document, when known. */
    val page: Int?,
)
