package io.github.amianriouta.rulefinder.ask.model

enum class NotFoundReason {
    /** No published rule matched the question; the model was not called. */
    NO_RULES,

    /** The model found no answer in the supplied rules. */
    NO_EVIDENCE,

    /** The model's reply was not valid, even after one retry. */
    INVALID_OUTPUT,

    /** The model cited rules that were not supplied to it, even after one retry. */
    INVALID_CITATIONS,
}
