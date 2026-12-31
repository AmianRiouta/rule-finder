package io.github.amianriouta.rulefinder.ingestion.parser.pdf

import io.github.amianriouta.rulefinder.ingestion.profile.HeaderFooterConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ColumnLayoutTest {
    /** Monospaced glyphs, 5 points wide, so positions are easy to reason about. */
    private fun row(
        text: String,
        x: Float,
        y: Float,
    ) = text.mapIndexed { i, c -> Glyph(c.toString(), x + i * 5f, y, 5f, 10f) }

    private fun page(vararg rows: List<Glyph>) = PageGlyphs(1, 600f, rows.flatMap { it })

    @Test
    fun `reads the left column before the right one, even on shared baselines`() {
        val page =
            page(
                row("left one", 50f, 100f),
                row("right one", 320f, 100f),
                row("left two", 50f, 114f),
                row("right two", 320f, 114f),
                row("left three", 50f, 128f),
                row("right three", 320f, 131f),
            )
        assertThat(ColumnLayout().lines(page).map { it.text })
            .containsExactly("left one", "left two", "left three", "right one", "right two", "right three")
    }

    @Test
    fun `a row spanning the gutter splits the page into bands`() {
        val page =
            page(
                row("a1", 50f, 100f),
                row("b1", 320f, 100f),
                row("a2", 50f, 114f),
                row("b2", 320f, 114f),
                row("a title spanning both columns of this page from edge to edge", 50f, 140f),
                row("a3", 50f, 160f),
                row("b3", 320f, 160f),
                row("a4", 50f, 174f),
                row("b4", 320f, 174f),
            )
        assertThat(ColumnLayout().lines(page).map { it.text })
            .containsExactly("a1", "a2", "b1", "b2", "a title spanning both columns of this page from edge to edge", "a3", "a4", "b3", "b4")
    }

    @Test
    fun `a single column page keeps its order`() {
        val page = page(row("first line of text", 50f, 100f), row("second", 50f, 114f), row("third line", 50f, 128f))
        assertThat(ColumnLayout().lines(page).map { it.text }).containsExactly("first line of text", "second", "third line")
    }

    @Test
    fun `forcing one column disables detection`() {
        val page = page(row("a1", 50f, 100f), row("b1", 320f, 100f), row("a2", 50f, 114f), row("b2", 320f, 114f))
        assertThat(ColumnLayout(columns = 1).lines(page).map { it.text }).containsExactly("a1 b1", "a2 b2")
    }

    @Test
    fun `inserts spaces from gaps between glyphs and marks short lines as paragraph ends`() {
        val words = listOf(Glyph("a", 50f, 100f, 5f, 10f), Glyph("b", 55f, 100f, 5f, 10f), Glyph("c", 70f, 100f, 5f, 10f))
        val long = row("a much longer line that fills the column", 50f, 114f)
        val lines = ColumnLayout().lines(PageGlyphs(1, 600f, words + long))
        assertThat(lines.map { it.text }).containsExactly("ab c", "a much longer line that fills the column")
        assertThat(lines.first().paragraphEnd).isTrue()
        assertThat(lines.last().paragraphEnd).isFalse()
    }

    @Test
    fun `detects three columns and a short last column`() {
        val glyphs =
            (0 until 6).flatMap { i ->
                val y = 100f + i * 14f
                row("left $i", 40f, y) + row("middle $i", 220f, y) + (if (i < 2) row("right $i", 400f, y) else emptyList())
            }
        val lines = ColumnLayout().lines(PageGlyphs(1, 600f, glyphs)).map { it.text }
        assertThat(lines).containsExactly(
            "left 0",
            "left 1",
            "left 2",
            "left 3",
            "left 4",
            "left 5",
            "middle 0",
            "middle 1",
            "middle 2",
            "middle 3",
            "middle 4",
            "middle 5",
            "right 0",
            "right 1",
        )
    }
}
