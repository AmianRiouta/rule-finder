package io.github.amianriouta.rulefinder.snapshot.controller

import io.github.amianriouta.rulefinder.snapshot.model.SnapshotVersion
import io.github.amianriouta.rulefinder.snapshot.service.SnapshotService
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
@RequestMapping("/api/v1/rulesets/{slug}/snapshot")
class SnapshotController(
    private val service: SnapshotService,
) {
    /** Lets a client check cheaply whether its offline copy is current. */
    @GetMapping("/version")
    fun version(
        @PathVariable slug: String,
    ): ResponseEntity<SnapshotVersion> {
        val version = service.version(slug)
        return ResponseEntity
            .ok()
            .eTag(version)
            .cacheControl(revalidate)
            .body(SnapshotVersion(version))
    }

    /**
     * The whole ruleset as gzipped JSON (`Content-Encoding: gzip`). The ETag is the snapshot version: a client sending
     * it back in `If-None-Match` gets 304 Not Modified while the content is unchanged.
     */
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun snapshot(
        @PathVariable slug: String,
        request: WebRequest,
    ): ResponseEntity<ByteArray>? {
        if (request.checkNotModified(service.version(slug))) return null
        val snapshot = service.gzipped(slug)
        return ResponseEntity
            .ok()
            .eTag(snapshot.version)
            .cacheControl(revalidate)
            .header(HttpHeaders.CONTENT_ENCODING, "gzip")
            .contentType(MediaType.APPLICATION_JSON)
            .body(snapshot.bytes)
    }

    private companion object {
        val revalidate: CacheControl = CacheControl.noCache().cachePrivate()
    }
}
