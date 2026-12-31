package io.github.amianriouta.rulefinder.search.service

import io.github.amianriouta.rulefinder.config.api.InputPatterns
import io.github.amianriouta.rulefinder.config.api.InvalidRequestException
import io.github.amianriouta.rulefinder.ruleset.service.RulesetService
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
        val vector = embeddings.embedQuery(query)
        val lists =
            listOfNotNull(
                RankedList(MatchSource.FULL_TEXT, repository.fullText(ruleset.id, scope, query, properties.candidates)),
                RankedList(
                    MatchSource.TITLE,
                    repository.titles(ruleset.id, scope, query, properties.titleSimilarity, properties.candidates),
                ),
                vector?.let {
                    val nearest =
                        embeddingRepository.nearest(
                            ruleset.id,
                            scope,
                            embeddings.modelName,
                            it,
                            properties.vectorSimilarity,
                            properties.candidates,
                        )
                    RankedList(MatchSource.VECTOR, nearest)
                },
            )
        val fused = fusion.fuse(lists, properties.limit)
        val candidates = repository.candidates(ruleset.id, fused.map { it.key })
        val hits =
            fused.mapNotNull { result ->
                candidates[result.key]?.let {
                    SearchHit(it.key, it.scope, it.section, it.title, it.page, excerpt(it.body), result.score, result.sources)
                }
            }
        return SearchResponse(query, scope, hits, degraded = vector == null)
    }

    /** Cuts at a word boundary so the excerpt never ends in the middle of a word. */
    private fun excerpt(body: String): String {
        val max = properties.excerptLength
        if (body.length <= max) return body
        val cut = body.lastIndexOf(' ', max).takeIf { it > max / 2 } ?: max
        return body.substring(0, cut).trimEnd() + "…"
    }
}
