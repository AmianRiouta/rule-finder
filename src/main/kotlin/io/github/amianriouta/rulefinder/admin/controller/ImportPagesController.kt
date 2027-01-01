package io.github.amianriouta.rulefinder.admin.controller

import io.github.amianriouta.rulefinder.admin.util.Flash
import io.github.amianriouta.rulefinder.admin.util.ReviewEntry
import io.github.amianriouta.rulefinder.config.api.ApiException
import io.github.amianriouta.rulefinder.config.api.ConfirmationRequiredException
import io.github.amianriouta.rulefinder.config.api.OutdatedReviewException
import io.github.amianriouta.rulefinder.ingestion.model.ImportRequest
import io.github.amianriouta.rulefinder.ingestion.model.ImportStatus
import io.github.amianriouta.rulefinder.ingestion.model.UploadedFile
import io.github.amianriouta.rulefinder.ingestion.service.ImportProfiles
import io.github.amianriouta.rulefinder.ingestion.service.ImportService
import io.github.amianriouta.rulefinder.publication.model.ChangeType
import io.github.amianriouta.rulefinder.publication.service.PublicationService
import io.github.amianriouta.rulefinder.ruleset.service.RulesetService
import jakarta.servlet.http.HttpServletResponse
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.multipart.MultipartHttpServletRequest
import org.springframework.web.servlet.mvc.support.RedirectAttributes
import org.springframework.web.util.UriUtils
import java.time.LocalDate

/** Upload, parsing progress, review, publication and rejection of imports. */
@Controller
@RequestMapping("/admin")
class ImportPagesController(
    private val rulesets: RulesetService,
    private val profiles: ImportProfiles,
    private val imports: ImportService,
    private val publications: PublicationService,
) {
    @GetMapping("/rulesets/{slug}/imports/new")
    fun form(
        @PathVariable slug: String,
        @RequestParam(required = false) profile: String?,
        model: Model,
    ): String {
        val available = profiles.list()
        model.addAttribute("ruleset", rulesets.get(slug))
        model.addAttribute("profiles", available)
        model.addAttribute("profile", available.firstOrNull { it.name == profile } ?: available.firstOrNull())
        return "admin/import-new"
    }

    /** The file fields of a profile, when another one is chosen in the form. */
    @GetMapping("/rulesets/{slug}/imports/new/files")
    fun files(
        @PathVariable slug: String,
        @RequestParam profile: String,
        model: Model,
    ): String {
        rulesets.get(slug)
        model.addAttribute("profile", profiles.list().firstOrNull { it.name == profile })
        return "admin/import-new :: files"
    }

    @PostMapping("/rulesets/{slug}/imports")
    fun upload(
        @PathVariable slug: String,
        @RequestParam profile: String,
        @RequestParam title: String,
        @RequestParam(required = false) version: String?,
        @RequestParam(required = false) scope: String?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) publishedOn: LocalDate?,
        request: MultipartHttpServletRequest,
        redirect: RedirectAttributes,
    ): String {
        // A file field left empty is sent as an empty part without a name: it is simply missing.
        val files =
            request.multiFileMap.flatMap { (part, uploads) ->
                uploads.filterNot { it.isEmpty && it.originalFilename.isNullOrEmpty() }.map {
                    UploadedFile(
                        part,
                        it.originalFilename.orEmpty(),
                        it.bytes,
                    )
                }
            }
        return try {
            val details =
                imports.import(
                    slug,
                    ImportRequest(profile, title, version?.ifBlank { null }, publishedOn, scope?.trim()?.ifEmpty { null }),
                    files,
                )
            "redirect:/admin/imports/${details.id}"
        } catch (e: ApiException) {
            redirect.addFlashAttribute(Flash.ATTRIBUTE, Flash.error(e))
            redirect.addFlashAttribute(
                "form",
                mapOf("title" to title, "version" to version, "scope" to scope, "publishedOn" to publishedOn),
            )
            "redirect:/admin/rulesets/${path(slug)}/imports/new?profile=${UriUtils.encodeQueryParam(profile, Charsets.UTF_8)}"
        }
    }

    /** The import: progress while parsing, the failure, or the review of a draft (warnings first, then changes). */
    @GetMapping("/imports/{id}")
    fun import(
        @PathVariable id: Long,
        @RequestParam(required = false) change: ChangeType?,
        @RequestParam(required = false) q: String?,
        model: Model,
    ): String {
        val details = imports.get(id)
        model.addAttribute("details", details)
        model.addAttribute("ruleset", rulesets.get(details.ruleset))
        if (details.status == ImportStatus.DRAFT) {
            model.addAttribute("preview", publications.preview(id))
            model.addAttribute("entries", publications.diff(id, change, q).map(ReviewEntry::of))
            model.addAttribute("change", change)
            model.addAttribute("q", q.orEmpty())
        }
        return "admin/import"
    }

    /** Polled while parsing. Once parsing is over, htmx reloads the page to show the outcome. */
    @GetMapping("/imports/{id}/status")
    fun status(
        @PathVariable id: Long,
        response: HttpServletResponse,
        model: Model,
    ): String {
        val details = imports.get(id)
        if (details.status != ImportStatus.PARSING) response.setHeader("HX-Refresh", "true")
        model.addAttribute("details", details)
        return "admin/import :: status"
    }

    @GetMapping("/imports/{id}/publish")
    fun confirmPublish(
        @PathVariable id: Long,
        model: Model,
    ): String = confirm(id, "publish", model)

    @GetMapping("/imports/{id}/reject")
    fun confirmReject(
        @PathVariable id: Long,
        model: Model,
    ): String = confirm(id, "reject", model)

    @PostMapping("/imports/{id}/publish")
    fun publish(
        @PathVariable id: Long,
        @RequestParam reviewedRelease: Int,
        @RequestParam(required = false) confirmation: String?,
        redirect: RedirectAttributes,
    ): String =
        try {
            val published = publications.publishReviewed(id, reviewedRelease, confirmation)
            redirect.addFlashAttribute(Flash.ATTRIBUTE, Flash.success("publish.done", published.release))
            "redirect:/admin/imports/$id"
        } catch (e: OutdatedReviewException) {
            // The differences changed: back to the review, which shows them again.
            redirect.addFlashAttribute(Flash.ATTRIBUTE, Flash.error(e))
            "redirect:/admin/imports/$id"
        } catch (e: ConfirmationRequiredException) {
            redirect.addFlashAttribute(Flash.ATTRIBUTE, Flash.error(e))
            "redirect:/admin/imports/$id/publish"
        }

    @PostMapping("/imports/{id}/reject")
    fun reject(
        @PathVariable id: Long,
        redirect: RedirectAttributes,
    ): String {
        publications.reject(id)
        redirect.addFlashAttribute(Flash.ATTRIBUTE, Flash.success("reject.done"))
        return "redirect:/admin/imports/$id"
    }

    private fun confirm(
        id: Long,
        action: String,
        model: Model,
    ): String {
        val details = imports.get(id)
        model.addAttribute("details", details)
        model.addAttribute("preview", publications.preview(id))
        model.addAttribute("action", action)
        return "admin/confirm"
    }

    private fun path(slug: String) = UriUtils.encodePathSegment(slug, Charsets.UTF_8)
}
