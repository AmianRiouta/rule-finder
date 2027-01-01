package io.github.amianriouta.rulefinder.admin.controller

import io.github.amianriouta.rulefinder.admin.util.ReleaseChangeView
import io.github.amianriouta.rulefinder.config.api.Paging
import io.github.amianriouta.rulefinder.release.service.ReleaseService
import io.github.amianriouta.rulefinder.ruleset.service.RulesetService
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam

/** The releases of a ruleset and what each one changed. Read-only: a release never changes. */
@Controller
@RequestMapping("/admin/rulesets/{slug}/releases")
class ReleasePagesController(
    private val rulesets: RulesetService,
    private val releases: ReleaseService,
) {
    @GetMapping
    fun list(
        @PathVariable slug: String,
        @RequestParam(defaultValue = "0") page: Int,
        model: Model,
    ): String {
        model.addAttribute("overview", rulesets.overview(slug))
        model.addAttribute("ruleset", rulesets.get(slug))
        model.addAttribute("releases", releases.list(slug, Paging.of(page, PAGE_SIZE)))
        return "admin/releases"
    }

    @GetMapping("/{number}")
    fun release(
        @PathVariable slug: String,
        @PathVariable number: Int,
        @RequestParam(defaultValue = "0") page: Int,
        model: Model,
    ): String {
        val overview = rulesets.overview(slug)
        val release = releases.describe(slug, number)
        val changes = releases.changes(slug, number, Paging.of(page, PAGE_SIZE))
        model.addAttribute("overview", overview)
        model.addAttribute("ruleset", overview.ruleset)
        model.addAttribute("release", release)
        model.addAttribute("changes", changes)
        model.addAttribute("entries", changes.items.map(ReleaseChangeView::of))
        return "admin/release"
    }

    private companion object {
        const val PAGE_SIZE = 25
    }
}
