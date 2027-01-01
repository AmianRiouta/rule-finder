package io.github.amianriouta.rulefinder.ingestion.model

/** Why an import failed. The code can be translated by an interface; the reason gives the details in English. */
enum class FailureCode {
    /** The file could not be read with the profile: not a readable PDF, invalid CSV, missing columns. */
    UNREADABLE_FILE,

    /** The file was read, but the profile found no rule in it. */
    NO_RULES,

    /** The server stopped while the import was being parsed. */
    INTERRUPTED,

    /** Too many imports were waiting to be parsed. */
    SERVER_BUSY,

    /** An unexpected error; the server log has the details. */
    UNEXPECTED,
}

data class ImportFailure(
    val code: FailureCode,
    /** Never quotes rule text: only file parts, columns, figures. */
    val reason: String,
)
