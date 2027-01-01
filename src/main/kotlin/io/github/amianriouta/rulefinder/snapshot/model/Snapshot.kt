package io.github.amianriouta.rulefinder.snapshot.model

/** Everything a client needs to work offline on a ruleset: the rules of one release with their effective text. */
data class Snapshot(
    /** Version of this JSON structure; it changes only if the structure does. */
    val format: Int,
    /** The release number, "0" before the first publication. */
    val version: String,
    val ruleset: SnapshotRuleset,
    val documents: List<SnapshotDocument>,
    val rules: List<SnapshotRule>,
) {
    companion object {
        /** 2: the version is the release number, and rules carry their version count and last change. */
        const val FORMAT = 2

        /** Includes the format, so a client holding a snapshot of an older structure downloads it again. */
        fun etag(release: Int) = "f$FORMAT-r$release"
    }
}
