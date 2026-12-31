package io.github.amianriouta.rulefinder.ruleset.model

import java.time.LocalDate

data class RuleSource(
    val title: String,
    val version: String?,
    val publishedOn: LocalDate?,
)
