package io.github.amianriouta.rulefinder.ask.pipeline

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ContextSelectorTest {
    private val a = contextRule("a", references = listOf("x", "b"))
    private val b = contextRule("b")
    private val c = contextRule("c", references = listOf("y"))
    private val x = contextRule("x", references = listOf("z"))
    private val y = contextRule("y")
    private val referenced = mapOf("x" to x, "b" to b, "y" to y, "z" to contextRule("z"))

    @Test
    fun `adds referenced rules right after the rule that needs them, one level only`() {
        val selected = ContextSelector.select(listOf(a, c), referenced, maxRules = 10)
        assertThat(selected.map { it.key }).containsExactly("a", "x", "b", "c", "y")
    }

    @Test
    fun `references count toward the limit and duplicates appear once`() {
        assertThat(ContextSelector.select(listOf(a, b, c), referenced, maxRules = 3).map { it.key }).containsExactly("a", "x", "b")
        assertThat(ContextSelector.select(listOf(a, c), referenced, maxRules = 1).map { it.key }).containsExactly("a")
    }

    @Test
    fun `ignores references to rules that are not published`() {
        val dangling = contextRule("d", references = listOf("missing"))
        assertThat(ContextSelector.select(listOf(dangling), emptyMap(), maxRules = 5).map { it.key }).containsExactly("d")
    }
}
