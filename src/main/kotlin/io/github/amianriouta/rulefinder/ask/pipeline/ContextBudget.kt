package io.github.amianriouta.rulefinder.ask.pipeline

import kotlin.math.ceil

data class Fit<T>(
    val kept: List<T>,
    val dropped: List<T>,
)

/**
 * Fits the rules into the model's context window, keeping room for the answer. Rules are kept in rank order;
 * when one does not fit, it and every lower-ranked rule are dropped. A rule is never truncated.
 */
class ContextBudget(
    private val contextTokens: Int,
    private val answerTokens: Int,
    private val charsPerToken: Double,
) {
    fun estimate(text: String): Int = ceil(text.length / charsPerToken).toInt()

    fun <T> fit(
        fixedText: List<String>,
        items: List<T>,
        render: (T) -> String,
    ): Fit<T> {
        var available = contextTokens - answerTokens - fixedText.sumOf(::estimate)
        val kept = mutableListOf<T>()
        for ((index, item) in items.withIndex()) {
            val cost = estimate(render(item)) + 1
            if (cost > available) return Fit(kept, items.subList(index, items.size))
            available -= cost
            kept += item
        }
        return Fit(kept, emptyList())
    }
}
