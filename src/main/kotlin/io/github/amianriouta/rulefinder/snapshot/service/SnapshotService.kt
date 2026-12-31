package io.github.amianriouta.rulefinder.snapshot.service

import io.github.amianriouta.rulefinder.ruleset.service.RulesetService
import io.github.amianriouta.rulefinder.snapshot.model.Snapshot
import io.github.amianriouta.rulefinder.snapshot.model.SnapshotRuleset
import io.github.amianriouta.rulefinder.snapshot.model.VersionInputs
import io.github.amianriouta.rulefinder.snapshot.repository.SnapshotRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

/** A gzipped snapshot and the version it was built from. */
class GzippedSnapshot(
    val version: String,
    val bytes: ByteArray,
)

@Service
class SnapshotService(
    private val rulesets: RulesetService,
    private val repository: SnapshotRepository,
    private val jsonMapper: JsonMapper,
) {
    @Transactional(readOnly = true)
    fun version(rulesetSlug: String): String = version(repository.versionInputs(rulesets.get(rulesetSlug).id))

    /** The version and the content are read in one snapshot of the database, so they always agree. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun gzipped(rulesetSlug: String): GzippedSnapshot {
        val ruleset = rulesets.get(rulesetSlug)
        val version = version(repository.versionInputs(ruleset.id))
        val snapshot =
            Snapshot(
                format = Snapshot.FORMAT,
                version = version,
                ruleset = SnapshotRuleset(ruleset.slug, ruleset.name, ruleset.defaultLang),
                documents = repository.documents(ruleset.id),
                rules = repository.rules(ruleset.id),
            )
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { jsonMapper.writeValue(it, snapshot) }
        return GzippedSnapshot(version, out.toByteArray())
    }

    /**
     * Changes whenever a publication or an override changes the content: it hashes the published import of each
     * scope and every override with its update time and text. The snapshot format is included, so a new
     * structure is downloaded again.
     */
    private fun version(inputs: VersionInputs): String {
        val digest = MessageDigest.getInstance("SHA-256")

        fun add(line: String) = digest.update((line + "\n").toByteArray())
        add("format:${Snapshot.FORMAT}")
        inputs.publishedBatches.forEach { (scope, id) -> add("batch:$scope:$id") }
        inputs.overrides.forEach { add("override:${it.key}:${it.updatedAt.toInstant()}:${sha256(it.body)}") }
        return digest.digest().take(16).joinToString("") { "%02x".format(it) }
    }

    private fun sha256(text: String) =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}
