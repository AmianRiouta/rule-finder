package io.github.amianriouta.rulefinder.publication.service

import io.github.amianriouta.rulefinder.config.api.ConflictException
import io.github.amianriouta.rulefinder.ingestion.model.ImportDetails
import io.github.amianriouta.rulefinder.ingestion.model.ImportStatus
import io.github.amianriouta.rulefinder.ingestion.service.ImportService
import io.github.amianriouta.rulefinder.publication.model.DiffEntry
import io.github.amianriouta.rulefinder.publication.repository.PublicationRepository
import io.github.amianriouta.rulefinder.search.service.EmbeddingService
import org.slf4j.LoggerFactory
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Service
import java.sql.SQLException

@Service
class PublicationService(
    private val repository: PublicationRepository,
    private val imports: ImportService,
    private val embeddings: EmbeddingService,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** Compared with the current publication of the same scope, so it is always up to date. */
    fun diff(batchId: Long): List<DiffEntry> {
        val current = imports.get(batchId)
        if (current.status in UNPARSED) throw ConflictException("Import $batchId is ${current.status}: it has no rules to compare")
        return repository.diff(batchId)
    }

    /**
     * Only a parsed DRAFT can be published. Computes the missing vectors first, outside any transaction,
     * then switches versions in one short transaction. When the embedding model is down the import is still
     * published and backfilled later. With [reviewedRelease], the latest release when the diff was reviewed,
     * the publication is refused if the ruleset was published again since: the diff must be reviewed again.
     */
    fun publish(
        batchId: Long,
        reviewedRelease: Int? = null,
    ): ImportDetails {
        val current = imports.get(batchId)
        if (current.status != ImportStatus.DRAFT) throw ConflictException("Import $batchId is ${current.status}, not DRAFT")
        if (!embeddings.embedBatch(batchId)) log.warn("Import {} is published without all its vectors; they will be backfilled", batchId)
        try {
            if (!repository.publish(batchId, reviewedRelease)) {
                throw ConflictException("The ruleset was published again after release $reviewedRelease: review import $batchId again")
            }
        } catch (e: DataAccessException) {
            throw raisedByProcedure(e)?.let(::ConflictException) ?: e
        } catch (e: org.jooq.exception.DataAccessException) {
            // Procedure calls are not translated to Spring exceptions.
            throw raisedByProcedure(e)?.let(::ConflictException) ?: e
        }
        log.info("Import {} published", batchId)
        return imports.get(batchId)
    }

    fun reject(batchId: Long): ImportDetails {
        val current = imports.get(batchId)
        if (!repository.reject(batchId)) throw ConflictException("Import $batchId is ${current.status}, not DRAFT")
        log.info("Import {} rejected", batchId)
        return imports.get(batchId)
    }

    /** Messages raised by `publish_batch` name only import ids and rule keys, so they can be shown. */
    private fun raisedByProcedure(e: RuntimeException): String? {
        val sql = generateSequence<Throwable>(e) { it.cause }.filterIsInstance<SQLException>().firstOrNull() ?: return null
        if (sql.sqlState != RAISE_EXCEPTION) return null
        return sql.message
            ?.lineSequence()
            ?.first()
            ?.removePrefix("ERROR: ")
            ?.trim()
    }

    private companion object {
        const val RAISE_EXCEPTION = "P0001"
        val UNPARSED = setOf(ImportStatus.PARSING, ImportStatus.FAILED)
    }
}
