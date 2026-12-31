package io.github.amianriouta.rulefinder.ingestion.profile

import com.fasterxml.jackson.annotation.JsonProperty
import tools.jackson.databind.DeserializationFeature
import tools.jackson.dataformat.yaml.YAMLMapper
import tools.jackson.module.kotlin.KotlinModule
import tools.jackson.module.kotlin.readValue
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.Path
import java.util.regex.Pattern
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.io.path.nameWithoutExtension

/**
 * Describes how to turn one kind of document into rules. Everything specific to a game, sport or
 * regulation lives here, in user configuration, never in code.
 */
data class ImportProfile(
    val name: String = "",
    val format: Format,
    /** Default scope when the upload does not give one. */
    val scope: String? = null,
    /** Text search configuration; defaults to the ruleset language. */
    val lang: String? = null,
    val key: KeyConfig = KeyConfig(),
    val references: ReferenceConfig = ReferenceConfig(),
    val checks: CheckConfig = CheckConfig(),
    val pdf: PdfConfig? = null,
    val csv: CsvConfig? = null,
) {
    enum class Format {
        @JsonProperty("pdf")
        PDF,

        @JsonProperty("csv")
        CSV,
    }

    fun validate(): ImportProfile {
        when (format) {
            Format.PDF -> requireNotNull(pdf) { "Profile '$name': format pdf needs a 'pdf' section" }.validate(name)
            Format.CSV -> requireNotNull(csv) { "Profile '$name': format csv needs a 'csv' section" }.validate(name)
        }
        if (format == Format.PDF) {
            require(key.strategy != KeyStrategy.COLUMN) { "Profile '$name': key strategy 'column' needs format csv" }
        }
        if (format == Format.CSV) {
            require(key.strategy != KeyStrategy.NUMBER) { "Profile '$name': key strategy 'number' needs format pdf" }
        }
        references.patterns.forEach { requireKeyGroup(name, it) }
        require(checks.minLength in 0..checks.maxLength) { "Profile '$name': checks need 0 <= minLength <= maxLength" }
        return this
    }
}

enum class KeyStrategy {
    /** The `number` group of the rule heading, e.g. `4.2`. PDF only. */
    @JsonProperty("number")
    NUMBER,

    /** The value of the key column. CSV only. */
    @JsonProperty("column")
    COLUMN,

    /** A slug of the section and title. Stable as long as titles do not change. */
    @JsonProperty("title")
    TITLE,
}

data class KeyConfig(
    val strategy: KeyStrategy = KeyStrategy.TITLE,
    /** Prepended to every key and every reference target, e.g. `core.`. */
    val prefix: String = "",
)

data class ReferenceConfig(
    /** Regular expressions with a named group `key`, searched in rule bodies. */
    val patterns: List<String> = emptyList(),
    /** CSV only: a column listing referenced keys. */
    val column: String? = null,
    val separator: String = "|",
)

data class CheckConfig(
    val minLength: Int = 20,
    val maxLength: Int = 10_000,
)

data class PdfConfig(
    val headings: List<HeadingConfig>,
    /** `0` detects columns on each page; another value forces that many. */
    val columns: Int = 0,
    val headerFooter: HeaderFooterConfig = HeaderFooterConfig(),
    /** Lines matching one of these expressions are dropped wherever they appear. */
    val ignoreLines: List<String> = emptyList(),
) {
    fun validate(profile: String) {
        require(headings.any { it.role == HeadingRole.RULE }) { "Profile '$profile': at least one heading needs role 'rule'" }
        require(columns in 0..4) { "Profile '$profile': columns must be between 0 and 4" }
        headings.forEach { heading ->
            val groups = namedGroups(profile, heading.pattern)
            require("title" in groups) { "Profile '$profile': heading pattern '${heading.pattern}' needs a 'title' group" }
        }
        ignoreLines.forEach { compile(profile, it) }
    }
}

enum class HeadingRole {
    @JsonProperty("section")
    SECTION,

    @JsonProperty("rule")
    RULE,
}

data class HeadingConfig(
    /** Regular expression matched against a whole line, with a `title` group and optionally a `number` group. */
    val pattern: String,
    val role: HeadingRole,
)

