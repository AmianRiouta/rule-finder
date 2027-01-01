package io.github.amianriouta.rulefinder.admin.controller

import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.ControllerAdvice
import org.springframework.web.bind.annotation.ModelAttribute

/** What every admin page needs: the page to come back to after switching languages. */
@ControllerAdvice(basePackageClasses = [AdminModelAdvice::class])
class AdminModelAdvice {
    @ModelAttribute("currentPath")
    fun currentPath(request: HttpServletRequest): String = request.requestURI + (request.queryString?.let { "?$it" } ?: "")
}
