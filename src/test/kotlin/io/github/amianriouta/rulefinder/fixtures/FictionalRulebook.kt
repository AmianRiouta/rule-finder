package io.github.amianriouta.rulefinder.fixtures

import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import java.io.ByteArrayOutputStream

/**
 * Generates the rulebook of "Lumen Orchard", a fictional game: two columns per page, a running header and
 * footer, and a title spanning both columns on the first page. No PDF file is committed.
 */
object FictionalRulebook {
    sealed interface Block

    data class Heading(
        val text: String,
    ) : Block

    data class Paragraph(
        val text: String,
    ) : Block

    /** Each page holds a left and a right column. */
    data class Page(
        val left: List<Block>,
        val right: List<Block>,
    )

    private val editions = java.util.concurrent.ConcurrentHashMap<Int, ByteArray>()

    /** The same edition is always the same file: PDFBox would otherwise write a new document id each time. */
    fun edition(version: Int): ByteArray = editions.computeIfAbsent(version) { render(pages(it), "Lumen Orchard - Rulebook v$it") }.copyOf()

    fun pages(version: Int): List<Page> =
        listOf(
            Page(
                left =
                    listOf(
                        Heading("1. Setup"),
                        Heading("1.1 The Orchard Board"),
                        Paragraph(
                            "Place the orchard board in the middle of the table. Each player takes a basket and three lantern " +
                                "tokens of their colour. Shuffle the seed deck and deal four seeds to each player.",
                        ),
                        Heading("1.2 First Player"),
                        Paragraph(
                            if (version == 1) {
                                "The player who most recently watered a plant goes first. Play continues clockwise. See 2.1 for the turn sequence."
                            } else {
                                "The youngest player goes first. Play continues clockwise. See 2.1 for the turn sequence."
                            },
                        ),
                        Heading("2. Playing a Turn"),
                        Heading("2.1 Turn Sequence"),
                        Paragraph(
                            "On your turn, perform the following steps in order: plant, tend, then harvest. You may skip " +
                                "tending, but never planting. See rule 2.3 for harvesting.",
                        ),
                    ),
                right =
                    listOf(
                        Heading("2.2 Planting"),
                        Paragraph(
                            "Choose one seed from your hand and place it face up on an empty plot adjacent to one of your " +
                                "lanterns. A plot can hold only one seed at a time.",
                        ),
                        Heading("2.3 Harvesting"),
                        Paragraph(
                            "Harvest every ripe plant on a plot lit by one of your lanterns. Put the fruit in your basket " +
                                "and return the seed card to the bottom of the seed deck. A plant ripens two turns after it " +
                                "is planted; turn its card sideways each turn to keep track.",
                        ),
                    ),
            ),
            Page(
                left =
                    listOf(
                        Heading("3. Scoring"),
                        Heading("3.1 Fruit Points"),
                        Paragraph(
                            "Each harvested fruit is worth one point. Golden fruit is worth three points. See 9.9 for " +
                                "optional variants.",
                        ),
                        Heading("3.2 End of the Game"),
                        Paragraph(
                            "The game ends when the seed deck is empty and every player has had the same number of turns. " +
                                "The player with the most points wins.",
                        ),
                    ),
                // Edition 2 replaces the ties rule with a solo variant; edition 3 brings the ties rule back.
                right =
                    listOfNotNull(
                        Heading("3.3 Ties").takeIf { version != 2 },
                        Paragraph("Share the win.").takeIf { version != 2 },
                        Heading("3.4 Solo Variant").takeIf { version >= 2 },
                        Paragraph(
                            "Play against the night deck: reveal one night card after each of your turns and discard the seeds it names.",
                        ).takeIf { version >= 2 },
                    ),
            ),
        )

    private val font = PDType1Font(Standard14Fonts.FontName.HELVETICA)
    private val bold = PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD)
    private const val SIZE = 10f
    private const val LEADING = 14f
    private const val LEFT_X = 50f
    private const val RIGHT_X = 315f
    private const val COLUMN_WIDTH = 230f

    private fun render(
        pages: List<Page>,
        header: String,
    ): ByteArray =
        PDDocument().use { document ->
            pages.forEachIndexed { index, content ->
                val page = PDPage(PDRectangle.A4)
                document.addPage(page)
                val top = page.mediaBox.height
                PDPageContentStream(document, page).use { stream ->
                    text(stream, font, 9f, LEFT_X, top - 30f, header)
                    var start = top - 70f
                    if (index == 0) {
                        text(stream, bold, 14f, 150f, start, "LUMEN ORCHARD COMPLETE RULES FOR TWO TO FOUR PLAYERS")
                        start -= 30f
                    }
                    column(stream, content.left, LEFT_X, start)
                    column(stream, content.right, RIGHT_X, start)
                    text(stream, font, 9f, 280f, 30f, "Page ${index + 1}")
                }
            }
            ByteArrayOutputStream().also { document.save(it) }.toByteArray()
        }

    private fun column(
        stream: PDPageContentStream,
        blocks: List<Block>,
        x: Float,
        start: Float,
    ) {
        var y = start
        for (block in blocks) {
            when (block) {
                is Heading -> {
                    y -= 4f
                    text(stream, bold, SIZE, x, y, block.text)
                    y -= LEADING
                }

                is Paragraph -> {
                    wrap(block.text).forEach { line ->
                        text(stream, font, SIZE, x, y, line)
                        y -= LEADING
                    }
                }
            }
        }
    }

    private fun wrap(text: String): List<String> {
        val lines = mutableListOf<String>()
        var line = ""
        for (word in text.split(' ')) {
            val candidate = if (line.isEmpty()) word else "$line $word"
            if (font.getStringWidth(candidate) / 1000 * SIZE > COLUMN_WIDTH) {
                lines += line
                line = word
            } else {
                line = candidate
            }
        }
        if (line.isNotEmpty()) lines += line
        return lines
    }

    private fun text(
        stream: PDPageContentStream,
        font: PDType1Font,
        size: Float,
        x: Float,
        y: Float,
        text: String,
    ) {
        stream.beginText()
        stream.setFont(font, size)
        stream.newLineAtOffset(x, y)
        stream.showText(text)
        stream.endText()
    }
}
