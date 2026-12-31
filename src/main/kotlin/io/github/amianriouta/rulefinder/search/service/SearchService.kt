package io.github.amianriouta.rulefinder.search.service

import io.github.amianriouta.rulefinder.config.api.InputPatterns
import io.github.amianriouta.rulefinder.config.api.InvalidRequestException
import io.github.amianriouta.rulefinder.ruleset.service.RulesetService
import io.github.amianriouta.rulefinder.search.fusion.FusedResult
import io.github.amianriouta.rulefinder.search.fusion.RankFusion
import io.github.amianriouta.rulefinder.search.fusion.RankedList
import io.github.amianriouta.rulefinder.search.model.MatchSource
import io.github.amianriouta.rulefinder.search.model.SearchHit
import io.github.amianriouta.rulefinder.search.model.SearchProperties
import io.github.amianriouta.rulefinder.search.model.SearchResponse
import io.github.amianriouta.rulefinder.search.repository.EmbeddingRepository
import io.github.amianriouta.rulefinder.search.repository.SearchRepository
import org.springframework.stereotype.Service

/** Runs each retrieval method, then merges their rankings with Reciprocal Rank Fusion. */
@Service
class SearchService(
    private val rulesets: RulesetService,
    private val repository: SearchRepository,
    private val embeddings: EmbeddingService,
    private val embeddingRepository: EmbeddingRepository,
    private val properties: SearchProperties,
) {
    private val fusion = RankFusion(properties.fusionK)

    /** Not transactional: the query is embedded first, and the model is never called inside a transaction. */
    fun search(
        rulesetSlug: String,
        rawQuery: String,
        scope: String?,
    ): SearchResponse {
        val query = rawQuery.trim()
        if (query.isEmpty()) throw InvalidRequestException("The query must not be empty")
        if (query.length > properties.maxQueryLength) {
            throw InvalidRequestException("The query must have at most ${properties.maxQueryLength} characters")
        }
        if (!InputPatterns.isSingleLine(query)) throw InvalidRequestException("The query must be a single line without control characters")
        if (scope != null && (scope.length > 64 || !InputPatterns.isSingleLine(scope))) throw InvalidRequestException("Invalid scope")

        val ruleset = rulesets.get(rulesetSlug)
        val (fused, degraded) = rank(ruleset.id, query, scope, properties.limit, anyWord = false)
        val candidates = repository.candidates(ruleset.id, fused.map { it.key })
        val hits =
            fused.mapNotNull { result ->
                candidates[result.key]?.let {
                    SearchHit(it.key, it.scope, it.section, it.title, it.page, excerpt(it.body), result.score, result.sources)
                }
            }
        return SearchResponse(query, scope, hits, degraded)
    }

    /**
     * Ranks published rules with every retrieval method and fuses the rankings. With [anyWord], full-text search
     * matches rules containing any word of the query instead of all of them, which suits questions. The second
     * value is true when the embedding model was unavailable.
     */
    fun rank(
        rulesetId: Long,
        query: String,
        scope: String?,
        limit: Int,
        anyWord: Boolean,
    ): Pair<List<FusedResult<MatchSource>>, Boolean> {
        val vector = embeddings.embedQuery(query)
        val textQuery = if (anyWord) anyWordQuery(query) else query
        val lists =
            listOfNotNull(
                RankedList(MatchSource.FULL_TEXT, repository.fullText(rulesetId, scope, textQuery, properties.candidates)),
                RankedList(
                    MatchSource.TITLE,
                    repository.titles(rulesetId, scope, query, properties.titleSimilarity, properties.candidates),
                ),
                vector?.let {
                    val nearest =
                        embeddingRepository.nearest(
                            rulesetId,
                            scope,
                            embeddings.modelName,
                            it,
                            properties.vectorSimilarity,
                            properties.candidates,
                        )
                    RankedList(MatchSource.VECTOR, nearest)
                },
            )
        return fusion.fuse(lists, limit) to (vector == null)
    }

    /** `how do plants ripen` becomes `how or do or plants or ripen`; stop words are ignored by the text search. */
    private fun anyWordQuery(query: String): String =
        WORD
            .findAll(query)
            .map { it.value }
            .joinToString(" or ")
            .ifEmpty { query }

    private companion object {
        val WORD = Regex("[\\p{L}\\p{N}]+")
    }

    /** Cuts at a word boundary so the excerpt never ends in the middle of a word. */
    private fun excerpt(body: String): String {
        val max = properties.excerptLength
        if (body.length <= max) return body
        val cut = body.lastIndexOf(' ', max).takeIf { it > max / 2 } ?: max
        return body.substring(0, cut).trimEnd() + "…"
    }
}
