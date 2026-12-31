package io.github.amianriouta.rulefinder.config.ai

import io.micrometer.observation.ObservationRegistry
import org.springframework.ai.embedding.EmbeddingModel
import org.springframework.ai.ollama.OllamaEmbeddingModel
import org.springframework.ai.ollama.api.OllamaApi
import org.springframework.ai.ollama.api.OllamaEmbeddingOptions
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Primary

/**
 * The only Ollama-specific code. The Spring AI properties do not expose `num_gpu` for embeddings, so the
 * embedding model is built here from configuration, and its options are sent with every request so that none
 * is lost. Spring AI's own embedding model backs off because this bean exists; the rest of the application
 * only sees the primary `EmbeddingModel`.
 */
@Configuration
@ConditionalOnProperty(name = ["spring.ai.model.embedding"], havingValue = "ollama", matchIfMissing = true)
class OllamaConfig {
    @Bean
    fun ollamaEmbeddingModel(
        ollamaApi: OllamaApi,
        properties: AiProperties,
        observationRegistry: ObjectProvider<ObservationRegistry>,
    ): OllamaEmbeddingModel =
        OllamaEmbeddingModel
            .builder()
            .ollamaApi(ollamaApi)
            .options(embeddingOptions(properties))
            .observationRegistry(observationRegistry.getIfUnique { ObservationRegistry.NOOP })
            .build()

    @Bean
    @Primary
    fun embeddingModel(
        ollama: OllamaEmbeddingModel,
        properties: AiProperties,
    ): EmbeddingModel = ConfiguredEmbeddingModel(ollama, embeddingOptions(properties), properties.embedding.dimensions)

    private fun embeddingOptions(properties: AiProperties): OllamaEmbeddingOptions =
        properties.embedding.let {
            OllamaEmbeddingOptions
                .builder()
                .model(it.model)
                .numGPU(it.numGpu)
                .keepAlive(it.keepAlive)
                .truncate(true)
                .build()
        }
}
