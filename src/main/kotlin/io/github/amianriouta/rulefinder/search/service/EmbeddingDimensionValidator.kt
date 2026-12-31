package io.github.amianriouta.rulefinder.search.service

import io.github.amianriouta.rulefinder.config.ai.AiProperties
import io.github.amianriouta.rulefinder.search.repository.EmbeddingRepository
import io.github.amianriouta.rulefinder.search.util.DimensionCheck
import org.slf4j.LoggerFactory
import org.springframework.ai.embedding.EmbeddingModel
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.stereotype.Component

/** Fails the startup when the vector dimension does not match the configuration or the model. */
@Component
class EmbeddingDimensionValidator(
    private val model: EmbeddingModel,
    private val repository: EmbeddingRepository,
    private val properties: AiProperties,
) : ApplicationRunner {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun run(args: ApplicationArguments) {
        val settings = properties.embedding
        DimensionCheck
            .verify(settings.model, settings.dimensions, repository.columnDimensions()) { model.embed("dimension check").size }
            ?.let(log::warn)
    }
}
