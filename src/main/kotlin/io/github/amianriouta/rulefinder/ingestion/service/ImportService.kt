package io.github.amianriouta.rulefinder.ingestion.service

import io.github.amianriouta.rulefinder.config.api.ConflictException
import io.github.amianriouta.rulefinder.config.api.InputPatterns
import io.github.amianriouta.rulefinder.config.api.InvalidRequestException
import io.github.amianriouta.rulefinder.config.api.NotFoundException
import io.github.amianriouta.rulefinder.config.api.UnprocessableException
import io.github.amianriouta.rulefinder.ingestion.model.DocumentInfo
import io.github.amianriouta.rulefinder.ingestion.model.ImportDetails
import io.github.amianriouta.rulefinder.ingestion.model.ImportRequest
import io.github.amianriouta.rulefinder.ingestion.model.NewDraft
import io.github.amianriouta.rulefinder.ingestion.model.UploadedFile
import io.github.amianriouta.rulefinder.ingestion.parser.ImportAnalyzer
import io.github.amianriouta.rulefinder.ingestion.parser.ParseResult
import io.github.amianriouta.rulefinder.ingestion.parser.csv.CsvParseException
import io.github.amianriouta.rulefinder.ingestion.parser.csv.CsvRuleParser
import io.github.amianriouta.rulefinder.ingestion.parser.pdf.PdfParseException
import io.github.amianriouta.rulefinder.ingestion.parser.pdf.PdfRuleParser
import io.github.amianriouta.rulefinder.ingestion.profile.ImportProfile
import io.github.amianriouta.rulefinder.ingestion.repository.ImportRepository
import io.github.amianriouta.rulefinder.ingestion.util.UploadValidator
import io.github.amianriouta.rulefinder.ruleset.service.RulesetService
import org.slf4j.LoggerFactory
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Service

/**
 * Upload → DRAFT. Parsing happens before any write, and the draft is written in a single transaction,
 * so a failed or bad import never touches published data.
 */
@Service
class ImportService(
    private val rulesets: RulesetService,
    private val profiles: ImportProfiles,
    private val repository: ImportRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun import(
        rulesetSlug: String,
        request: ImportRequest,
        files: List<UploadedFile>,
    ): ImportDetails {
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
        if (repository.documentExists(ruleset.id, sha256)) throw ConflictException("This file was already imported into '$rulesetSlug'")

        val analyzed =
            ImportAnalyzer(profile.key, profile.references, profile.checks)
                .analyze(parse(profile, files), repository.publishedKeysOutside(ruleset.id, scope))
        if (analyzed.rules.isEmpty()) throw UnprocessableException("No rule found: check the profile headings or columns")

        val document = DocumentInfo(request.title.trim(), request.version?.trim()?.ifEmpty { null }, request.publishedOn)
        val id =
            try {
                repository.insertDraft(
                    NewDraft(ruleset.id, scope, profile.name, document, sha256, lang, analyzed.rules, analyzed.warnings),
                )
            } catch (_: DuplicateKeyException) {
                throw ConflictException("This file was already imported into '$rulesetSlug'")
            }
        log.info("Import {} created in ruleset {}: {} rules, {} warnings", id, rulesetSlug, analyzed.rules.size, analyzed.warnings.size)
        return get(id)
    }

    fun get(id: Long): ImportDetails = repository.find(id) ?: throw NotFoundException("Import $id not found")

    private fun parse(
        profile: ImportProfile,
        files: List<UploadedFile>,
    ): ParseResult =
        try {
            when (profile.format) {
                ImportProfile.Format.PDF -> PdfRuleParser(profile.pdf!!).parse(files.single().bytes)
                ImportProfile.Format.CSV -> CsvRuleParser(profile.csv!!, profile.references).parse(files.associate { it.part to it.bytes })
            }
        } catch (e: PdfParseException) {
            throw UnprocessableException(e.message!!)
        } catch (e: CsvParseException) {
            throw UnprocessableException(e.message!!)
        }

    private companion object {
        const val DEFAULT_SCOPE = "core"
        val SCOPE = Regex("^[a-z0-9]+([:_-][a-z0-9]+)*$")
    }
}
