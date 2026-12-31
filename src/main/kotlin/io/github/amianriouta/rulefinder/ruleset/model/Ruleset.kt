package io.github.amianriouta.rulefinder.ruleset.model

import java.time.OffsetDateTime

data class Ruleset(
    val id: Long,
    val slug: String,
    val name: String,
    val defaultLang: String,
    val createdAt: OffsetDateTime,
)
