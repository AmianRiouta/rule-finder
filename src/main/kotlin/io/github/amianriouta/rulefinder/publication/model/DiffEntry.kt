package io.github.amianriouta.rulefinder.publication.model

/** One difference between a draft and the published version of the same scope. */
data class DiffEntry(
    val ruleKey: String,
    val change: ChangeType,
    val old: RuleSide?,
    val new: RuleSide?,
    /** A manual correction exists for this key: after publication it will be stale or orphaned. */
    val overridden: Boolean,
)
