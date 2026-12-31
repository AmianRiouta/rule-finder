package io.github.amianriouta.rulefinder.ask.model

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties("rulefinder.ask")
data class AskProperties(
    /** Rules given to the model, references included. */
    val maxRules: Int = 5,
    val maxQuestionLength: Int = 500,
    /** Questions per API key and minute. */
    val requestsPerMinute: Int = 10,
    /** The model answers one question at a time; others wait this long before getting 503. */
    val queueTimeout: Duration = Duration.ofMinutes(2),
    /** Rough characters per token, used to fit the prompt into the context window; low means cautious. */
    val charsPerToken: Double = 3.0,
) {
    init {
        require(maxRules in 1..20) { "rulefinder.ask.max-rules must be between 1 and 20" }
        require(maxQuestionLength in 10..4000) { "rulefinder.ask.max-question-length must be between 10 and 4000" }
        require(requestsPerMinute > 0 && charsPerToken > 0) { "rulefinder.ask: requests-per-minute and chars-per-token must be positive" }
    }
}
