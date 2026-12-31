package io.github.amianriouta.rulefinder.fixtures

import org.springframework.ai.document.Document
import org.springframework.ai.embedding.Embedding
import org.springframework.ai.embedding.EmbeddingModel
import org.springframework.ai.embedding.EmbeddingRequest
import org.springframework.ai.embedding.EmbeddingResponse
import org.springframework.web.client.ResourceAccessException
import java.util.Collections
import kotlin.math.sqrt

/**
 * A deterministic stand-in for the embedding model: a bag of words hashed into the configured number of
 * dimensions, with a few synonyms so that a query can match a rule worded differently. It can be made
 * unavailable or slow, like an Ollama server that is down or overloaded.
 */
class FakeEmbeddingModel(
    private val dimensions: Int = 1024,
) : EmbeddingModel {
    @Volatile
    var available = true

    @Volatile
    var delayMillis = 0L

    /** Every text sent to the model, to check that nothing is embedded twice. */
    val embedded: MutableList<String> = Collections.synchronizedList(mutableListOf())

    fun reset() {
        available = true
        delayMillis = 0
        embedded.clear()
    }

    override fun call(request: EmbeddingRequest): EmbeddingResponse {
        if (delayMillis > 0) Thread.sleep(delayMillis)
        if (!available) throw ResourceAccessException("Connection refused")
        embedded += request.instructions
        return EmbeddingResponse(request.instructions.mapIndexed { index, text -> Embedding(vector(text), index) })
    }

    override fun embed(document: Document): FloatArray = call(EmbeddingRequest(listOf(document.text!!), null)).result.output

    override fun dimensions(): Int = dimensions

    private fun vector(text: String): FloatArray {
        val values = FloatArray(dimensions)
        values[0] = 0.01f // never a zero vector, whose cosine distance is undefined
        WORD
            .findAll(text.lowercase())
            .map { it.value.removeSuffix("s") }
            .filter { it.length > 2 }
            .map { SYNONYMS[it] ?: it }
            .forEach { values[1 + Math.floorMod(it.hashCode(), dimensions - 1)] += 1f }
        val norm = sqrt(values.sumOf { (it * it).toDouble() }).toFloat()
        return FloatArray(dimensions) { values[it] / norm }
    }

    private companion object {
        val WORD = Regex("[a-z]+")
        val SYNONYMS = mapOf("pome" to "fruit", "apple" to "fruit", "beginning" to "setup", "prepare" to "setup")
    }
}
