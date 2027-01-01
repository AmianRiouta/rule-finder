package io.github.amianriouta.rulefinder.ingestion.util

import io.github.amianriouta.rulefinder.ingestion.parser.ParsedRule

/**
 * Guesses whether a text is in another language than expected, from the share of its words that are stop
 * words of each language (the, of, and...): running text in a language has far more stop words of that
 * language than of any other. It only warns, so it stays cautious: short texts, and languages close to the
 * expected one, give no warning.
 */
object LanguageGuess {
    /** Enough running text for the shares to be meaningful, yet cheap to analyse. */
    const val SAMPLE_CHARS = 6_000
    private const val MIN_WORDS = 40

    /** Below this share, the text is not running prose in that language (lists, names, numbers). */
    private const val MIN_SHARE = 0.2

    /** How much more stop words the guessed language must have than the expected one. */
    private const val MARGIN = 1.5

    /** Titles and bodies, in document order, cut to the sample size. */
    fun sample(rules: List<ParsedRule>): String {
        val text = StringBuilder()
        for (rule in rules) {
            if (text.length >= SAMPLE_CHARS) break
            text
                .append(rule.title)
                .append('\n')
                .append(rule.body)
                .append('\n')
        }
        return text.take(SAMPLE_CHARS).toString()
    }

    fun hasEnoughWords(sample: String): Boolean = sample.split(Regex("\\W+")).count { it.length > 1 } >= MIN_WORDS

    /** The language the text seems to be in, when it is clearly not [expected]; null otherwise. */
    fun mismatch(
        shares: Map<String, Double>,
        expected: String,
    ): String? {
        // Languages without stop words (such as 'simple') cannot be checked.
        val expectedShare = shares[expected] ?: return null
        val (best, share) = shares.maxByOrNull { it.value } ?: return null
        return best.takeIf { it != expected && share >= MIN_SHARE && share >= expectedShare * MARGIN }
    }
}
