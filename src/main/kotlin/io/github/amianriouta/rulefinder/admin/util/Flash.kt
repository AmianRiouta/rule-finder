package io.github.amianriouta.rulefinder.admin.util

import io.github.amianriouta.rulefinder.config.api.ApiException
import io.github.amianriouta.rulefinder.config.api.ConfirmationRequiredException
import io.github.amianriouta.rulefinder.config.api.ConflictException
import io.github.amianriouta.rulefinder.config.api.InvalidRequestException
import io.github.amianriouta.rulefinder.config.api.NotFoundException
import io.github.amianriouta.rulefinder.config.api.OutdatedReviewException
import io.github.amianriouta.rulefinder.config.api.ServiceUnavailableException
import io.github.amianriouta.rulefinder.config.api.TooManyRequestsException
import io.github.amianriouta.rulefinder.config.api.UnprocessableException

/**
 * A message shown once on the next page. [key] is a message bundle key, translated by the page; [detail] is
 * the service's own explanation, in English, shown as such.
 */
data class Flash(
    val level: Level,
    val key: String,
    val args: List<Any?> = emptyList(),
    val detail: String? = null,
) {
    enum class Level { SUCCESS, ERROR, WARNING }

    companion object {
        const val ATTRIBUTE = "flash"

        fun success(
            key: String,
            vararg args: Any?,
        ) = Flash(Level.SUCCESS, key, args.toList())

        /** A refused request: a translated sentence for its kind, with the service's explanation. */
        fun error(e: ApiException) = Flash(Level.ERROR, errorKey(e), detail = e.message)

        fun errorKey(e: ApiException): String =
            when (e) {
                is NotFoundException -> "error.notFound"
                is ConflictException -> "error.conflict"
                is InvalidRequestException, is UnprocessableException -> "error.invalid"
                is OutdatedReviewException -> "error.outdated"
                is ConfirmationRequiredException -> "error.confirmation"
                is ServiceUnavailableException, is TooManyRequestsException -> "error.busy"
            }
    }
}
