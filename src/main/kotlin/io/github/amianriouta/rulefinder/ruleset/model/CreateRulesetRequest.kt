package io.github.amianriouta.rulefinder.ruleset.model

import io.github.amianriouta.rulefinder.config.api.InputPatterns
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

data class CreateRulesetRequest(
    @field:NotBlank
    @field:Size(max = 64)
    @field:Pattern(regexp = SLUG_PATTERN)
    val slug: String,
    @field:NotBlank
    @field:Size(max = 200)
    @field:Pattern(regexp = InputPatterns.SINGLE_LINE)
    val name: String,
    @field:Size(max = 64)
    @field:Pattern(regexp = "^[a-z_]+$")
    val defaultLang: String = "english",
)

const val SLUG_PATTERN = "^[a-z0-9]+(-[a-z0-9]+)*$"
