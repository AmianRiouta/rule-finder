package io.github.amianriouta.rulefinder.ask.pipeline

import io.github.amianriouta.rulefinder.ask.model.ContextRule
import io.github.amianriouta.rulefinder.ruleset.model.RuleSource

fun contextRule(
    key: String,
    body: String = "Body of $key.",
    references: List<String> = emptyList(),
) = ContextRule(key, "core", "Section", "Title $key", body, 1, references, RuleSource("Rulebook", "v1", null))
