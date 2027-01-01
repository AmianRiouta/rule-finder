package io.github.amianriouta.rulefinder.ingestion.service

import io.github.amianriouta.rulefinder.ingestion.model.FailureCode
import io.github.amianriouta.rulefinder.ingestion.model.ImportFailure
import io.github.amianriouta.rulefinder.ingestion.model.IngestionProperties
import io.github.amianriouta.rulefinder.ingestion.model.NewDraft
import io.github.amianriouta.rulefinder.ingestion.model.UploadedFile
import io.github.amianriouta.rulefinder.ingestion.parser.ImportAnalyzer
import io.github.amianriouta.rulefinder.ingestion.parser.ImportWarning
import io.github.amianriouta.rulefinder.ingestion.parser.ParseResult
import io.github.amianriouta.rulefinder.ingestion.parser.ParsedRule
import io.github.amianriouta.rulefinder.ingestion.parser.WarningCode
import io.github.amianriouta.rulefinder.ingestion.parser.csv.CsvParseException
import io.github.amianriouta.rulefinder.ingestion.parser.csv.CsvRuleParser
import io.github.amianriouta.rulefinder.ingestion.parser.pdf.PdfParseException
import io.github.amianriouta.rulefinder.ingestion.parser.pdf.PdfRuleParser
import io.github.amianriouta.rulefinder.ingestion.profile.ImportProfile
import io.github.amianriouta.rulefinder.ingestion.repository.ImportRepository
import io.github.amianriouta.rulefinder.ingestion.util.LanguageGuess
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.DisposableBean
import org.springframework.stereotype.Component
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** An accepted upload waiting to be parsed. The files stay in memory only until then. */
class ImportJob(
    val batchId: Long,
    val rulesetId: Long,
    val scope: String,
    val profile: ImportProfile,
    val lang: String,
    val files: List<UploadedFile>,
)

/**
 * Parses imports in the background, a few at a time, and records the outcome on the import: DRAFT with its
 * rules and warnings, or FAILED with a reason. Progress is saved as it goes, so clients can poll it. If the
 * server stops meanwhile, the import is marked FAILED at the next start (see [InterruptedImports]).
 */
@Component
class ImportWorker(
    properties: IngestionProperties,
    private val repository: ImportRepository,
) : DisposableBean {
    private val log = LoggerFactory.getLogger(javaClass)
    private val executor =
        ThreadPoolExecutor(
            properties.parallelImports,
            properties.parallelImports,
            0,
            TimeUnit.MILLISECONDS,
            ArrayBlockingQueue(properties.queueCapacity),
            Thread.ofVirtual().name("import-", 0).factory(),
        )

    /** Throws [java.util.concurrent.RejectedExecutionException] when the queue is full. */
    fun submit(job: ImportJob) = executor.execute { run(job) }

    override fun destroy() {
        executor.shutdownNow()
    }

    private fun run(job: ImportJob) {
        val id = job.batchId
        try {
            val tracker = ProgressTracker(id)
            val parsed = parse(job.profile, job.files) { pages -> tracker.report(PARSED * pages / 100) }
            tracker.report(PARSED)
            val analyzed =
                ImportAnalyzer(job.profile.key, job.profile.references, job.profile.checks)
                    .analyze(parsed, repository.publishedKeysOutside(job.rulesetId, job.scope))
            if (analyzed.rules.isEmpty()) {
                fail(id, ImportFailure(FailureCode.NO_RULES, "No rule found: check the profile headings or columns"))
                return
            }
            tracker.report(ANALYZED)
            val warnings = analyzed.warnings + listOfNotNull(languageWarning(id, analyzed.rules, job.lang))
            if (repository.completeDraft(id, NewDraft(job.lang, analyzed.rules, warnings))) {
                log.info("Import {} parsed: {} rules, {} warnings", id, analyzed.rules.size, warnings.size)
            } else {
                log.warn("Import {} was no longer being parsed; its rules were not saved", id)
            }
        } catch (e: PdfParseException) {
            fail(id, ImportFailure(FailureCode.UNREADABLE_FILE, e.message!!))
        } catch (e: CsvParseException) {
            fail(id, ImportFailure(FailureCode.UNREADABLE_FILE, e.message!!))
        } catch (e: Exception) {
            // The message of an unexpected error may quote imported text: only its type and origin are logged.
            log.error("Import {} failed with {} at {}", id, e.javaClass.name, e.stackTrace.firstOrNull())
            fail(id, ImportFailure(FailureCode.UNEXPECTED, "An unexpected error stopped the parsing; the server log has the details"))
        }
    }

    private fun parse(
        profile: ImportProfile,
        files: List<UploadedFile>,
        progress: (Int) -> Unit,
    ): ParseResult =
        when (profile.format) {
            ImportProfile.Format.PDF -> PdfRuleParser(profile.pdf!!).parse(files.single().bytes, progress)
            ImportProfile.Format.CSV -> CsvRuleParser(profile.csv!!, profile.references).parse(files.associate { it.part to it.bytes })
        }

    /** Only a warning: a failed check never fails the import. */
    private fun languageWarning(
        id: Long,
        rules: List<ParsedRule>,
        lang: String,
    ): ImportWarning? {
        val sample = LanguageGuess.sample(rules)
        if (!LanguageGuess.hasEnoughWords(sample)) return null
        return try {
            LanguageGuess.mismatch(repository.stopWordShares(sample), lang)?.let {
                ImportWarning(WarningCode.LANGUAGE_MISMATCH, null, "The text looks like $it, but it will be searched as $lang")
            }
        } catch (e: RuntimeException) {
            log.warn("Language check of import {} skipped: {}", id, e.javaClass.name)
            null
        }
    }

    private fun fail(
        id: Long,
        failure: ImportFailure,
    ) {
        if (repository.fail(id, failure)) log.info("Import {} failed: {}", id, failure.code)
    }

    /** Saves progress in steps, not on every page. */
    private inner class ProgressTracker(
        private val id: Long,
    ) {
        private var saved = 0

        fun report(percent: Int) {
            if (percent >= saved + STEP) {
                repository.progress(id, percent)
                saved = percent
            }
        }
    }

    private companion object {
        /** Reading the files takes most of the time; the rest is analysis and saving. */
        const val PARSED = 80
        const val ANALYZED = 90
        const val STEP = 5
    }
}
