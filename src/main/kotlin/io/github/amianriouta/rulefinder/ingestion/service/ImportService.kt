package io.github.amianriouta.rulefinder.ingestion.service

import io.github.amianriouta.rulefinder.config.api.ConflictException
import io.github.amianriouta.rulefinder.config.api.InputPatterns
import io.github.amianriouta.rulefinder.config.api.InvalidRequestException
import io.github.amianriouta.rulefinder.config.api.NotFoundException
import io.github.amianriouta.rulefinder.config.api.Page
import io.github.amianriouta.rulefinder.config.api.Paging
import io.github.amianriouta.rulefinder.config.api.ServiceUnavailableException
import io.github.amianriouta.rulefinder.ingestion.model.DocumentInfo
import io.github.amianriouta.rulefinder.ingestion.model.FailureCode
import io.github.amianriouta.rulefinder.ingestion.model.ImportDetails
import io.github.amianriouta.rulefinder.ingestion.model.ImportFailure
import io.github.amianriouta.rulefinder.ingestion.model.ImportRequest
import io.github.amianriouta.rulefinder.ingestion.model.ImportSummary
import io.github.amianriouta.rulefinder.ingestion.model.NewImport
import io.github.amianriouta.rulefinder.ingestion.model.UploadedFile
import io.github.amianriouta.rulefinder.ingestion.repository.ImportRepository
import io.github.amianriouta.rulefinder.ingestion.repository.PreviousImport
import io.github.amianriouta.rulefinder.ingestion.util.UploadValidator
import io.github.amianriouta.rulefinder.ruleset.service.RulesetService
import org.slf4j.LoggerFactory
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Service
import java.util.concurrent.RejectedExecutionException

/**
 * Upload → PARSING → DRAFT or FAILED. The request is checked at once (fields, profile, files, duplicates),
 * then the files are parsed in the background by [ImportWorker]: the caller gets the PARSING import and
 * follows its status. The rules are saved in a single transaction, so a failed or bad import never touches
 * published data.
 */
@Service
class ImportService(
    private val rulesets: RulesetService,
    private val profiles: ImportProfiles,
    private val repository: ImportRepository,
    private val worker: ImportWorker,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun import(
        rulesetSlug: String,
        request: ImportRequest,
        files: List<UploadedFile>,
    ): ImportDetails {
        if (files.isEmpty()) throw InvalidRequestException("No file uploaded")
        if (request.title.isBlank() || request.title.length > 200) throw InvalidRequestException("Title must have 1 to 200 characters")
        if ((request.version?.length ?: 0) > 50) throw InvalidRequestException("Version must have at most 50 characters")
        if ((request.scope?.length ?: 0) > 64) throw InvalidRequestException("Scope must have at most 64 characters")
        if (!InputPatterns.isSingleLine(request.title) || !InputPatterns.isSingleLine(request.version.orEmpty())) {
            throw InvalidRequestException("Title and version must be a single line without control characters")
        }
        val ruleset = rulesets.get(rulesetSlug)
        val profile = profiles.get(request.profile)
        val scope = request.scope ?: profile.scope ?: DEFAULT_SCOPE
        if (!scope.matches(SCOPE)) throw InvalidRequestException("Scope must match ${SCOPE.pattern}")
        val lang = profile.lang ?: ruleset.defaultLang
        if (!repository.isTextSearchConfig(lang)) throw InvalidRequestException("Unknown text search language '$lang'")

        UploadValidator.validate(profile, files)
        val sha256 = UploadValidator.sha256(files)
        when (repository.previousImport(ruleset.id, sha256)) {
            PreviousImport.EXISTS -> throw duplicate(rulesetSlug)

            // Failed attempts hold no rules: they make way for the new one.
            PreviousImport.FAILED -> repository.deleteFailed(ruleset.id, sha256)

            PreviousImport.NONE -> Unit
        }

        val document = DocumentInfo(request.title.trim(), request.version?.trim()?.ifEmpty { null }, request.publishedOn)
        val id =
            try {
                repository.insertParsing(NewImport(ruleset.id, scope, profile.name, document, sha256))
            } catch (_: DuplicateKeyException) {
                throw duplicate(rulesetSlug)
            }
        try {
            worker.submit(ImportJob(id, ruleset.id, scope, profile, lang, files))
        } catch (_: RejectedExecutionException) {
            repository.fail(id, ImportFailure(FailureCode.SERVER_BUSY, "Too many imports were waiting to be parsed"))
            throw ServiceUnavailableException("Too many imports are being parsed; try again later", BUSY_RETRY_SECONDS)
        }
        log.info("Import {} accepted in ruleset {}", id, rulesetSlug)
        return get(id)
    }

    fun get(id: Long): ImportDetails = repository.find(id) ?: throw NotFoundException("Import $id not found")

    /** The imports of a ruleset, newest first, whatever their status. */
    fun list(
        rulesetSlug: String,
        paging: Paging,
    ): Page<ImportSummary> {
        val ruleset = rulesets.get(rulesetSlug)
        return Page.of(repository.list(ruleset.id, paging), paging, repository.count(ruleset.id))
    }

    private fun duplicate(rulesetSlug: String) = ConflictException("This file was already imported into '$rulesetSlug'")

    private companion object {
        const val DEFAULT_SCOPE = "core"
        const val BUSY_RETRY_SECONDS = 30L
        val SCOPE = Regex("^[a-z0-9]+([:_-][a-z0-9]+)*$")
    }
}
