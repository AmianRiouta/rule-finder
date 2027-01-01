package io.github.amianriouta.rulefinder.ingestion.model

import io.github.amianriouta.rulefinder.ingestion.profile.ImportProfile

/** What an upload form needs to know about a profile: its format and the file parts it expects. */
data class ProfileSummary(
    val name: String,
    val format: ImportProfile.Format,
    /** The scope used when the upload gives none. */
    val scope: String?,
    /** Overrides the ruleset language for the imported rules. */
    val lang: String?,
    /** The main part (`file`) first, then the parts joined by a CSV profile. */
    val parts: List<String>,
)
