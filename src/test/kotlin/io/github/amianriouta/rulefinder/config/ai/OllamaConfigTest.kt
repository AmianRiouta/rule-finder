package io.github.amianriouta.rulefinder.config.ai

import io.micrometer.observation.ObservationRegistry
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Test
import org.springframework.ai.chat.prompt.Prompt
import org.springframework.ai.ollama.api.OllamaApi
import org.springframework.beans.factory.support.StaticListableBeanFactory
import java.time.Duration

/** Needs no Ollama server: it checks how the models behave when none is reachable. */
class OllamaConfigTest {
    private val unreachable = OllamaApi.builder().baseUrl("http://localhost:1").build()
    private val observations = StaticListableBeanFactory().getBeanProvider(ObservationRegistry::class.java)

    @Test
    fun `an unreachable chat model fails at once instead of retrying`() {
        val model = OllamaConfig().chatModel(OllamaConfig().ollamaChatModel(unreachable, AiProperties(), observations), AiProperties())
        // Fails within the timeout instead of hanging the build if retries come back.
        assertTimeoutPreemptively(LIMIT) {
            assertThatThrownBy { model.call(Prompt("hello")) }.isInstanceOf(RuntimeException::class.java)
        }
    }

    @Test
    fun `an unreachable embedding model fails at once`() {
        val model =
            OllamaConfig().embeddingModel(
                OllamaConfig().ollamaEmbeddingModel(unreachable, AiProperties(), observations),
                AiProperties(),
            )
        assertTimeoutPreemptively(LIMIT) {
            assertThatThrownBy { model.embed("hello") }.isInstanceOf(RuntimeException::class.java)
        }
    }
}

private val LIMIT: Duration = Duration.ofSeconds(5)
