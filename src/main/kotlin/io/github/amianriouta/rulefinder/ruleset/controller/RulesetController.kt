package io.github.amianriouta.rulefinder.ruleset.controller

import io.github.amianriouta.rulefinder.ruleset.model.CreateRulesetRequest
import io.github.amianriouta.rulefinder.ruleset.model.Ruleset
import io.github.amianriouta.rulefinder.ruleset.model.RulesetResponse
import io.github.amianriouta.rulefinder.ruleset.service.RulesetService
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

private fun Ruleset.toResponse() = RulesetResponse(slug, name, defaultLang)

@RestController
@RequestMapping("/api/v1")
class RulesetController(
    private val service: RulesetService,
) {
    @GetMapping("/rulesets")
    fun list(): List<RulesetResponse> = service.list().map { it.toResponse() }

    @PostMapping("/admin/rulesets")
    @ResponseStatus(HttpStatus.CREATED)
    fun create(
        @Valid @RequestBody request: CreateRulesetRequest,
    ): RulesetResponse = service.create(request.slug, request.name, request.defaultLang).toResponse()
}
