package io.github.amianriouta.rulefinder.publication.model

import io.github.amianriouta.rulefinder.config.api.InputPatterns
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

data class OverrideRequest(
    @field:NotBlank
    @field:Size(max = 20_000)
    @field:Pattern(regexp = InputPatterns.MULTI_LINE)
    val body: String,
    @field:NotBlank
    @field:Size(max = 500)
    @field:Pattern(regexp = InputPatterns.MULTI_LINE)
    val reason: String,
)
