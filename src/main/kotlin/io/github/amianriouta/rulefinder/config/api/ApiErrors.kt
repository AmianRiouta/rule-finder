package io.github.amianriouta.rulefinder.config.api

import org.springframework.dao.DuplicateKeyException
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler

/** Domain errors mapped to RFC 9457 problem details. Messages must never contain rule text or keys. */
sealed class ApiException(
    val status: HttpStatus,
    message: String,
) : RuntimeException(message)

class NotFoundException(
    message: String,
) : ApiException(HttpStatus.NOT_FOUND, message)

class ConflictException(
    message: String,
) : ApiException(HttpStatus.CONFLICT, message)

class InvalidRequestException(
    message: String,
) : ApiException(HttpStatus.BAD_REQUEST, message)

class UnprocessableException(
    message: String,
) : ApiException(HttpStatus.UNPROCESSABLE_CONTENT, message)

class ServiceUnavailableException(
    message: String,
) : ApiException(HttpStatus.SERVICE_UNAVAILABLE, message)

class TooManyRequestsException(
    message: String,
) : ApiException(HttpStatus.TOO_MANY_REQUESTS, message)

@RestControllerAdvice
class ProblemHandler : ResponseEntityExceptionHandler() {
    @ExceptionHandler(ApiException::class)
    fun handleApiException(exception: ApiException): ProblemDetail =
        ProblemDetail.forStatusAndDetail(exception.status, exception.message ?: exception.status.reasonPhrase)

    /** A concurrent request created the same resource first. The database message is not exposed. */
    @ExceptionHandler(DuplicateKeyException::class)
    fun handleDuplicateKey(): ProblemDetail = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "The resource already exists")
}
