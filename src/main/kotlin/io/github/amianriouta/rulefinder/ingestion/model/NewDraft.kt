package io.github.amianriouta.rulefinder.ingestion.model

import io.github.amianriouta.rulefinder.ingestion.parser.ImportWarning
import io.github.amianriouta.rulefinder.ingestion.parser.ParsedRule

data class NewDraft(
    val rulesetId: Long,
    val scope: String,
    val profile: String,
    val document: DocumentInfo,
    val sha256: String,
    val lang: String,
    val rules: List<ParsedRule>,
    val warnings: List<ImportWarning>,
)
