package io.github.amianriouta.rulefinder.ingestion.model

/** PARSING until the rules are saved as a DRAFT, or FAILED. Only a DRAFT can be published or rejected. */
enum class ImportStatus { PARSING, FAILED, DRAFT, PUBLISHED, SUPERSEDED, REJECTED }
