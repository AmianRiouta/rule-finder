package io.github.amianriouta.rulefinder.search.service

import io.github.amianriouta.rulefinder.config.ai.AiProperties
import io.github.amianriouta.rulefinder.search.model.EmbeddingText
import io.github.amianriouta.rulefinder.search.repository.EmbeddingRepository
import org.slf4j.LoggerFactory
import org.springframework.ai.embedding.EmbeddingModel
import org.springframework.stereotype.Service
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Computes the vectors of rule texts and search queries. The model is never called inside a database
 * transaction, and a model that is down never blocks a publication or a search: missing vectors are
 * backfilled later.
 */
@Service
class EmbeddingService(
    private val model: EmbeddingModel,
    private val repository: EmbeddingRepository,
    properties: AiProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val settings = properties.embedding
    private val executor = Executors.newVirtualThreadPerTaskExecutor()

    val modelName: String get() = settings.model

    /** Embeds the texts a draft will have once published. Returns false when the model failed. */
    fun embedBatch(batchId: Long): Boolean = embedAll { limit -> repository.missingForBatch(batchId, settings.model, limit) }

    /** Embeds published texts without a vector, in one ruleset or everywhere. Returns false when the model failed. */
    fun backfill(rulesetId: Long? = null): Boolean = embedAll { limit -> repository.missingForPublished(settings.model, limit, rulesetId) }

    /** The query vector, or null when the model is unavailable or slower than the time budget. */
    fun embedQuery(query: String): FloatArray? {
        val future = executor.submit<FloatArray> { model.embed(query) }
        return try {
            future.get(settings.queryTimeout.toMillis(), TimeUnit.MILLISECONDS).takeIf { it.size == settings.dimensions }
        } catch (_: TimeoutException) {
            future.cancel(true)
            log.warn("Embedding the search query took longer than {}: searching without vectors", settings.queryTimeout)
            null
        } catch (e: ExecutionException) {
            log.warn("Embedding model unavailable, searching without vectors: {}", e.cause?.javaClass?.simpleName)
            null
        }
    }

    private fun embedAll(missing: (Int) -> List<EmbeddingText>): Boolean {
        var embedded = 0
        while (true) {
            val texts = missing(settings.batchSize)
            if (texts.isEmpty()) break
            val vectors =
                try {
                    model.embed(texts.map { it.text })
                } catch (e: RuntimeException) {
                    // The exception type is enough: messages may quote the request, which holds rule text.
                    log.warn(
                        "Embedding model unavailable after {} texts ({}); the rest will be backfilled",
                        embedded,
                        e.javaClass.simpleName,
                    )
                    return false
                }
            check(vectors.size == texts.size) { "The embedding model returned ${vectors.size} vectors for ${texts.size} texts" }
            vectors.forEach {
                check(
                    it.size == settings.dimensions,
                ) { "The embedding model returned ${it.size} dimensions, expected ${settings.dimensions}" }
            }
            repository.save(settings.model, texts.map { it.hash }.zip(vectors).toMap())
            embedded += texts.size
        }
        if (embedded > 0) log.info("Embedded {} texts with {}", embedded, settings.model)
        return true
    }
}
