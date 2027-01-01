package io.github.amianriouta.rulefinder.ingestion.util

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class LanguageGuessTest {
    @Test
    fun `warns when another language has clearly more stop words`() {
        val shares = mapOf("english" to 0.08, "french" to 0.41, "spanish" to 0.12)
        assertThat(LanguageGuess.mismatch(shares, "english")).isEqualTo("french")
        assertThat(LanguageGuess.mismatch(shares, "french")).isNull()
    }

    @Test
    fun `stays silent when unsure`() {
        // Close languages, or text that is not running prose in any of them.
        assertThat(LanguageGuess.mismatch(mapOf("danish" to 0.30, "norwegian" to 0.34), "danish")).isNull()
        assertThat(LanguageGuess.mismatch(mapOf("english" to 0.02, "french" to 0.15), "english")).isNull()
        // A language without stop words cannot be checked.
        assertThat(LanguageGuess.mismatch(mapOf("english" to 0.45), "simple")).isNull()
        assertThat(LanguageGuess.mismatch(emptyMap(), "english")).isNull()
    }

    @Test
    fun `needs enough words`() {
        assertThat(LanguageGuess.hasEnoughWords("Cost 3. Night.")).isFalse()
        assertThat(LanguageGuess.hasEnoughWords((1..40).joinToString(" ") { "word" })).isTrue()
    }
}
