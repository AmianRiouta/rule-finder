package io.github.amianriouta.rulefinder.ask.model

data class AskResponse(
    val status: AskStatus,
    /** Written by the model; null when not found. */
    val answer: String?,
    val citations: List<Citation>,
    val metadata: AskMetadata,
)
