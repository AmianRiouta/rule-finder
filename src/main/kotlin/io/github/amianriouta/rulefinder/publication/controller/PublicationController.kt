package io.github.amianriouta.rulefinder.publication.controller

import io.github.amianriouta.rulefinder.ingestion.model.ImportDetails
import io.github.amianriouta.rulefinder.publication.model.DiffEntry
import io.github.amianriouta.rulefinder.publication.service.PublicationService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/admin/imports")
class PublicationController(
    private val service: PublicationService,
) {
    @GetMapping("/{id}/diff")
    fun diff(
        @PathVariable id: Long,
    ): List<DiffEntry> = service.diff(id)

    @PostMapping("/{id}/publish")
    fun publish(
        @PathVariable id: Long,
    ): ImportDetails = service.publish(id)

    @PostMapping("/{id}/reject")
    fun reject(
        @PathVariable id: Long,
    ): ImportDetails = service.reject(id)
}
