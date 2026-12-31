package io.github.amianriouta.rulefinder.ingestion.parser.csv

import io.github.amianriouta.rulefinder.ingestion.parser.ImportWarning
import io.github.amianriouta.rulefinder.ingestion.parser.ParseResult
import io.github.amianriouta.rulefinder.ingestion.parser.RawRule
import io.github.amianriouta.rulefinder.ingestion.parser.WarningCode
import io.github.amianriouta.rulefinder.ingestion.profile.CsvConfig
import io.github.amianriouta.rulefinder.ingestion.profile.CsvJoin
import io.github.amianriouta.rulefinder.ingestion.profile.MAIN_PART
import io.github.amianriouta.rulefinder.ingestion.profile.ReferenceConfig
import org.apache.commons.csv.CSVFormat
import org.apache.commons.csv.CSVRecord
import org.jsoup.Jsoup
import java.io.ByteArrayInputStream
import java.io.InputStreamReader
import java.nio.charset.Charset
import java.nio.charset.CharsetDecoder
import java.nio.charset.CodingErrorAction

class CsvParseException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/**
 * Reads one rule per row of the main file. Rows of joined files are attached to the rule whose key
 * column matches their `on` column. Files are given by multipart part name; the main file is `file`.
 */
class CsvRuleParser(
    private val config: CsvConfig,
    private val references: ReferenceConfig = ReferenceConfig(),
) {
    fun parse(files: Map<String, ByteArray>): ParseResult {
        val main = files[MAIN_PART] ?: throw CsvParseException("Missing the main file (part '$MAIN_PART')")
        val warnings = mutableListOf<ImportWarning>()
        val rows = read(main, config.delimiter, config.encoding, MAIN_PART)
        val columns = config.columns
        val required = listOfNotNull(columns.title, columns.body, columns.key, columns.section, columns.page) + config.attributes.values
        requireColumns(rows.header, required + listOfNotNull(references.column), MAIN_PART)

        val joined = mutableMapOf<String, MutableMap<String, List<Map<String, String>>>>()
        for (join in config.joins) {
            val bytes = files[join.part] ?: throw CsvParseException("Missing the joined file (part '${join.part}')")
            val joinRows = read(bytes, join.delimiter ?: config.delimiter, join.encoding ?: config.encoding, join.part)
            val kept = join.columns.ifEmpty { joinRows.header - join.on }
            requireColumns(joinRows.header, kept + join.on, join.part)
            joined[join.part] =
                joinRows.records
                    .groupBy({ it.get(join.on).trim() }, { record -> kept.associateWith { text(record.get(it)) } })
                    .toMutableMap()
        }

        val rules =
            rows.records.map { record ->
                val sourceKey = columns.key?.let { record.get(it).trim() }
                val attributes = mutableMapOf<String, Any>()
                config.attributes.forEach { (name, column) ->
                    text(record.get(column)).takeIf { it.isNotEmpty() }?.let {
                        attributes[name] =
                            it
                    }
                }
                val bodyLines = mutableListOf(text(record.get(columns.body)))
                for (join in config.joins) {
                    val matches = sourceKey?.let { joined.getValue(join.part).remove(it) }.orEmpty()
                    if (matches.isNotEmpty()) {
                        attributes[join.attribute] = matches
                        join.appendToBody?.let { template -> matches.forEach { bodyLines += render(template, it) } }
                    }
                }
                RawRule(
                    section = columns.section?.let { text(record.get(it)) }.orEmpty(),
                    title = text(record.get(columns.title)),
                    body = bodyLines.filter { it.isNotBlank() }.joinToString("\n"),
                    page = columns.page?.let { record.get(it).trim().toIntOrNull() },
                    sourceKey = sourceKey,
                    attributes = attributes,
                    explicitReferences =
                        references.column
                            ?.let { record.get(it) }
                            ?.split(references.separator)
                            ?.map { it.trim() }
                            ?.filter { it.isNotEmpty() }
                            .orEmpty(),
                )
            }
        config.joins.forEach { join -> unmatched(join, joined.getValue(join.part), warnings) }
        return ParseResult(rules, warnings)
    }

    private fun unmatched(
        join: CsvJoin,
        left: Map<String, List<Map<String, String>>>,
        warnings: MutableList<ImportWarning>,
    ) {
        left.keys.sorted().forEach { key ->
            warnings += ImportWarning(WarningCode.UNMATCHED_JOIN_ROW, null, "Rows of '${join.part}' with ${join.on} = '$key' match no rule")
        }
    }

    private class Rows(
        val header: List<String>,
        val records: List<CSVRecord>,
    )

    private fun read(
        bytes: ByteArray,
        delimiter: Char,
        encoding: String,
        part: String,
    ): Rows {
        val format =
            CSVFormat.DEFAULT
                .builder()
                .setDelimiter(delimiter)
                .setQuote(config.quote)
                .setHeader()
                .setSkipHeaderRecord(true)
                .setIgnoreEmptyLines(true)
                .setIgnoreSurroundingSpaces(true)
                .get()
        try {
            InputStreamReader(ByteArrayInputStream(stripBom(bytes)), strictDecoder(Charset.forName(encoding))).use { reader ->
                format.parse(reader).use { parser ->
                    return Rows(parser.headerNames, parser.records)
                }
            }
        } catch (e: java.io.IOException) {
            throw CsvParseException("File '$part' is not valid $encoding CSV", e)
        } catch (e: java.io.UncheckedIOException) {
            throw CsvParseException("File '$part' is not valid $encoding CSV", e)
        } catch (e: IllegalArgumentException) {
            throw CsvParseException("File '$part' has an invalid header: ${e.message}", e)
        } catch (e: IllegalStateException) {
            throw CsvParseException("File '$part' is malformed: ${e.message}", e)
        }
    }

    private fun requireColumns(
        header: List<String>,
        columns: List<String>,
        part: String,
    ) {
        val missing = columns.distinct().filterNot { it in header }
        if (missing.isNotEmpty()) throw CsvParseException("File '$part' lacks the columns ${missing.joinToString()}")
    }

    private fun text(value: String?): String = value.orEmpty().let { if (config.html) HtmlText.strip(it) else it.trim() }

    private fun render(
        template: String,
        row: Map<String, String>,
    ): String = PLACEHOLDER.replace(template) { row[it.groupValues[1]].orEmpty() }.trim()

    private fun stripBom(bytes: ByteArray): ByteArray =
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            bytes.copyOfRange(3, bytes.size)
        } else {
            bytes
        }

    private fun strictDecoder(charset: Charset): CharsetDecoder =
        charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)

    private companion object {
        val PLACEHOLDER = Regex("\\{([^{}]+)}")
    }
}

/** Turns an HTML fragment into plain text. Markup is parsed, never executed, and only its text is kept. */
object HtmlText {
    private val breaks = Regex("(?i)<br\\s*/?>|</(p|div|li|h[1-6]|tr)>")

    fun strip(html: String): String {
        if ('<' !in html && '&' !in html) return html.trim()
        val body = Jsoup.parseBodyFragment(breaks.replace(html, "$0\n")).body()
        // The content of these elements is code or markup, not text.
        body.select("script, style, template, noscript, iframe, object").remove()
        return body
            .wholeText()
            .lines()
            .map { it.replace(Regex("[ \\t\\u00A0]+"), " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }
}
