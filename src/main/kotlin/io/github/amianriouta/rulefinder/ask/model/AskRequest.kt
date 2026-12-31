package io.github.amianriouta.rulefinder.ask.model

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

data class AskRequest(
    /** Length and characters are checked against `rulefinder.ask.*`. */
    @field:NotBlank
    @field:Size(max = 4000)
    val question: String,
    @field:Size(max = 64)
    val scope: String? = null,
)
