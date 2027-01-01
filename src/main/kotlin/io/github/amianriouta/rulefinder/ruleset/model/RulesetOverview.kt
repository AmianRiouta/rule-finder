package io.github.amianriouta.rulefinder.ruleset.model

data class RulesetOverview(
    val ruleset: Ruleset,
    /** Imports of any status. While there is none, the language can still change. */
    val importCount: Int,
    /** Null before the first publication. */
    val latestRelease: Int?,
)
