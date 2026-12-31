package io.github.amianriouta.rulefinder.ingestion.parser

import io.github.amianriouta.rulefinder.ingestion.profile.CheckConfig
import io.github.amianriouta.rulefinder.ingestion.profile.KeyConfig
import io.github.amianriouta.rulefinder.ingestion.profile.KeyStrategy
import io.github.amianriouta.rulefinder.ingestion.profile.ReferenceConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ImportAnalyzerTest {
    private val analyzer =
        ImportAnalyzer(
            KeyConfig(KeyStrategy.NUMBER, "core."),
            ReferenceConfig(patterns = listOf("(?i)see (?<key>\\d+(?:\\.\\d+)+)")),
            CheckConfig(minLength = 10, maxLength = 60),
        )

    private fun rule(
        number: String?,
        body: String,
        title: String = "Title $number",
    ) = RawRule("Section", title, body, sourceKey = number)

    @Test
    fun `assigns positions and resolves references within the import and other scopes`() {
        val result =
            analyzer.analyze(
                ParseResult(
                    listOf(
                        rule("1.1", "See 1.2 and see 5.1 for details."),
                        rule("1.2", "Refers to itself: see 1.2 again."),
                    ),
                ),
                externalKeys = setOf("core.5.1"),
            )
        assertThat(result.rules.map { it.position }).containsExactly(1, 2)
        assertThat(result.rules[0].references).containsExactlyInAnyOrder("core.1.2", "core.5.1")
        assertThat(result.rules[1].references).isEmpty()
        assertThat(result.warnings).isEmpty()
    }

    @Test
    fun `reports duplicate keys, suspicious lengths and unresolved references`() {
        val result =
            analyzer.analyze(
                ParseResult(
                    listOf(
                        rule("1.1", "A normal body of text."),
                        rule("1.1", "Another rule numbered the same."),
                        rule("1.2", "Tiny"),
                        rule("1.3", "x".repeat(61)),
                        rule("1.4", "Please see 9.9 for more."),
                        rule(null, "A rule without a number.", title = "Loose Rule"),
                    ),
                ),
            )
        assertThat(result.rules.map { it.key })
            .containsExactly("core.1.1", "core.1.1-dup2", "core.1.2", "core.1.3", "core.1.4", "core.section.loose-rule")
        assertThat(result.warnings.map { it.code to it.ruleKey }).containsExactlyInAnyOrder(
            WarningCode.DUPLICATE_KEY to "core.1.1-dup2",
            WarningCode.SHORT_RULE to "core.1.2",
            WarningCode.LONG_RULE to "core.1.3",
            WarningCode.UNRESOLVED_REFERENCE to "core.1.4",
            WarningCode.MISSING_KEY to "core.section.loose-rule",
        )
        assertThat(result.warnings.map { it.detail }).noneMatch { it.contains("normal body") }
    }
}
