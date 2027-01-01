package io.github.amianriouta.rulefinder.release.model

import io.github.amianriouta.rulefinder.ruleset.model.RuleSource
import io.swagger.v3.oas.annotations.media.Schema
import java.time.OffsetDateTime

@Schema(
    description =
        "A distinct version of a rule: the releases in which its effective content (title, text and attributes) " +
            "stayed the same.",
)
data class RuleVersion(
    val title: String,
    @field:Schema(description = "Effective text: the override when there was one.")
    val body: String,
    val scope: String,
    val section: String,
    val page: Int?,
    val attributes: Map<String, Any?>,
    @field:Schema(description = "The source document of the rule when this version began.")
    val source: RuleSource,
    @field:Schema(description = "The text came from an override, not from the source document.")
    val overridden: Boolean,
    val firstRelease: Int,
    @field:Schema(description = "When the first release of this version was created on this server.")
    val firstReleasedAt: OffsetDateTime,
    @field:Schema(description = "The last release containing this version; the latest release while it is current.")
    val lastRelease: Int,
    @field:Schema(description = "This version is in the latest release.")
    val current: Boolean,
    @field:Schema(description = "The release that removed the rule, when this version ended that way.")
    val removedInRelease: Int?,
    val removedAt: OffsetDateTime?,
)
