package io.github.amianriouta.rulefinder.release.model

import java.time.OffsetDateTime

/** The release some content is read from. */
data class ReleaseRef(
    val number: Int,
    /** When the release was created on this server, not the official date of the source document. */
    val releasedAt: OffsetDateTime,
)
