package io.github.amianriouta.rulefinder.ingestion.parser.pdf

import io.github.amianriouta.rulefinder.ingestion.profile.HeaderFooterConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class HeaderFooterFilterTest {
    private fun page(
        number: Int,
        vararg body: String,
    ) = listOf(TextLine(number, "Sample Rules - Edition 2"), TextLine(number, "Chapter $number")) +
        body.map { TextLine(number, it) } +
        listOf(TextLine(number, "$number"))

    @Test
    fun `removes lines repeated near the top or bottom of most pages, ignoring digits`() {
        val pages = listOf(page(1, "alpha", "beta"), page(2, "gamma"), page(3, "delta", "epsilon"))
        val filtered = HeaderFooterFilter(HeaderFooterConfig(zoneLines = 2, minPageRatio = 0.5)).filter(pages)
        assertThat(filtered.map { page -> page.map { it.text } })
            .containsExactly(listOf("alpha", "beta"), listOf("gamma"), listOf("delta", "epsilon"))
    }

    @Test
    fun `keeps repeated lines outside the header and footer zones`() {
        val pages =
            (1..3).map { n ->
                listOf(TextLine(n, "top $n"), TextLine(n, "x"), TextLine(n, "Repeated body line"), TextLine(n, "y"), TextLine(n, "z $n"))
            }
        val filtered = HeaderFooterFilter(HeaderFooterConfig(zoneLines = 1, minPageRatio = 0.5)).filter(pages)
        assertThat(filtered.flatten().map { it.text }).contains("Repeated body line").doesNotContain("top 1", "z 3")
    }

    @Test
    fun `a single page document keeps its lines except a lone page number`() {
        val filtered = HeaderFooterFilter().filter(listOf(listOf(TextLine(1, "Title"), TextLine(1, "Body"), TextLine(1, "- 1 -"))))
        assertThat(filtered.single().map { it.text }).containsExactly("Title", "Body")
    }
}
