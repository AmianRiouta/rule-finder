package io.github.amianriouta.rulefinder.admin.util

import io.github.amianriouta.rulefinder.publication.model.ChangeType
import io.github.amianriouta.rulefinder.publication.model.DiffEntry

/** A difference as the review page shows it: a word diff of the text and the attributes that changed. */
data class ReviewEntry(
    val entry: DiffEntry,
    val title: List<WordDiff.Segment>,
    val body: List<WordDiff.Segment>,
    val attributes: List<AttributeChange>,
) {
    companion object {
        fun of(entry: DiffEntry) =
            ReviewEntry(
                entry,
                WordDiff.of(entry.old?.title, entry.new?.title),
                WordDiff.of(entry.old?.body, entry.new?.body),
                AttributeChange.between(entry.old?.attributes, entry.new?.attributes, onlyChanged = entry.change == ChangeType.CHANGED),
            )
    }
}
