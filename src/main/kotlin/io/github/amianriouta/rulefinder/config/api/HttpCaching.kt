package io.github.amianriouta.rulefinder.config.api

import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component
import org.springframework.web.context.request.WebRequest
import tools.jackson.databind.json.JsonMapper
import java.security.MessageDigest
import java.time.Duration

/**
 * Conditional JSON responses: the ETag is a hash of the serialized body, and a client sending it back in
 * `If-None-Match` gets 304 Not Modified. Caches are private: every response needs a key.
 */
@Component
class HttpCaching(
    private val jsonMapper: JsonMapper,
) {
    /** For content that never changes, such as a past release: cached for a year without revalidation. */
    fun <T : Any> immutable(
        request: WebRequest,
        body: T,
    ): ResponseEntity<T> = respond(request, body, IMMUTABLE)

    /** For content that may change: cached, but revalidated on each use. */
    fun <T : Any> revalidated(
        request: WebRequest,
        body: T,
    ): ResponseEntity<T> = respond(request, body, REVALIDATE)

    private fun <T : Any> respond(
        request: WebRequest,
        body: T,
        cacheControl: CacheControl,
    ): ResponseEntity<T> {
        val etag = etag(jsonMapper.writeValueAsBytes(body))
        if (request.checkNotModified(etag)) {
            return ResponseEntity
                .status(HttpStatus.NOT_MODIFIED)
                .eTag(etag)
                .cacheControl(cacheControl)
                .build()
        }
        return ResponseEntity
            .ok()
            .eTag(etag)
            .cacheControl(cacheControl)
            .body(body)
    }

    companion object {
        val IMMUTABLE: CacheControl = CacheControl.maxAge(Duration.ofDays(365)).cachePrivate().immutable()
        val REVALIDATE: CacheControl = CacheControl.noCache().cachePrivate()

        fun etag(bytes: ByteArray): String =
            MessageDigest
                .getInstance("SHA-256")
                .digest(bytes)
                .take(16)
                .joinToString("") { "%02x".format(it) }
    }
}
