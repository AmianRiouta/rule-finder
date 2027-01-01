package io.github.amianriouta.rulefinder.admin.controller

import io.github.amianriouta.rulefinder.admin.util.Flash
import io.github.amianriouta.rulefinder.config.api.ApiException
import jakarta.servlet.http.HttpServletResponse
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.ui.Model
import org.springframework.web.bind.MissingServletRequestParameterException
import org.springframework.web.bind.annotation.ControllerAdvice
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException

/** Errors of the admin pages are shown as a page, not as the API's problem details. */
@ControllerAdvice(basePackageClasses = [AdminExceptionHandler::class])
@Order(Ordered.HIGHEST_PRECEDENCE)
class AdminExceptionHandler {
    @ExceptionHandler(ApiException::class)
    fun api(
        e: ApiException,
        response: HttpServletResponse,
        model: Model,
    ): String {
        response.status = e.status.value()
        model.addAttribute("error", Flash.error(e))
        return "admin/error"
    }

    @ExceptionHandler(MissingServletRequestParameterException::class, MethodArgumentTypeMismatchException::class)
    fun badRequest(
        response: HttpServletResponse,
        model: Model,
    ): String {
        response.status = HttpServletResponse.SC_BAD_REQUEST
        model.addAttribute("error", Flash(Flash.Level.ERROR, "error.invalid"))
        return "admin/error"
    }
}
