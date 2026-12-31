package io.github.amianriouta.rulefinder.ask.model

import io.github.amianriouta.rulefinder.ruleset.model.RuleSource

/** A published rule given to the model, with what is needed to cite it. Its text always comes from the database. */
data class ContextRule(
    val key: String,
    val scope: String,
    val section: String,
    val title: String,
    val body: String,
    val page: Int?,
    val references: List<String>,
    val source: RuleSource,
)
