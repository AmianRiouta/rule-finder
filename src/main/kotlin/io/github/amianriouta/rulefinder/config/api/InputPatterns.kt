package io.github.amianriouta.rulefinder.config.api

/**
 * Patterns for free text received by the API. PostgreSQL refuses NUL in text, and other control
 * characters have no place in rule data, so both are rejected at the boundary.
 */
object InputPatterns {
    /** A title, name or version: one line, no control characters. */
    const val SINGLE_LINE = "^[^\\p{Cntrl}]*$"

    /** A body or reason: line breaks and tabs are allowed, other control characters are not. */
    const val MULTI_LINE = "^[^\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\x7F]*$"

    private val singleLine = Regex(SINGLE_LINE)

    fun isSingleLine(value: String): Boolean = singleLine.matches(value)
}
