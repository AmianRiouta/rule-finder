package io.github.amianriouta.rulefinder.ingestion.parser.pdf

import io.github.amianriouta.rulefinder.ingestion.profile.HeaderFooterConfig
import kotlin.math.ceil
import kotlin.math.max

/**
 * Removes running headers and footers: lines near the top or bottom of a page that repeat on many pages,
 * ignoring digits so that page numbers and dates do not make them look different. Lone page numbers in
 * those zones are removed too.
 */
class HeaderFooterFilter(
    private val config: HeaderFooterConfig = HeaderFooterConfig(),
) {
    fun filter(pages: List<List<TextLine>>): List<List<TextLine>> {
        if (pages.isEmpty()) return pages
        val zone = config.zoneLines
        val pagesPerLine = mutableMapOf<String, MutableSet<Int>>()
        pages.forEachIndexed { index, lines ->
            zoneIndices(lines.size, zone).forEach { i -> pagesPerLine.getOrPut(normalize(lines[i].text)) { mutableSetOf() } += index }
        }
        val minPages = max(2, ceil(pages.size * config.minPageRatio).toInt())
        val repeated = pagesPerLine.filterValues { it.size >= minPages }.keys
        return pages.map { lines ->
            val zoneIndices = zoneIndices(lines.size, zone)
            lines.filterIndexed { i, line ->
                i !in zoneIndices || (normalize(line.text) !in repeated && !PAGE_NUMBER.matches(line.text))
            }
        }
    }

    private fun zoneIndices(
        size: Int,
        zone: Int,
    ): Set<Int> = ((0 until minOf(zone, size)) + (max(0, size - zone) until size)).toSet()

    private fun normalize(text: String) =
        text
            .lowercase()
            .replace(Regex("\\d+"), "#")
            .replace(Regex("\\s+"), " ")
            .trim()

    private companion object {
        // Language-neutral; worded page labels ("page 3") are caught by repetition instead.
        val PAGE_NUMBER = Regex("^\\s*[-–—]?\\s*\\d+\\s*[-–—]?(\\s*/\\s*\\d+)?\\s*$")
    }
}
