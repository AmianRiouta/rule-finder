package io.github.amianriouta.rulefinder.config.ai

import org.springframework.ai.document.Document
import org.springframework.ai.embedding.EmbeddingModel
import org.springframework.ai.embedding.EmbeddingOptions
import org.springframework.ai.embedding.EmbeddingRequest
import org.springframework.ai.embedding.EmbeddingResponse

/**
 * Sends the configured options with every request. Spring AI 2.1 drops some default options, such as
 * `keep_alive`, when a request carries none, and does not merge partial request options with the defaults.
 */
class ConfiguredEmbeddingModel(
    private val delegate: EmbeddingModel,
    private val options: EmbeddingOptions,
    private val dimensions: Int,
) : EmbeddingModel {
    override fun call(request: EmbeddingRequest): EmbeddingResponse =
        delegate.call(EmbeddingRequest(request.instructions.filterNotNull(), options))

    override fun embed(document: Document): FloatArray =
        call(EmbeddingRequest(listOf(getEmbeddingContent(document).orEmpty()), null)).result.output

    /** The configured value: the default implementation would call the model to find out. */
    override fun dimensions(): Int = dimensions
}
