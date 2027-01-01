package io.github.amianriouta.rulefinder.config.api

import org.springframework.dao.DuplicateKeyException
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler

/** Domain errors mapped to RFC 9457 problem details. Messages must never contain rule text or keys. */
sealed class ApiException(
    val status: HttpStatus,
    message: String,
    /** Sent as `Retry-After` when set. */
    val retryAfterSeconds: Long? = null,
) : RuntimeException(message)

class NotFoundException(
    message: String,
) : ApiException(HttpStatus.NOT_FOUND, message)

class ConflictException(
    message: String,
) : ApiException(HttpStatus.CONFLICT, message)

/** A draft reviewed before the ruleset was published again: its differences changed and need a new review. */
class OutdatedReviewException(
    message: String,
) : ApiException(HttpStatus.CONFLICT, message)

/** A publication that removes many rules needs an explicit confirmation. */
class ConfirmationRequiredException(
    message: String,
) : ApiException(HttpStatus.BAD_REQUEST, message)

class InvalidRequestException(
    message: String,
) : ApiException(HttpStatus.BAD_REQUEST, message)

class UnprocessableException(
    message: String,
) : ApiException(HttpStatus.UNPROCESSABLE_CONTENT, message)

class ServiceUnavailableException(
    message: String,
    retryAfterSeconds: Long? = null,
) : ApiException(HttpStatus.SERVICE_UNAVAILABLE, message, retryAfterSeconds)

class TooManyRequestsException(
    message: String,
    retryAfterSeconds: Long,
) : ApiException(HttpStatus.TOO_MANY_REQUESTS, message, retryAfterSeconds)

@RestControllerAdvice
class ProblemHandler : ResponseEntityExceptionHandler() {
    @ExceptionHandler(ApiException::class)
    fun handleApiException(exception: ApiException): ResponseEntity<ProblemDetail> {
        val problem = ProblemDetail.forStatusAndDetail(exception.status, exception.message ?: exception.status.reasonPhrase)
        return ResponseEntity
            .status(exception.status)
            .apply { exception.retryAfterSeconds?.let { header(HttpHeaders.RETRY_AFTER, it.toString()) } }
            .body(problem)
    }

    /** A concurrent request created the same resource first. The database message is not exposed. */
    @ExceptionHandler(DuplicateKeyException::class)
    fun handleDuplicateKey(): ProblemDetail = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "The resource already exists")
}
