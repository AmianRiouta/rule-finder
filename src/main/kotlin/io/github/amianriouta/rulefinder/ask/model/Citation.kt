package io.github.amianriouta.rulefinder.ask.model

import io.github.amianriouta.rulefinder.ruleset.model.RuleSource

/** A rule supporting the answer: the exact text from the database, never text produced by the model. */
data class Citation(
    val key: String,
    val scope: String,
    val section: String,
    val title: String,
    val page: Int?,
    val text: String,
    val source: RuleSource,
)
