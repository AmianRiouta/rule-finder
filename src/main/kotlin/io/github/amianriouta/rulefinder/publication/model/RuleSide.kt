package io.github.amianriouta.rulefinder.publication.model

import io.github.amianriouta.rulefinder.config.db.attributes

data class RuleSide(
    val title: String,
    val body: String,
    val attributes: Map<String, Any?>,
)
