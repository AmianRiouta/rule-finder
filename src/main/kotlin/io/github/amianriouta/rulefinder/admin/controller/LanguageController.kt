package io.github.amianriouta.rulefinder.admin.controller

import io.github.amianriouta.rulefinder.admin.config.AdminWebConfig
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.stereotype.Controller
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.servlet.LocaleResolver

@Controller
@RequestMapping("/admin")
class LanguageController(
    private val localeResolver: LocaleResolver,
) {
    /** Stores the interface language in a cookie, then goes back to the page, which must be an admin page. */
    @PostMapping("/language")
    fun switch(
        @RequestParam lang: String,
        @RequestParam(required = false) redirect: String?,
        request: HttpServletRequest,
        response: HttpServletResponse,
    ): String {
        AdminWebConfig.supported(lang)?.let { localeResolver.setLocale(request, response, it) }
        // Braces would be read as URI template variables by the redirect.
        val target =
            redirect?.takeIf { target ->
                target.startsWith("/admin") && target.none { it == '\\' || it == '{' || it == '}' || it.isISOControl() }
            } ?: "/admin"
        return "redirect:$target"
    }
}
