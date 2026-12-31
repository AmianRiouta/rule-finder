package io.github.amianriouta.rulefinder.ask.model

enum class AskStatus {
    /** Answered from the cited rules only. */
    ANSWERED,

    /** The rules do not support an answer; the model's general knowledge is never used instead. */
    NOT_FOUND,
}
