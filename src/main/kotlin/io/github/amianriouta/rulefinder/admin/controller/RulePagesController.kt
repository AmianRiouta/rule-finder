package io.github.amianriouta.rulefinder.admin.controller

import io.github.amianriouta.rulefinder.admin.util.Flash
import io.github.amianriouta.rulefinder.admin.util.VersionDiff
import io.github.amianriouta.rulefinder.config.api.ApiException
import io.github.amianriouta.rulefinder.config.api.Paging
import io.github.amianriouta.rulefinder.publication.service.OverrideService
import io.github.amianriouta.rulefinder.release.service.ReleaseService
import io.github.amianriouta.rulefinder.ruleset.service.RuleService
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

/**
 * A rule, its override and its history. Saving or deleting an override publishes at once: it creates a
 * release. Past versions are only shown, never edited.
 */
@Controller
@RequestMapping("/admin/rulesets/{slug}/rules")
class RulePagesController(
    private val rulesets: RulesetService,
    private val rules: RuleService,
    private val overrides: OverrideService,
    private val releases: ReleaseService,
) {
    /** The rule lookup form of the ruleset page. */
    @GetMapping
    fun find(
        @PathVariable slug: String,
        @RequestParam key: String,
    ): String = "redirect:${rulePath(slug, key.trim())}"

    /**
     * The rule: its current text and override when it is published, then its versions, newest first, and
     * the difference between any two of them ([from] and [to] are their first releases). A removed rule
     * keeps its page, with its history. History is read-only.
     */
    @GetMapping("/{key}")
    fun rule(
        @PathVariable slug: String,
        @PathVariable key: String,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(required = false) from: Int?,
        @RequestParam(required = false) to: Int?,
        model: Model,
    ): String {
        model.addAttribute("ruleset", rulesets.get(slug))
        val history = releases.history(slug, key, Paging.of(page, HISTORY_PAGE))
        // The versions offered for comparison: the most recent ones.
        val versions = releases.history(slug, key, Paging.of(0, Paging.MAX_SIZE)).items
        val current = versions.first().takeIf { it.current }?.let { rules.get(slug, key) }
        model.addAttribute("key", key)
        model.addAttribute("rule", current)
        model.addAttribute("override", current?.let { overrides.state(slug, key) })
        model.addAttribute("latest", versions.first())
        model.addAttribute("history", history)
        model.addAttribute("versions", versions)
        if (versions.size > 1) {
            val newer = versions.firstOrNull { it.firstRelease == to } ?: versions[0]
            val older = versions.firstOrNull { it.firstRelease == from } ?: versions[1]
            model.addAttribute("diff", VersionDiff.of(older, newer))
        }
        return "admin/rule"
    }

    @PostMapping("/{key}/override")
    fun saveOverride(
        @PathVariable slug: String,
        @PathVariable key: String,
        @RequestParam body: String,
        @RequestParam reason: String,
        redirect: RedirectAttributes,
    ): String {
        try {
            val rule = overrides.put(slug, key, body, reason)
            redirect.addFlashAttribute(Flash.ATTRIBUTE, Flash.success("override.saved", rule.release.number))
        } catch (e: ApiException) {
            redirect.addFlashAttribute(Flash.ATTRIBUTE, Flash.error(e))
        }
        return "redirect:${rulePath(slug, key)}"
    }

    @PostMapping("/{key}/override/delete")
    fun deleteOverride(
        @PathVariable slug: String,
        @PathVariable key: String,
        redirect: RedirectAttributes,
    ): String {
        try {
            overrides.delete(slug, key)
            redirect.addFlashAttribute(Flash.ATTRIBUTE, Flash.success("override.deleted"))
        } catch (e: ApiException) {
            redirect.addFlashAttribute(Flash.ATTRIBUTE, Flash.error(e))
        }
        return "redirect:${rulePath(slug, key)}"
    }

    private companion object {
        const val HISTORY_PAGE = 20
    }

    private fun rulePath(
        slug: String,
        key: String,
    ) = "/admin/rulesets/${UriUtils.encodePathSegment(slug, Charsets.UTF_8)}/rules/${UriUtils.encodePathSegment(key, Charsets.UTF_8)}"
}
