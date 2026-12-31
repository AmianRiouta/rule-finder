package io.github.amianriouta.rulefinder.config.ai

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties("rulefinder.ai")
data class AiProperties(
    val embedding: Embedding = Embedding(),
    val chat: Chat = Chat(),
) {
    /** Changing any of these needs only a restart: no code change, no data migration, no re-embedding. */
    data class Chat(
        val model: String = "qwen3.5:4b",
        /** Context window in tokens, set explicitly; the prompt is fitted to it. */
        val contextSize: Int = 8192,
        /** Upper bound of the answer length, in tokens; reserved in the context window. */
        val maxAnswerTokens: Int = 512,
        /** How long Ollama keeps the model loaded; a negative value keeps it loaded. */
        val keepAlive: String = "-1m",
        /** Reasoning before answering; off for small models, which otherwise spend their budget thinking. Null leaves the model default. */
        val think: Boolean? = false,
        val temperature: Double = 0.0,
        /** Layers on the GPU; null lets Ollama decide. */
        val numGpu: Int? = null,
    ) {
        init {
            require(model.isNotBlank()) { "rulefinder.ai.chat.model must not be blank" }
            require(maxAnswerTokens in 1 until contextSize) { "rulefinder.ai.chat: need 0 < max-answer-tokens < context-size" }
        }
    }

    data class Embedding(
        /** Stored with every vector: changing the model makes the existing vectors unused, never wrong. */
        val model: String = "bge-m3",
        /** Must match the `rule_embedding.embedding` column and the model output; checked at startup. */
        val dimensions: Int = 1024,
        /** Layers on the GPU; 0 keeps the embedding model on the CPU so the GPU stays free for the chat model. */
        val numGpu: Int = 0,
        /** How long Ollama keeps the model loaded; a negative value keeps it loaded. */
        val keepAlive: String = "-1m",
        /** Texts sent to the model in one request. */
        val batchSize: Int = 16,
        /** Time budget for embedding a search query; slower means the search runs without vectors. */
        val queryTimeout: Duration = Duration.ofSeconds(10),
        /** Embeds texts that are still missing, for example after Ollama was down during a publication. */
        val backfillEnabled: Boolean = true,
        val backfillInterval: Duration = Duration.ofMinutes(5),
    ) {
        init {
            require(model.isNotBlank()) { "rulefinder.ai.embedding.model must not be blank" }
            require(dimensions > 0 && batchSize > 0) { "rulefinder.ai.embedding: dimensions and batch-size must be positive" }
        }
    }
}
