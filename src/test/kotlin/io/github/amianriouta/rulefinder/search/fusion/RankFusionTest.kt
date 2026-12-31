package io.github.amianriouta.rulefinder.search.fusion

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Test

class RankFusionTest {
    private val fusion = RankFusion(k = 60)

    @Test
    fun `scores each key by the sum of its reciprocal ranks`() {
        val fused = fusion.fuse(listOf(RankedList("text", listOf("a", "b", "c")), RankedList("title", listOf("b", "d"))), limit = 10)
        assertThat(fused.map { it.key }).containsExactly("b", "a", "d", "c")
        assertThat(fused.first().score).isCloseTo(1.0 / 62 + 1.0 / 61, within(1e-12))
        assertThat(fused.first().sources).containsExactly("text", "title")
        assertThat(fused.single { it.key == "c" }.sources).containsExactly("text")
    }

    @Test
    fun `a key found by several methods beats a key ranked first by one`() {
        val fused =
            fusion.fuse(
                listOf(RankedList(1, listOf("solo", "both")), RankedList(2, listOf("other", "both")), RankedList(3, listOf("both"))),
                limit = 3,
            )
        assertThat(fused.first().key).isEqualTo("both")
    }

    @Test
    fun `ties keep the order of first appearance, duplicates count once, and the limit applies`() {
        val fused = fusion.fuse(listOf(RankedList("x", listOf("a", "a", "b")), RankedList("y", listOf("b", "a"))), limit = 1)
        assertThat(fused.map { it.key }).containsExactly("a")
        assertThat(fusion.fuse(listOf(RankedList("x", listOf("p")), RankedList("y", listOf("q"))), limit = 5).map { it.key })
            .containsExactly("p", "q")
    }

    @Test
    fun `empty input gives no result and k must be positive`() {
        assertThat(fusion.fuse(emptyList<RankedList<String>>(), limit = 5)).isEmpty()
        assertThat(fusion.fuse(listOf(RankedList("x", emptyList())), limit = 5)).isEmpty()
        assertThatThrownBy { RankFusion(0) }.isInstanceOf(IllegalArgumentException::class.java)
    }
}
