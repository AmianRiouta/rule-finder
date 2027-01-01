package io.github.amianriouta.rulefinder.release.model

import io.github.amianriouta.rulefinder.ruleset.model.RuleSource

/** A rule as it was in one release: the body is its effective text, override included. */
data class RuleState(
    val scope: String,
    val section: String,
    val title: String,
    val body: String,
    val page: Int?,
    val attributes: Map<String, Any?>,
    val source: RuleSource,
    val overridden: Boolean,
)
