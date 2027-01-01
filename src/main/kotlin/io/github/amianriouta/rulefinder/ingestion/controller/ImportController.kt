package io.github.amianriouta.rulefinder.ingestion.controller

import io.github.amianriouta.rulefinder.ingestion.model.ImportDetails
import io.github.amianriouta.rulefinder.ingestion.model.ImportRequest
import io.github.amianriouta.rulefinder.ingestion.model.UploadedFile
import io.github.amianriouta.rulefinder.ingestion.service.ImportService
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartHttpServletRequest
import org.springframework.web.servlet.support.ServletUriComponentsBuilder
import java.time.LocalDate

@RestController
@RequestMapping("/api/v1/admin")
class ImportController(
    private val service: ImportService,
) {
    /**
     * Uploads a document: 202 Accepted with the import, PARSING. Follow its status at `Location` until it is
     * DRAFT, or FAILED with a reason. The main file goes in the part `file`; files joined by a CSV profile go
     * in the parts the profile names.
     */
    @PostMapping("/rulesets/{slug}/imports", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun upload(
        @PathVariable slug: String,
        @RequestParam profile: String,
        @RequestParam title: String,
        @RequestParam(required = false) version: String?,
        @RequestParam(required = false) scope: String?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) publishedOn: LocalDate?,
        request: MultipartHttpServletRequest,
    ): ResponseEntity<ImportDetails> {
        val files =
            request.multiFileMap.flatMap { (part, uploads) ->
                uploads.map { UploadedFile(part, it.originalFilename ?: "", it.bytes) }
            }
        val details = service.import(slug, ImportRequest(profile, title, version, publishedOn, scope), files)
        val location =
            ServletUriComponentsBuilder
                .fromCurrentContextPath()
                .path("/api/v1/admin/imports/{id}")
                .buildAndExpand(details.id)
                .toUri()
        return ResponseEntity.accepted().location(location).body(details)
    }

    @GetMapping("/imports/{id}")
    fun get(
        @PathVariable id: Long,
    ): ImportDetails = service.get(id)
}
