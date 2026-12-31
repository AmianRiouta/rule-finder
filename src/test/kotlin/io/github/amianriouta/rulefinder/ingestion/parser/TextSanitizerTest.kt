package io.github.amianriouta.rulefinder.ingestion.parser

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class TextSanitizerTest {
    @Test
    fun `removes control characters and unifies line breaks, keeping tabs`() {
        assertThat(TextSanitizer.clean("a\u0000b\u0007c\u001Bd\u007Fe")).isEqualTo("abcde")
        assertThat(TextSanitizer.clean("one\r\ntwo\rthree\n\tfour")).isEqualTo("one\ntwo\nthree\n\tfour")
    }

    @Test
    fun `cleans every text field of a rule, nested attributes included`() {
        val rule =
            RawRule(
                section = "S\u0000",
                title = "T\u0007",
                body = "B\u0000",
                sourceKey = "k\u0000",
                attributes = mapOf("a\u0000" to "v\u0000", "list" to listOf(mapOf("x" to "y\u0007")), "n" to 3),
                explicitReferences = listOf("r\u0000"),
            )
        assertThat(TextSanitizer.clean(rule)).isEqualTo(
            RawRule(
                "S",
                "T",
                "B",
                sourceKey = "k",
                attributes = mapOf("a" to "v", "list" to listOf(mapOf("x" to "y")), "n" to 3),
                explicitReferences = listOf("r"),
            ),
        )
    }
}
