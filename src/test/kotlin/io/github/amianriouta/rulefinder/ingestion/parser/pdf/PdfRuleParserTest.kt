package io.github.amianriouta.rulefinder.ingestion.parser.pdf

import io.github.amianriouta.rulefinder.fixtures.FictionalRulebook
import io.github.amianriouta.rulefinder.ingestion.parser.ImportAnalyzer
import io.github.amianriouta.rulefinder.ingestion.parser.WarningCode
import io.github.amianriouta.rulefinder.ingestion.profile.ImportProfileLoader
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.nio.file.Path

class PdfRuleParserTest {
    private val profile = ImportProfileLoader(listOf(Path.of("examples/profiles"))).load("lumen-orchard-rulebook")!!

    private fun analyze(version: Int) =
        ImportAnalyzer(profile.key, profile.references, profile.checks)
            .analyze(PdfRuleParser(profile.pdf!!).parse(FictionalRulebook.edition(version)))

    @Test
    fun `reads a two-column rulebook in order, by heading, with page numbers`() {
        val result = analyze(1)
        assertThat(result.rules.map { it.key }).containsExactly(
            "core.1.1",
            "core.1.2",
            "core.2.1",
            "core.2.2",
            "core.2.3",
            "core.3.1",
            "core.3.2",
            "core.3.3",
        )
        assertThat(result.rules.map { it.page }).containsExactly(1, 1, 1, 1, 1, 2, 2, 2)
        assertThat(result.rules.map { it.section }.distinct()).containsExactly("Setup", "Playing a Turn", "Scoring")
        val harvesting = result.rules.single { it.key == "core.2.3" }
        assertThat(harvesting.title).isEqualTo("Harvesting")
        assertThat(harvesting.body).startsWith("Harvest every ripe plant").endsWith("to keep track.")
        assertThat(result.rules.single { it.key == "core.2.1" }.references).containsExactly("core.2.3")
    }

    @Test
    fun `removes running headers and footers and reports review warnings`() {
        val result = analyze(1)
        val text = result.rules.joinToString("\n") { it.title + "\n" + it.body }
        assertThat(text).doesNotContain("Rulebook v1").doesNotContain("Page 1").doesNotContain("Page 2")
        assertThat(result.warnings.map { it.code to it.ruleKey }).contains(
            WarningCode.SKIPPED_TEXT to null,
            WarningCode.SHORT_RULE to "core.3.3",
            WarningCode.UNRESOLVED_REFERENCE to "core.3.1",
        )
    }

    @Test
    fun `keys of unchanged rules survive a new edition`() {
        val first = analyze(1).rules.associateBy { it.key }
        val second = analyze(2).rules.associateBy { it.key }
        assertThat(second.keys).containsAll(first.keys - "core.3.3").contains("core.3.4")
        assertThat(second.getValue("core.2.2").body).isEqualTo(first.getValue("core.2.2").body)
        assertThat(second.getValue("core.1.2").body).isNotEqualTo(first.getValue("core.1.2").body)
    }

    @Test
    fun `rejects files that are not readable PDF documents`() {
        assertThatThrownBy { PdfRuleParser(profile.pdf!!).parse("%PDF-1.7 truncated".toByteArray()) }
            .isInstanceOf(PdfParseException::class.java)
    }
}
