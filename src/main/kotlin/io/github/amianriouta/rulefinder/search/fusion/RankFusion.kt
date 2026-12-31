package io.github.amianriouta.rulefinder.search.fusion

/** One ranked list of results from a retrieval method, best first. */
data class RankedList<S>(
    val source: S,
    val keys: List<String>,
)

data class FusedResult<S>(
    val key: String,
    val score: Double,
    /** The retrieval methods that found this key. */
    val sources: Set<S>,
)

/**
 * Reciprocal Rank Fusion: each list contributes 1 / (k + rank) for every key it contains, so a key found by
 * several methods, or ranked high by one, comes first. Only ranks matter, not the incomparable scores of the
 * methods. Ties keep the order in which keys first appear in the lists.
 */
class RankFusion(
    private val k: Int = 60,
) {
    init {
        require(k > 0) { "k must be positive" }
    }

    fun <S> fuse(
        lists: List<RankedList<S>>,
        limit: Int,
    ): List<FusedResult<S>> {
        val scores = LinkedHashMap<String, Double>()
        val sources = mutableMapOf<String, MutableSet<S>>()
        for (list in lists) {
            list.keys.distinct().forEachIndexed { index, key ->
                scores.merge(key, 1.0 / (k + index + 1), Double::plus)
                sources.getOrPut(key) { linkedSetOf() } += list.source
            }
        }
        val firstSeen = scores.keys.withIndex().associate { (index, key) -> key to index }
        return scores.entries
            .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { firstSeen.getValue(it.key) })
            .take(limit)
            .map { FusedResult(it.key, it.value, sources.getValue(it.key)) }
    }
}
