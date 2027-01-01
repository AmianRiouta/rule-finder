package io.github.amianriouta.rulefinder.ingestion.model

import io.github.amianriouta.rulefinder.ingestion.parser.ImportWarning
import io.github.amianriouta.rulefinder.ingestion.parser.ParsedRule

/** An accepted upload, saved as PARSING before its files are parsed. */
data class NewImport(
    val rulesetId: Long,
    val scope: String,
    val profile: String,
    val document: DocumentInfo,
    val sha256: String,
)

/** The parsed content of an import, saved as its DRAFT. */
data class NewDraft(
    val lang: String,
    val rules: List<ParsedRule>,
    val warnings: List<ImportWarning>,
)
