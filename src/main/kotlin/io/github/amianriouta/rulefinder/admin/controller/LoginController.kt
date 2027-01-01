package io.github.amianriouta.rulefinder.admin.controller

import org.springframework.security.authentication.AnonymousAuthenticationToken
import org.springframework.security.core.Authentication
import org.springframework.stereotype.Controller
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping

@Controller
@RequestMapping("/admin")
class LoginController {
    /** The sign-in form; the credentials are checked by Spring Security on POST. */
    @GetMapping("/login")
    fun login(authentication: Authentication?): String =
        if (authentication != null && authentication !is AnonymousAuthenticationToken) "redirect:/admin" else "admin/login"

    /** The rulesets are the starting point. */
    @GetMapping
    fun home(): String = "redirect:/admin/rulesets"
}
