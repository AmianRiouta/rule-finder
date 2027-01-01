package io.github.amianriouta.rulefinder.ingestion.parser.pdf

import io.github.amianriouta.rulefinder.ingestion.parser.ParseResult
import io.github.amianriouta.rulefinder.ingestion.profile.PdfConfig
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.pdfbox.text.TextPosition

class PdfParseException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/** PDF → glyphs (PDFBox) → reading-order lines → without headers and footers → rules split at headings. */
class PdfRuleParser(
    private val config: PdfConfig,
) {
    /** [progress] receives the percentage of pages read, after each page. */
    fun parse(
        bytes: ByteArray,
        progress: (Int) -> Unit = {},
    ): ParseResult {
        val pages =
            try {
                Loader.loadPDF(bytes).use { document ->
                    if (document.isEncrypted) throw PdfParseException("Encrypted PDF files are not supported")
                    GlyphCollector(progress).collect(document)
                }
            } catch (e: java.io.IOException) {
                throw PdfParseException("The file is not a readable PDF", e)
            }
        val layout = ColumnLayout(config.columns)
        val lines = HeaderFooterFilter(config.headerFooter).filter(pages.map(layout::lines))
        return HeadingSplitter(config.headings, config.ignoreLines).split(lines.flatten())
    }

    private class GlyphCollector(
        private val progress: (Int) -> Unit,
    ) : PDFTextStripper() {
        private val pages = mutableListOf<PageGlyphs>()
        private var pageCount = 1
        private var current = mutableListOf<Glyph>()
        private var width = 0f

        fun collect(document: PDDocument): List<PageGlyphs> {
            sortByPosition = false
            pageCount = document.numberOfPages.coerceAtLeast(1)
            getText(document)
            return pages
        }

        override fun startPage(page: PDPage) {
            current = mutableListOf()
            width = page.cropBox.width
        }

        override fun endPage(page: PDPage) {
            pages += PageGlyphs(currentPageNo, width, current)
            progress(currentPageNo * 100 / pageCount)
        }

        override fun processTextPosition(text: TextPosition) {
            if (text.dir != 0f) return
            current += Glyph(text.unicode, text.xDirAdj, text.yDirAdj, text.widthDirAdj, text.fontSizeInPt)
        }
    }
}
