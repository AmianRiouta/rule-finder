package io.github.amianriouta.rulefinder.snapshot.model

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
)
