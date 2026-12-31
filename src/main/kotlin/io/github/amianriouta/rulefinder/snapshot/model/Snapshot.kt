package io.github.amianriouta.rulefinder.snapshot.model

/** Everything a client needs to work offline on a ruleset: its published rules with their effective text. */
data class Snapshot(
    /** Version of this JSON structure; it changes only if the structure does. */
    val format: Int,
    val version: String,
    val ruleset: SnapshotRuleset,
    val documents: List<SnapshotDocument>,
    val rules: List<SnapshotRule>,
) {
    companion object {
        const val FORMAT = 1
    }
}
