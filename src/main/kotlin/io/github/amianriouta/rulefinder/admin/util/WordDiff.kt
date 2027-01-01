package io.github.amianriouta.rulefinder.admin.util

import com.github.difflib.DiffUtils

/**
 * A word-level difference between two texts, for display: runs of unchanged, removed and added text.
 * Words, spaces and punctuation are compared separately, so a changed word does not mark its sentence.
 * The segments are plain text: templates escape them like any other text.
 */
object WordDiff {
    enum class Kind { SAME, REMOVED, ADDED }

    data class Segment(
        val kind: Kind,
        val text: String,
    )

    private val TOKEN = Regex("\\s+|[\\p{L}\\p{N}]+|[^\\s\\p{L}\\p{N}]")

    fun of(
        old: String?,
        new: String?,
    ): List<Segment> {
        val before = tokens(old.orEmpty())
        val after = tokens(new.orEmpty())
        val segments = mutableListOf<Segment>()
        var position = 0
        for (delta in DiffUtils.diff(before, after).deltas) {
            add(segments, Kind.SAME, before.subList(position, delta.source.position))
            add(segments, Kind.REMOVED, delta.source.lines)
            add(segments, Kind.ADDED, delta.target.lines)
            position = delta.source.position + delta.source.lines.size
        }
        add(segments, Kind.SAME, before.subList(position, before.size))
        return segments
    }

    private fun tokens(text: String) = TOKEN.findAll(text).map { it.value }.toList()

    /** Appends tokens, merged with the previous segment when it has the same kind. */
    private fun add(
        segments: MutableList<Segment>,
        kind: Kind,
        tokens: List<String>,
    ) {
        if (tokens.isEmpty()) return
        val text = tokens.joinToString("")
        val last = segments.lastOrNull()
        if (last?.kind == kind) segments[segments.lastIndex] = last.copy(text = last.text + text) else segments += Segment(kind, text)
    }
}
