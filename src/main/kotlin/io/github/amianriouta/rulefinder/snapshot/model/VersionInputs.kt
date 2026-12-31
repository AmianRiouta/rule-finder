package io.github.amianriouta.rulefinder.snapshot.model

import java.time.OffsetDateTime

/** What the content of a snapshot depends on: the published import of each scope and the overrides. */
data class VersionInputs(
    val publishedBatches: List<Pair<String, Long>>,
    val overrides: List<OverrideStamp>,
) {
    data class OverrideStamp(
        val key: String,
        val updatedAt: OffsetDateTime,
        val body: String,
    )
}
