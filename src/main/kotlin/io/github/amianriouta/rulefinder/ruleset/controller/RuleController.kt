package io.github.amianriouta.rulefinder.ruleset.controller

import io.github.amianriouta.rulefinder.ruleset.model.Rule
import io.github.amianriouta.rulefinder.ruleset.service.RuleService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

@RestController
class RuleController(
    private val service: RuleService,
) {
    @GetMapping("/api/v1/rulesets/{slug}/rules/{key}")
    fun get(
        @PathVariable slug: String,
        @PathVariable key: String,
    ): Rule = service.get(slug, key)
}
