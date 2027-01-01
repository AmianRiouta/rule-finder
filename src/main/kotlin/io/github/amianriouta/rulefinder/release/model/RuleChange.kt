package io.github.amianriouta.rulefinder.release.model

import io.github.amianriouta.rulefinder.publication.model.ChangeType

/** A rule added, changed or removed by a release, compared with the previous release. */
data class RuleChange(
    val key: String,
    val change: ChangeType,
    /** Null when the rule was added. */
    val old: RuleState?,
    /** Null when the rule was removed. */
    val new: RuleState?,
)
