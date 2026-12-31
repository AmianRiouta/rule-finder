package io.github.amianriouta.rulefinder.publication.controller

import io.github.amianriouta.rulefinder.publication.model.OverrideRequest
import io.github.amianriouta.rulefinder.publication.service.OverrideService
import io.github.amianriouta.rulefinder.ruleset.model.Rule
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/admin/rulesets/{slug}/overrides")
class OverrideController(
    private val service: OverrideService,
) {
    @PutMapping("/{key}")
    fun put(
        @PathVariable slug: String,
        @PathVariable key: String,
        @Valid @RequestBody request: OverrideRequest,
    ): Rule = service.put(slug, key, request.body, request.reason)

    @DeleteMapping("/{key}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(
        @PathVariable slug: String,
        @PathVariable key: String,
    ) = service.delete(slug, key)
}
