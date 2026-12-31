package io.github.amianriouta.rulefinder.ingestion.util

import io.github.amianriouta.rulefinder.config.api.InvalidRequestException
import io.github.amianriouta.rulefinder.ingestion.model.UploadedFile
import io.github.amianriouta.rulefinder.ingestion.profile.ImportProfile
import io.github.amianriouta.rulefinder.ingestion.profile.MAIN_PART
import java.security.MessageDigest

/** Checks the uploaded files against the profile: expected parts, extensions and content signatures. */
object UploadValidator {
    private val CSV_EXTENSIONS = setOf("csv", "tsv", "txt")
    private val PDF_SIGNATURE = "%PDF-".toByteArray()
    private val BINARY_SIGNATURES = listOf(PDF_SIGNATURE, byteArrayOf(0x50, 0x4B, 0x03, 0x04), byteArrayOf(0x1F, 0x8B.toByte()))

    fun validate(
        profile: ImportProfile,
        files: List<UploadedFile>,
    ) {
        val expected =
            setOf(MAIN_PART) +
                profile.csv
                    ?.joins
                    ?.map { it.part }
                    .orEmpty()
        val parts = files.map { it.part }
        if (parts.toSet().size != parts.size) throw InvalidRequestException("Each file part may appear only once")
        val unexpected = parts.filterNot { it in expected }
        if (unexpected.isNotEmpty()) throw InvalidRequestException("Unexpected file parts: ${unexpected.sorted().joinToString()}")
        val missing = expected.filterNot { it in parts }
        if (missing.isNotEmpty()) throw InvalidRequestException("Missing file parts: ${missing.sorted().joinToString()}")
        files.forEach { file ->
            if (file.bytes.isEmpty()) throw InvalidRequestException("File part '${file.part}' is empty")
            val extension = file.filename.substringAfterLast('.', "").lowercase()
            when (profile.format) {
                ImportProfile.Format.PDF -> {
                    if (extension != "pdf" || !file.bytes.startsWith(PDF_SIGNATURE)) {
                        throw InvalidRequestException("File part '${file.part}' must be a PDF file")
                    }
                }

                ImportProfile.Format.CSV -> {
                    if (extension !in CSV_EXTENSIONS || isBinary(file.bytes)) {
                        throw InvalidRequestException("File part '${file.part}' must be a CSV text file")
                    }
                }
            }
        }
    }

    /** Identifies the uploaded content: the hash of the file, or of the part names and hashes of all files. */
    fun sha256(files: List<UploadedFile>): String {
        if (files.size == 1) return hex(sha(files.single().bytes))
        val combined = files.sortedBy { it.part }.joinToString("\n") { "${it.part}:${hex(sha(it.bytes))}" }
        return hex(sha(combined.toByteArray()))
    }

    private fun isBinary(bytes: ByteArray): Boolean = BINARY_SIGNATURES.any { bytes.startsWith(it) } || bytes.any { it == 0.toByte() }

    private fun ByteArray.startsWith(prefix: ByteArray) = size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
}
