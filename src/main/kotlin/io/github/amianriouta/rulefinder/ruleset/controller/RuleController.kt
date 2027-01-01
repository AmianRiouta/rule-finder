package io.github.amianriouta.rulefinder.ruleset.controller

import io.github.amianriouta.rulefinder.config.api.HttpCaching
import io.github.amianriouta.rulefinder.ruleset.model.Rule
import io.github.amianriouta.rulefinder.ruleset.service.RuleService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.context.request.WebRequest

@RestController
class RuleController(
    private val service: RuleService,
    private val caching: HttpCaching,
) {
    @Operation(
        summary = "Get a published rule",
        description =
            "Without `release`, the rule in the latest release. With it, the rule as it was in that release; a " +
                "release never changes, so that response is cached for a year.",
    )
    @GetMapping("/api/v1/rulesets/{slug}/rules/{key}")
    fun get(
        @PathVariable slug: String,
        @PathVariable key: String,
        @Parameter(description = "A release number; the latest release when omitted") @RequestParam(required = false) release: Int?,
        request: WebRequest,
    ): ResponseEntity<Rule> =
        if (release == null) {
            ResponseEntity.ok(service.get(slug, key))
        } else {
            caching.immutable(request, service.get(slug, key, release))
        }
}
