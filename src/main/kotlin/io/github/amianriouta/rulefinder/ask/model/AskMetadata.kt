package io.github.amianriouta.rulefinder.ask.model

data class AskMetadata(
    /** Null when the model was not called. */
    val model: String?,
    val latencyMs: Long,
    val promptTokens: Int?,
    val completionTokens: Int?,
    val totalTokens: Int?,
    /** Model calls made: 0, 1, or 2 after a retry. */
    val attempts: Int,
    /** Keys of the rules given to the model, best first. */
    val contextRules: List<String>,
    /** Keys of lower-ranked rules left out to fit the context window. */
    val droppedRules: List<String>,
    val reason: NotFoundReason?,
)
