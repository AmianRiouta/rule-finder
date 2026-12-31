package io.github.amianriouta.rulefinder.search.service

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** Embeds what a failed or skipped embedding left out, for example while Ollama was down. */
@Component
@ConditionalOnProperty(name = ["rulefinder.ai.embedding.backfill-enabled"], havingValue = "true", matchIfMissing = true)
class EmbeddingBackfill(
    private val embeddings: EmbeddingService,
) {
    @Scheduled(
        initialDelayString = "\${rulefinder.ai.embedding.backfill-interval:PT5M}",
        fixedDelayString = "\${rulefinder.ai.embedding.backfill-interval:PT5M}",
    )
    fun run() {
        embeddings.backfill()
    }
}
