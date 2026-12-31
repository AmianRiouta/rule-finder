package io.github.amianriouta.rulefinder.config.ai

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties("rulefinder.ai")
data class AiProperties(
    val embedding: Embedding = Embedding(),
) {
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
