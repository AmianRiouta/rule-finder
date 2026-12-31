package io.github.amianriouta.rulefinder.ask.pipeline

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ContextBudgetTest {
    // 1 character per token keeps the arithmetic readable.
    private val budget = ContextBudget(contextTokens = 100, answerTokens = 20, charsPerToken = 1.0)

    @Test
    fun `keeps every rule that fits`() {
        val fit = budget.fit(listOf("x".repeat(10)), listOf("a".repeat(30), "b".repeat(30)), { it })
        assertThat(fit.kept).hasSize(2)
        assertThat(fit.dropped).isEmpty()
    }

    @Test
    fun `drops the lowest-ranked rules, whole, from the first one that does not fit`() {
        val rules = listOf("a".repeat(30), "b".repeat(40), "c".repeat(5))
        val fit = budget.fit(listOf("x".repeat(10)), rules, { it })
        assertThat(fit.kept).containsExactly(rules[0])
        // "c" would fit, but a lower-ranked rule never replaces a higher-ranked one.
        assertThat(fit.dropped).containsExactly(rules[1], rules[2])
        assertThat(fit.kept + fit.dropped).allMatch { it.length in setOf(30, 40, 5) }
    }

    @Test
    fun `keeps nothing when even the best rule is too long`() {
        val fit = budget.fit(emptyList(), listOf("a".repeat(200)), { it })
        assertThat(fit.kept).isEmpty()
        assertThat(fit.dropped).hasSize(1)
    }

    @Test
    fun `estimates tokens cautiously, rounding up`() {
        assertThat(ContextBudget(10, 1, 3.0).estimate("abcd")).isEqualTo(2)
    }
}
