package io.github.amianriouta.rulefinder.snapshot.controller

import io.github.amianriouta.rulefinder.config.api.HttpCaching
import io.github.amianriouta.rulefinder.snapshot.model.Snapshot
import io.github.amianriouta.rulefinder.snapshot.model.SnapshotVersion
import io.github.amianriouta.rulefinder.snapshot.service.GzippedSnapshot
import io.github.amianriouta.rulefinder.snapshot.service.SnapshotService
import io.swagger.v3.oas.annotations.Operation
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.context.request.WebRequest

@RestController
@RequestMapping("/api/v1/rulesets/{slug}")
class SnapshotController(
    private val service: SnapshotService,
) {
    @Operation(
        summary = "Get the snapshot version",
        description = "The latest release number: lets a client check cheaply whether its offline copy is current.",
    )
    @GetMapping("/snapshot/version")
    fun version(
        @PathVariable slug: String,
    ): ResponseEntity<SnapshotVersion> {
        val release = service.latestRelease(slug)
        return ResponseEntity
            .ok()
            .eTag(Snapshot.etag(release))
            .cacheControl(HttpCaching.REVALIDATE)
            .body(SnapshotVersion(release.toString()))
    }

    @Operation(
        summary = "Download the latest release for offline use",
        description =
            "The whole ruleset as gzipped JSON (`Content-Encoding: gzip`), without old texts. A client sending the " +
                "ETag back in `If-None-Match` gets 304 Not Modified while no new release exists.",
    )
    @GetMapping("/snapshot", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun snapshot(
        @PathVariable slug: String,
        request: WebRequest,
    ): ResponseEntity<ByteArray>? {
        if (request.checkNotModified(Snapshot.etag(service.latestRelease(slug)))) return null
        return gzipped(service.gzipped(slug), HttpCaching.REVALIDATE)
    }

    @Operation(
        summary = "Download a past release",
        description = "Same format as the snapshot. A release never changes: the response is cached for a year.",
    )
    @GetMapping("/releases/{number}/snapshot", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun release(
        @PathVariable slug: String,
        @PathVariable number: Int,
        request: WebRequest,
    ): ResponseEntity<ByteArray>? {
        if (request.checkNotModified(Snapshot.etag(service.release(slug, number)))) return null
        return gzipped(service.gzipped(slug, number), HttpCaching.IMMUTABLE)
    }

    private fun gzipped(
        snapshot: GzippedSnapshot,
        cacheControl: CacheControl,
    ): ResponseEntity<ByteArray> =
        ResponseEntity
            .ok()
            .eTag(Snapshot.etag(snapshot.release))
            .cacheControl(cacheControl)
            .header(HttpHeaders.CONTENT_ENCODING, "gzip")
            .contentType(MediaType.APPLICATION_JSON)
            .body(snapshot.bytes)
}