data class HeaderFooterConfig(
    /** How many lines at the top and bottom of each page may be a header or footer. */
    val zoneLines: Int = 2,
    /** A line is repeated when it appears in the zone of at least this share of the pages. */
    val minPageRatio: Double = 0.5,
)

data class CsvConfig(
    val delimiter: Char = ',',
    val quote: Char = '"',
    val encoding: String = "UTF-8",
    val columns: CsvColumns,
    /** Attribute name to column name. */
    val attributes: Map<String, String> = emptyMap(),
    /** Strip HTML markup from every text value. */
    val html: Boolean = false,
    val joins: List<CsvJoin> = emptyList(),
) {
    fun validate(profile: String) {
        require(Charset.isSupported(encoding)) { "Profile '$profile': unknown encoding '$encoding'" }
        joins.forEach { join ->
            require(join.part.matches(PART_NAME) && join.part != MAIN_PART) {
                "Profile '$profile': join part '${join.part}' must match ${PART_NAME.pattern} and differ from '$MAIN_PART'"
            }
            join.encoding?.let { require(Charset.isSupported(it)) { "Profile '$profile': unknown encoding '$it'" } }
        }
        require(joins.map { it.part }.toSet().size == joins.size) { "Profile '$profile': join parts must be unique" }
    }
}

data class CsvColumns(
    val title: String,
    val body: String,
    val key: String? = null,
    val section: String? = null,
    val page: String? = null,
)

/** Rows of another uploaded file attached to the rule whose key column matches. */
data class CsvJoin(
    /** Name of the multipart part holding the file. */
    val part: String,
    /** Column of the joined file holding the value of the main key column. */
    val on: String,
    /** The matching rows are stored as a list under this attribute. */
    val attribute: String,
    /** Columns kept from each row; all except `on` by default. */
    val columns: List<String> = emptyList(),
    /** Optional line appended to the body for each row, with `{column}` placeholders. */
    val appendToBody: String? = null,
    val delimiter: Char? = null,
    val encoding: String? = null,
)

const val MAIN_PART = "file"
private val PART_NAME = Regex("^[a-z][a-z0-9-]{0,31}$")

private fun compile(
    profile: String,
    regex: String,
): Pattern =
    try {
        Pattern.compile(regex)
    } catch (e: IllegalArgumentException) {
        throw IllegalArgumentException("Profile '$profile': invalid expression '$regex': ${e.message}")
    }

private fun namedGroups(
    profile: String,
    regex: String,
): Set<String> = compile(profile, regex).namedGroups().keys

private fun requireKeyGroup(
    profile: String,
    regex: String,
) = require("key" in namedGroups(profile, regex)) { "Profile '$profile': reference pattern '$regex' needs a 'key' group" }

/** Reads profiles from YAML files named `<profile>.yml` or `<profile>.yaml`. */
class ImportProfileLoader(
    private val directories: List<Path>,
) {
    private val mapper =
        YAMLMapper
            .builder()
            .addModule(KotlinModule.Builder().build())
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build()

    /** Files are read on every call, so profile edits apply without a restart. */
    fun load(name: String): ImportProfile? {
        if (!name.matches(PROFILE_NAME)) return null
        val file =
            directories
                .flatMap { dir -> listOf("yml", "yaml").map { dir.resolve("$name.$it") } }
                .firstOrNull { it.isRegularFile() } ?: return null
        return parse(file)
    }

    fun names(): List<String> =
        directories
            .filter { Files.isDirectory(it) }
            .flatMap { dir -> Files.list(dir).use { files -> files.toList() } }
            .filter { it.isRegularFile() && it.extension in setOf("yml", "yaml") && it.nameWithoutExtension.matches(PROFILE_NAME) }
            .map { it.nameWithoutExtension }
            .distinct()
            .sorted()

    fun parse(file: Path): ImportProfile {
        val profile =
            try {
                mapper.readValue<ImportProfile>(Files.readString(file))
            } catch (e: tools.jackson.core.JacksonException) {
                throw IllegalArgumentException("Profile '${file.nameWithoutExtension}' is invalid: ${e.originalMessage}")
            }
        return profile.copy(name = file.nameWithoutExtension).validate()
    }

    private companion object {
        val PROFILE_NAME = Regex("^[a-z0-9][a-z0-9_-]{0,63}$")
    }
}
