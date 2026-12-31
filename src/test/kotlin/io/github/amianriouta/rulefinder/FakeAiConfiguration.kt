package io.github.amianriouta.rulefinder

import io.github.amianriouta.rulefinder.fixtures.FakeChatModel
import io.github.amianriouta.rulefinder.fixtures.FakeEmbeddingModel
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean

/** Deterministic models: the build never needs a running Ollama server. */
@TestConfiguration(proxyBeanMethods = false)
class FakeAiConfiguration {
    @Bean
    fun fakeEmbeddingModel() = FakeEmbeddingModel()

    @Bean
    fun fakeChatModel() = FakeChatModel()
}
