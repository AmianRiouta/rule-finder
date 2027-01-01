package io.github.amianriouta.rulefinder.snapshot.service

import io.github.amianriouta.rulefinder.release.service.ReleaseService
import io.github.amianriouta.rulefinder.ruleset.model.Ruleset
import io.github.amianriouta.rulefinder.ruleset.service.RulesetService
import io.github.amianriouta.rulefinder.snapshot.model.Snapshot
import io.github.amianriouta.rulefinder.snapshot.model.SnapshotRuleset
import io.github.amianriouta.rulefinder.snapshot.repository.SnapshotRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

/** A gzipped snapshot and the release it was built from. */
class GzippedSnapshot(
    val release: Int,
    val bytes: ByteArray,
)

/**
 * The snapshot version is the release number: it changes with every publication and override change, and
 * only then. The content of a release never changes, so a release number always means the same snapshot.
 */
@Service
class SnapshotService(
    private val rulesets: RulesetService,
    private val releases: ReleaseService,
    private val repository: SnapshotRepository,
    private val jsonMapper: JsonMapper,
) {
    /** 0 before the first publication. */
    @Transactional(readOnly = true)
    fun latestRelease(rulesetSlug: String): Int = releases.latest(rulesets.get(rulesetSlug).id)?.number ?: 0

    /** Checks that a release exists; 404 otherwise. */
    @Transactional(readOnly = true)
    fun release(
        rulesetSlug: String,
        number: Int,
    ): Int = releases.get(rulesets.get(rulesetSlug), number).number

    /** The latest release, read in one snapshot of the database so the version and the content always agree. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun gzipped(rulesetSlug: String): GzippedSnapshot {
        val ruleset = rulesets.get(rulesetSlug)
        return gzipped(ruleset, releases.latest(ruleset.id)?.number ?: 0)
    }

    /** A past release; 404 when it does not exist. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun gzipped(
        rulesetSlug: String,
        release: Int,
    ): GzippedSnapshot {
        val ruleset = rulesets.get(rulesetSlug)
        return gzipped(ruleset, releases.get(ruleset, release).number)
    }

    private fun gzipped(
        ruleset: Ruleset,
        release: Int,
    ): GzippedSnapshot {
        val snapshot =
            Snapshot(
                format = Snapshot.FORMAT,
                version = release.toString(),
                ruleset = SnapshotRuleset(ruleset.slug, ruleset.name, ruleset.defaultLang),
                documents = repository.documents(ruleset.id, release),
                rules = repository.rules(ruleset.id, release),
            )
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { jsonMapper.writeValue(it, snapshot) }
        return GzippedSnapshot(release, out.toByteArray())
    }
}
