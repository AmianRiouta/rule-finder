package io.github.amianriouta.rulefinder.config.ai

import io.micrometer.observation.ObservationRegistry
import org.springframework.ai.chat.model.ChatModel
import org.springframework.ai.embedding.EmbeddingModel
import org.springframework.ai.ollama.OllamaChatModel
import org.springframework.ai.ollama.OllamaEmbeddingModel
import org.springframework.ai.ollama.api.OllamaApi
import org.springframework.ai.ollama.api.OllamaChatOptions
import org.springframework.ai.ollama.api.OllamaEmbeddingOptions
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Primary
import org.springframework.core.retry.RetryPolicy
import org.springframework.core.retry.RetryTemplate

/**
 * The only Ollama-specific code. The models are built here from `rulefinder.ai.*`, and their options are sent
 * with every request so that none is lost (Spring AI 2.1 drops some defaults, such as `keep_alive`). Spring AI's
 * own models back off because these beans exist; the rest of the application only sees the primary
 * `EmbeddingModel` and `ChatModel`.
 */
@Configuration
class OllamaConfig {
    @Bean
    @ConditionalOnProperty(name = ["spring.ai.model.embedding"], havingValue = "ollama", matchIfMissing = true)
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
    @ConditionalOnProperty(name = ["spring.ai.model.embedding"], havingValue = "ollama", matchIfMissing = true)
    fun embeddingModel(
        ollama: OllamaEmbeddingModel,
        properties: AiProperties,
    ): EmbeddingModel = ConfiguredEmbeddingModel(ollama, embeddingOptions(properties), properties.embedding.dimensions)

    /**
     * No tool calling: the ask pipeline is fixed, the model never acts. No retries either: Spring AI would retry
     * a refused connection for minutes, while an unavailable model must give 503 at once. The pipeline retries
     * an invalid reply itself, once.
     */
    @Bean
    @ConditionalOnProperty(name = ["spring.ai.model.chat"], havingValue = "ollama", matchIfMissing = true)
    fun ollamaChatModel(
        ollamaApi: OllamaApi,
        properties: AiProperties,
        observationRegistry: ObjectProvider<ObservationRegistry>,
    ): OllamaChatModel =
        OllamaChatModel
            .builder()
            .ollamaApi(ollamaApi)
            .options(chatOptions(properties))
            .retryTemplate(RetryTemplate(RetryPolicy.withMaxRetries(0)))
            .observationRegistry(observationRegistry.getIfUnique { ObservationRegistry.NOOP })
            .build()

    @Bean
    @Primary
    @ConditionalOnProperty(name = ["spring.ai.model.chat"], havingValue = "ollama", matchIfMissing = true)
    fun chatModel(
        ollama: OllamaChatModel,
        properties: AiProperties,
    ): ChatModel = ConfiguredChatModel(ollama, chatOptions(properties))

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

    private fun chatOptions(properties: AiProperties): OllamaChatOptions =
        properties.chat.let { chat ->
            OllamaChatOptions
                .builder()
                .model(chat.model)
                .numCtx(chat.contextSize)
                .numPredict(chat.maxAnswerTokens)
                .keepAlive(chat.keepAlive)
                .temperature(chat.temperature)
                .apply { chat.numGpu?.let { numGPU(it) } }
                .apply {
                    when (chat.think) {
                        true -> enableThinking()
                        false -> disableThinking()
                        null -> Unit
                    }
                }.build()
        }
}
