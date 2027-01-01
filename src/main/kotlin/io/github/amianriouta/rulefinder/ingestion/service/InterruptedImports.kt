package io.github.amianriouta.rulefinder.ingestion.service

import io.github.amianriouta.rulefinder.ingestion.model.FailureCode
import io.github.amianriouta.rulefinder.ingestion.model.ImportFailure
import io.github.amianriouta.rulefinder.ingestion.repository.ImportRepository
import org.slf4j.LoggerFactory
import org.springframework.boot.context.event.ApplicationStartedEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import java.lang.management.ManagementFactory
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * Imports are parsed in memory: those still PARSING when the server stopped can never finish. At start,
 * they are marked FAILED with a reason, instead of staying stuck. Only imports created before this process
 * started are concerned, so uploads accepted since are left alone. One server per database is assumed.
 */
@Component
class InterruptedImports(
    private val repository: ImportRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @EventListener(ApplicationStartedEvent::class)
    fun onStart() {
        recover(OffsetDateTime.ofInstant(Instant.ofEpochMilli(ManagementFactory.getRuntimeMXBean().startTime), ZoneOffset.UTC))
    }

    fun recover(startedAt: OffsetDateTime): List<Long> {
        val failed = repository.failInterrupted(startedAt, ImportFailure(FailureCode.INTERRUPTED, REASON))
        if (failed.isNotEmpty()) log.warn("Imports {} were interrupted by a restart and marked FAILED", failed)
        return failed
    }

    private companion object {
        const val REASON = "The server stopped while the import was being parsed; upload the file again"
    }
}
