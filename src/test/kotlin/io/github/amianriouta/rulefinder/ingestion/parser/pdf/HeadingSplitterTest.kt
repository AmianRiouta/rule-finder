package io.github.amianriouta.rulefinder.ingestion.parser.pdf

import io.github.amianriouta.rulefinder.ingestion.parser.WarningCode
import io.github.amianriouta.rulefinder.ingestion.profile.HeadingConfig
import io.github.amianriouta.rulefinder.ingestion.profile.HeadingRole
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class HeadingSplitterTest {
    private val splitter =
        HeadingSplitter(
            listOf(
                HeadingConfig("^(?<number>\\d+)\\.\\s+(?<title>\\p{Lu}[\\p{L} ]+)$", HeadingRole.SECTION),
                HeadingConfig("^(?<number>\\d+\\.\\d+)\\s+(?<title>\\p{Lu}.+)$", HeadingRole.RULE),
            ),
            ignoreLines = listOf("^Draft copy$"),
        )

    private fun line(
        text: String,
        page: Int = 1,
        paragraphEnd: Boolean = false,
    ) = TextLine(page, text, paragraphEnd)

    @Test
    fun `splits at rule headings and assigns sections, numbers and heading pages`() {
        val result =
            splitter.split(
                listOf(
                    line("Introduction text before any rule"),
                    line("1. Setup"),
                    line("1.1 Board"),
                    line("Place the board."),
                    line("1.2 Tokens"),
                    line("Take the tokens", page = 1),
                    line("and keep them.", page = 2),
                    line("2. Turns", page = 2),
                    line("Draft copy", page = 2),
                    line("2.1 Order", page = 2),
                    line("Play clockwise.", page = 2),
                ),
            )
        assertThat(result.rules.map { Triple(it.sourceKey, it.section, it.title) })
            .containsExactly(Triple("1.1", "Setup", "Board"), Triple("1.2", "Setup", "Tokens"), Triple("2.1", "Turns", "Order"))
        assertThat(result.rules.map { it.page }).containsExactly(1, 1, 2)
        assertThat(result.rules[1].body).isEqualTo("Take the tokens and keep them.")
        assertThat(result.rules[2].body).isEqualTo("Play clockwise.")
        assertThat(result.warnings.single().code).isEqualTo(WarningCode.SKIPPED_TEXT)
    }

    @Test
    fun `never splits a long rule by length`() {
        val body = (1..400).map { line("Sentence number $it of a very long rule.") }
        val result = splitter.split(listOf(line("1.1 Long")) + body + line("1.2 Next") + line("Short body."))
        assertThat(result.rules).hasSize(2)
        assertThat(result.rules.first().body).startsWith("Sentence number 1 ").endsWith("Sentence number 400 of a very long rule.")
    }

    @Test
    fun `joins hyphenated words and keeps paragraph breaks`() {
        val joined =
            HeadingSplitter.joinLines(
                listOf(
                    line("The play-"),
                    line("er moves a well-"),
                    line("Known piece.", paragraphEnd = true),
                    line("Then the turn ends."),
                ),
            )
        assertThat(joined).isEqualTo("The player moves a well- Known piece.\nThen the turn ends.")
    }
}
