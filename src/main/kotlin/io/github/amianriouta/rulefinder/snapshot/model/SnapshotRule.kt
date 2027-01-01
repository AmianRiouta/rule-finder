package io.github.amianriouta.rulefinder.snapshot.model

import java.time.OffsetDateTime

data class SnapshotRule(
    val key: String,
    val scope: String,
    val section: String,
    val title: String,
    /** Effective text: the override when there is one. */
    val body: String,
    val page: Int?,
    val position: Int,
    val attributes: Map<String, Any?>,
    val references: List<String>,
    val overridden: Boolean,
    /** How many distinct versions the rule has had up to this release; the texts are in its history. */
    val versionCount: Int,
    /** The release that made the current version of the rule. */
    val lastChangedRelease: Int,
    /** When that release was created on this server. */
    val lastChangedAt: OffsetDateTime,
)
