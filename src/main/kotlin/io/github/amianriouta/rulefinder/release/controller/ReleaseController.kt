package io.github.amianriouta.rulefinder.release.controller

import io.github.amianriouta.rulefinder.config.api.HttpCaching
import io.github.amianriouta.rulefinder.config.api.Page
import io.github.amianriouta.rulefinder.config.api.Paging
import io.github.amianriouta.rulefinder.release.model.Release
import io.github.amianriouta.rulefinder.release.model.RuleChange
import io.github.amianriouta.rulefinder.release.model.RuleVersion
import io.github.amianriouta.rulefinder.release.service.ReleaseService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.context.request.WebRequest

@RestController
@RequestMapping("/api/v1/rulesets/{slug}")
class ReleaseController(
    private val service: ReleaseService,
    private val caching: HttpCaching,
) {
    @Operation(
        summary = "List the releases of a ruleset, newest first",
        description = "Each publication and each override change creates a release. Revalidate with the ETag.",
    )
    @GetMapping("/releases")
    fun releases(
        @PathVariable slug: String,
        @Parameter(description = "Page number, from 0") @RequestParam(defaultValue = "0") page: Int,
        @Parameter(description = "Page size, at most ${Paging.MAX_SIZE}") @RequestParam(defaultValue = "${Paging.DEFAULT_SIZE}") size: Int,
        request: WebRequest,
    ): ResponseEntity<Page<Release>> = caching.revalidated(request, service.list(slug, Paging.of(page, size)))

    @Operation(
        summary = "List the rules a release added, changed or removed",
        description =
            "Compared with the previous release, with the old and new effective text. A release never changes: " +
                "the response is cached for a year.",
    )
    @GetMapping("/releases/{number}/changes")
    fun changes(
        @PathVariable slug: String,
        @PathVariable number: Int,
        @Parameter(description = "Page number, from 0") @RequestParam(defaultValue = "0") page: Int,
        @Parameter(description = "Page size, at most ${Paging.MAX_SIZE}") @RequestParam(defaultValue = "${Paging.DEFAULT_SIZE}") size: Int,
        request: WebRequest,
    ): ResponseEntity<Page<RuleChange>> = caching.immutable(request, service.changes(slug, number, Paging.of(page, size)))

    @Operation(
        summary = "List the versions of a rule, newest first",
        description =
            "Consecutive releases with the same effective content are merged. Works for removed rules; a rule " +
                "removed then restored has a version for each period. Revalidate with the ETag.",
    )
    @GetMapping("/rules/{key}/history")
    fun history(
        @PathVariable slug: String,
        @PathVariable key: String,
        @Parameter(description = "Page number, from 0") @RequestParam(defaultValue = "0") page: Int,
        @Parameter(description = "Page size, at most ${Paging.MAX_SIZE}") @RequestParam(defaultValue = "${Paging.DEFAULT_SIZE}") size: Int,
        request: WebRequest,
    ): ResponseEntity<Page<RuleVersion>> = caching.revalidated(request, service.history(slug, key, Paging.of(page, size)))
}
