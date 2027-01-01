package io.github.amianriouta.rulefinder.admin.controller

import io.github.amianriouta.rulefinder.admin.util.Flash
import io.github.amianriouta.rulefinder.config.api.ApiException
import io.github.amianriouta.rulefinder.config.api.Paging
import io.github.amianriouta.rulefinder.ingestion.service.ImportService
import io.github.amianriouta.rulefinder.ruleset.service.RulesetService
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.servlet.mvc.support.RedirectAttributes
import org.springframework.web.util.UriUtils

@Controller
@RequestMapping("/admin/rulesets")
class RulesetPagesController(
    private val rulesets: RulesetService,
    private val imports: ImportService,
) {
    @GetMapping
    fun list(model: Model): String {
        model.addAttribute("rulesets", rulesets.overview())
        model.addAttribute("languages", rulesets.languages())
        return "admin/rulesets"
    }

    @PostMapping
    fun create(
        @RequestParam slug: String,
        @RequestParam name: String,
        @RequestParam defaultLang: String,
        redirect: RedirectAttributes,
    ): String =
        try {
            val ruleset = rulesets.create(slug.trim(), name, defaultLang)
            redirect.addFlashAttribute(Flash.ATTRIBUTE, Flash.success("ruleset.created", ruleset.slug))
            "redirect:/admin/rulesets/${path(ruleset.slug)}"
        } catch (e: ApiException) {
            redirect.addFlashAttribute(Flash.ATTRIBUTE, Flash.error(e))
            redirect.addFlashAttribute("form", mapOf("slug" to slug, "name" to name, "defaultLang" to defaultLang))
            "redirect:/admin/rulesets"
        }

    @PostMapping("/{slug}/language")
    fun changeLanguage(
        @PathVariable slug: String,
        @RequestParam defaultLang: String,
        redirect: RedirectAttributes,
    ): String {
        try {
            rulesets.changeLanguage(slug, defaultLang)
            redirect.addFlashAttribute(Flash.ATTRIBUTE, Flash.success("ruleset.languageChanged", defaultLang))
        } catch (e: ApiException) {
            redirect.addFlashAttribute(Flash.ATTRIBUTE, Flash.error(e))
        }
        return "redirect:/admin/rulesets/${path(slug)}"
    }

    /** A ruleset and its imports, newest first. */
    @GetMapping("/{slug}")
    fun ruleset(
        @PathVariable slug: String,
        @RequestParam(defaultValue = "0") page: Int,
        model: Model,
    ): String {
        val overview = rulesets.overview(slug)
        model.addAttribute("overview", overview)
        model.addAttribute("ruleset", overview.ruleset)
        model.addAttribute("languages", rulesets.languages())
        model.addAttribute("imports", imports.list(slug, Paging.of(page, PAGE_SIZE)))
        return "admin/ruleset"
    }

    private fun path(slug: String) = UriUtils.encodePathSegment(slug, Charsets.UTF_8)

    private companion object {
        const val PAGE_SIZE = 25
    }
}
