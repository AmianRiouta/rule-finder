package io.github.amianriouta.rulefinder.ingestion.model

data class UploadedFile(
    val part: String,
    val filename: String,
    val bytes: ByteArray,
) {
    override fun equals(other: Any?) =
        other is UploadedFile && part == other.part && filename == other.filename && bytes.contentEquals(other.bytes)

    override fun hashCode() = 31 * part.hashCode() + bytes.contentHashCode()
}
