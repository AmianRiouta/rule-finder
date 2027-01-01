package io.github.amianriouta.rulefinder.ruleset.model

import io.github.amianriouta.rulefinder.release.model.ReleaseRef

/** A published rule as clients see it: the body is the effective text, override included. */
data class Rule(
    val key: String,
    val scope: String,
    val section: String,
    val title: String,
    val body: String,
    val page: Int?,
    val position: Int,
    val attributes: Map<String, Any?>,
    val references: List<String>,
    val source: RuleSource,
    val overridden: Boolean,
    /** The source text changed after the override was written: it needs a review. */
    val overrideStale: Boolean,
    /** The release this content is read from: the requested one, or the latest. */
    val release: ReleaseRef,
)
