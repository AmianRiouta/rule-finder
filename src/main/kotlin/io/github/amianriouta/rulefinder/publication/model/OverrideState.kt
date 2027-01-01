package io.github.amianriouta.rulefinder.publication.model

import java.time.OffsetDateTime

/** A published rule as an editor of its override needs it. */
data class OverrideState(
    /** The text of the source document, which an override replaces. */
    val sourceBody: String,
    /** Null when the rule has no override. */
    val override: CurrentOverride?,
) {
    data class CurrentOverride(
        val body: String,
        val reason: String,
        val updatedAt: OffsetDateTime,
        /** The source text changed after the override was written. */
        val stale: Boolean,
    )
}
