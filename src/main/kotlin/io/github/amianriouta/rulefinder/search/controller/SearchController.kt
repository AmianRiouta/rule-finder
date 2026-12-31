package io.github.amianriouta.rulefinder.search.controller

import io.github.amianriouta.rulefinder.search.model.SearchResponse
import io.github.amianriouta.rulefinder.search.service.SearchService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
class SearchController(
    private val service: SearchService,
) {
    /** Searches the published rules of a ruleset, optionally within one scope. */
    @GetMapping("/api/v1/rulesets/{slug}/search")
    fun search(
        @PathVariable slug: String,
        @RequestParam q: String,
        @RequestParam(required = false) scope: String?,
    ): SearchResponse = service.search(slug, q, scope)
}
