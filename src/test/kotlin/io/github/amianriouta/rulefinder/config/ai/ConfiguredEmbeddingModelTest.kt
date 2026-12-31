package io.github.amianriouta.rulefinder.config.ai

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.ai.document.Document
import org.springframework.ai.embedding.Embedding
import org.springframework.ai.embedding.EmbeddingModel
import org.springframework.ai.embedding.EmbeddingOptions
import org.springframework.ai.embedding.EmbeddingRequest
import org.springframework.ai.embedding.EmbeddingResponse

class ConfiguredEmbeddingModelTest {
    private val requests = mutableListOf<EmbeddingRequest>()

    private val delegate =
        object : EmbeddingModel {
            override fun call(request: EmbeddingRequest): EmbeddingResponse {
                requests += request
                return EmbeddingResponse(request.instructions.mapIndexed { i, _ -> Embedding(floatArrayOf(1f, 0f, 0f), i) })
            }

            override fun embed(document: Document): FloatArray = throw UnsupportedOperationException()
        }

    private val options = EmbeddingOptions.builder().model("configured-model").build()
    private val model = ConfiguredEmbeddingModel(delegate, options, dimensions = 3)

    @Test
    fun `sends the configured options with every kind of call`() {
        model.embed("one")
        model.embed(listOf("two", "three"))
        model.embed(Document("four"))
        model.call(EmbeddingRequest(listOf("five"), EmbeddingOptions.builder().model("other").build()))

        assertThat(requests.map { it.instructions }).containsExactly(listOf("one"), listOf("two", "three"), listOf("four"), listOf("five"))
        assertThat(requests).allSatisfy { assertThat(it.options).isSameAs(options) }
    }

    @Test
    fun `reports the configured dimensions without calling the model`() {
        assertThat(model.dimensions()).isEqualTo(3)
        assertThat(requests).isEmpty()
    }
}
