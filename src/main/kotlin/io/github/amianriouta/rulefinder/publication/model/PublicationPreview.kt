package io.github.amianriouta.rulefinder.publication.model

/** What publishing a draft would do, for the confirmation. */
data class PublicationPreview(
    val importId: Long,
    val ruleset: String,
    val scope: String,
    val added: Int,
    val changed: Int,
    val removed: Int,
    /** Rules now published in the scope, which the draft replaces. */
    val publishedRules: Int,
    /** The rules of the draft, all discarded by a rejection. */
    val draftRules: Int,
    /** The latest release now, to send back as `reviewedRelease`. */
    val reviewedRelease: Int,
    /** The release a publication would create, unless another change comes first. */
    val nextRelease: Int,
    /** The ruleset was published after the draft was created: its differences were recomputed. */
    val publishedSinceDraft: Boolean,
) {
    /** Share of the published rules that the draft removes. */
    val removedShare: Double get() = if (publishedRules == 0) 0.0 else removed.toDouble() / publishedRules

    /** More than [LARGE_REMOVAL] of the published rules removed: publishing needs a stronger confirmation. */
    val largeRemoval: Boolean get() = removedShare > LARGE_REMOVAL

    companion object {
        const val LARGE_REMOVAL = 0.2
    }
}
