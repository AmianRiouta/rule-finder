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
    data class AttributeChange(
        val name: String,
        val old: Any?,
        val new: Any?,
    )

    companion object {
        fun of(entry: DiffEntry): ReviewEntry {
            val old = entry.old
            val new = entry.new
            val names = (old?.attributes?.keys.orEmpty() + new?.attributes?.keys.orEmpty()).sorted().distinct()
            val attributes =
                names
                    .map { AttributeChange(it, old?.attributes?.get(it), new?.attributes?.get(it)) }
                    .filter { entry.change != ChangeType.CHANGED || it.old != it.new }
            return ReviewEntry(entry, WordDiff.of(old?.title, new?.title), WordDiff.of(old?.body, new?.body), attributes)
        }
    }
}
