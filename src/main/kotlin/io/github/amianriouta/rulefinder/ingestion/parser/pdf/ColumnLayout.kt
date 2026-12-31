package io.github.amianriouta.rulefinder.ingestion.parser.pdf

import java.util.BitSet
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** One character drawn on a page. `y` is the baseline, measured from the top of the page. */
data class Glyph(
    val text: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val fontSize: Float,
) {
    val right: Float get() = x + width
    val isSpace: Boolean get() = text.isBlank()
}

data class PageGlyphs(
    val page: Int,
    val width: Float,
    val glyphs: List<Glyph>,
)

/** A line of text in reading order. `paragraphEnd` is true when the line stops well before the column edge. */
data class TextLine(
    val page: Int,
    val text: String,
    val paragraphEnd: Boolean = false,
)

/**
 * Rebuilds the reading order of a page: groups glyphs into rows, finds the vertical gutters between
 * columns, then reads each band of columns top to bottom, left column first. Rows that cross a gutter,
 * such as a title spanning the page, are read in place and split the page into bands.
 */
class ColumnLayout(
    /** `0` detects the columns; another value forces that many. */
    private val columns: Int = 0,
) {
    private data class Row(
        val y: Float,
        val glyphs: List<Glyph>,
    )

    private data class Segment(
        val y: Float,
        val glyphs: List<Glyph>,
    ) {
        val left get() = glyphs.first().x
        val right get() = glyphs.maxOf { it.right }
    }

    fun lines(page: PageGlyphs): List<TextLine> {
        val rows = rows(page.glyphs)
        if (rows.isEmpty()) return emptyList()
        val gutters = if (columns == 1) emptyList() else gutters(rows, page.width)
        val result = mutableListOf<TextLine>()
        val band = List(gutters.size + 1) { mutableListOf<Segment>() }

        fun flush() {
            band.forEach { column ->
                result += toLines(page.page, column)
                column.clear()
            }
        }

        for (row in rows) {
            if (gutters.any { crosses(row, it) }) {
                flush()
                result += toLines(page.page, listOf(Segment(row.y, row.glyphs)))
            } else {
                row.glyphs
                    .groupBy { glyph -> gutters.count { glyph.x >= it.second } }
                    .forEach { (column, glyphs) -> band[column] += Segment(row.y, glyphs) }
            }
        }
        flush()
        return result
    }

    /**
     * A gutter may be touched by lines that end late. A row crosses it only when its text continues over the
     * middle of the gutter without a gap of the gutter's size.
     */
    private fun crosses(
        row: Row,
        gutter: Pair<Float, Float>,
    ): Boolean {
        val middle = (gutter.first + gutter.second) / 2
        val visible = row.glyphs.filterNot { it.isSpace }
        if (visible.any { it.x <= middle && it.right >= middle }) return true
        val left = visible.lastOrNull { it.right < middle } ?: return false
        val right = visible.firstOrNull { it.x > middle } ?: return false
        return right.x - left.right < (gutter.second - gutter.first) / 2
    }

    private fun rows(glyphs: List<Glyph>): List<Row> {
        val rows = mutableListOf<MutableList<Glyph>>()
        for (glyph in glyphs.sortedWith(compareBy({ it.y }, { it.x }))) {
            val current = rows.lastOrNull()
            val tolerance = max(1f, glyph.fontSize * 0.4f)
            if (current != null && abs(current.first().y - glyph.y) <= tolerance) current += glyph else rows += mutableListOf(glyph)
        }
        return rows
            .map { row -> Row(row.first().y, row.sortedBy { it.x }) }
            .filter { row -> row.glyphs.any { !it.isSpace } }
    }

    /**
     * Gutters are vertical strips that at most a few rows touch (a centred page number, a title spanning the
     * columns) while several rows lie entirely on each side. Each strip grows while the number of distinct
     * rows touching it stays within that allowance, so even a short column bounds it. The widest strips win
     * when the number of columns is forced.
     */
    private fun gutters(
        rows: List<Row>,
        pageWidth: Float,
    ): List<Pair<Float, Float>> {
        val visible = rows.map { row -> row.glyphs.filterNot { it.isSpace } }
        val minX = visible.minOf { row -> row.first().x }
        val maxX = visible.maxOf { row -> row.maxOf { it.right } }
        val width = (maxX - minX).toInt() + 1
        if (width < 50) return emptyList()
        val touching = Array(width) { BitSet(rows.size) }
        visible.forEachIndexed { index, row ->
            row.forEach { glyph ->
                for (x in max(0, (glyph.x - minX).toInt())..min(width - 1, (glyph.right - minX).toInt())) touching[x].set(index)
            }
        }
        // None on tiny pages, so that a word space is never taken for a gutter.
        val allowed = floor(rows.size * 0.2).toInt()
        val fontSize =
            visible
                .flatten()
                .map { it.fontSize }
                .sorted()
                .let { it[it.size / 2] }
        val minGap = max(pageWidth * 0.015f, fontSize * 1.2f)
        val candidates = mutableListOf<Pair<Float, Float>>()
        var x = 0
        while (x < width) {
            val union = touching[x].clone() as BitSet
            if (union.cardinality() > allowed) {
                x++
                continue
            }
            var end = x + 1
            while (end < width) {
                val next = (union.clone() as BitSet).apply { or(touching[end]) }
                if (next.cardinality() > allowed) break
                union.or(touching[end])
                end++
            }
            val from = minX + x
            val to = minX + end
            if (to - from >= minGap && bothSides(visible, from, to)) {
                // Strips that touch split one gap: keep the wider rather than create an empty column.
                val last = candidates.lastOrNull()
                if (last == null || from > last.second + 1) {
                    candidates += from to to
                } else if (to - from > last.second - last.first) {
                    candidates[candidates.lastIndex] = from to to
                }
            }
            x = end
        }
        val wanted = if (columns > 1) columns - 1 else candidates.size
        return candidates.sortedByDescending { it.second - it.first }.take(wanted).sortedBy { it.first }
    }

    /**
     * Several rows must have text on each side, so a ragged margin is not taken for a gutter. Rows of the two
     * columns need not share a baseline.
     */
    private fun bothSides(
        rows: List<List<Glyph>>,
        from: Float,
        to: Float,
    ): Boolean = rows.count { row -> row.any { it.right <= from } } >= 2 && rows.count { row -> row.any { it.x >= to } } >= 2

    private fun toLines(
        page: Int,
        segments: List<Segment>,
    ): List<TextLine> {
        if (segments.isEmpty()) return emptyList()
        val columnRight = segments.maxOf { it.right }
        return segments.map { segment ->
            val fontSize = segment.glyphs.maxOf { it.fontSize }
            TextLine(page, text(segment.glyphs), paragraphEnd = segment.right < columnRight - fontSize * 3)
        }
    }

    private fun text(glyphs: List<Glyph>): String {
        val out = StringBuilder()
        var previous: Glyph? = null
        for (glyph in glyphs) {
            val prev = previous
            if (prev != null && !prev.isSpace && !glyph.isSpace && glyph.x - prev.right > glyph.fontSize * 0.2f) out.append(' ')
            out.append(glyph.text)
            previous = glyph
        }
        return out.toString().replace(Regex("\\s+"), " ").trim()
    }
}
