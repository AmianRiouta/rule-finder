package io.github.amianriouta.rulefinder.ask.controller

import io.github.amianriouta.rulefinder.ask.model.AskRequest
import io.github.amianriouta.rulefinder.ask.model.AskResponse
import io.github.amianriouta.rulefinder.ask.service.AskService
import jakarta.validation.Valid
import org.springframework.security.core.Authentication
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class AskController(
    private val service: AskService,
) {
    /** Answers a question in natural language from the published rules, with the exact text of the cited rules. */
    @PostMapping("/api/v1/rulesets/{slug}/ask")
    fun ask(
        @PathVariable slug: String,
        @Valid @RequestBody request: AskRequest,
        authentication: Authentication,
    ): AskResponse = service.ask(slug, request.question, request.scope, authentication.name)
}
