package io.github.amianriouta.rulefinder.release.model

import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDate
import java.time.OffsetDateTime

@Schema(description = "An immutable state of the published content of a ruleset.")
data class Release(
    val number: Int,
    val cause: ReleaseCause,
    @field:Schema(description = "When the release was created on this server.")
    val releasedAt: OffsetDateTime,
    @field:Schema(description = "For a publication: the source document that was published.")
    val document: ReleaseDocument?,
    @field:Schema(description = "For an override change: the rule whose override changed.")
    val ruleKey: String?,
)

data class ReleaseDocument(
    val scope: String,
    val title: String,
    val version: String?,
    @field:Schema(description = "Official publication date of the source document, as given at import.")
    val publishedOn: LocalDate?,
)
