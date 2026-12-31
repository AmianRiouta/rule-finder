package io.github.amianriouta.rulefinder.ingestion.parser.pdf

import io.github.amianriouta.rulefinder.ingestion.parser.ImportWarning
import io.github.amianriouta.rulefinder.ingestion.parser.ParseResult
import io.github.amianriouta.rulefinder.ingestion.parser.RawRule
import io.github.amianriouta.rulefinder.ingestion.parser.WarningCode
import io.github.amianriouta.rulefinder.ingestion.profile.HeadingConfig
import io.github.amianriouta.rulefinder.ingestion.profile.HeadingRole

/**
 * Splits lines into rules at headings: a rule runs from its heading to the next heading, whatever its
 * length. Section headings only set the section of the rules that follow. The page of a rule is the page
 * of its heading.
 */
class HeadingSplitter(
    headings: List<HeadingConfig>,
    ignoreLines: List<String> = emptyList(),
) {
    private val headings = headings.map { Regex(it.pattern) to it.role }
    private val ignored = ignoreLines.map(::Regex)

    private class Draft(
        val section: String,
        val title: String,
        val number: String?,
        val page: Int,
    ) {
        val lines = mutableListOf<TextLine>()
    }

    fun split(lines: List<TextLine>): ParseResult {
        val rules = mutableListOf<RawRule>()
        var section = ""
        var current: Draft? = null
        var skipped = 0

        fun close() {
            current?.let { rules += RawRule(it.section, it.title, joinLines(it.lines), it.page, it.number) }
            current = null
        }

        for (line in lines) {
            if (ignored.any { it.matches(line.text) }) continue
            val heading = headings.firstNotNullOfOrNull { (regex, role) -> regex.matchEntire(line.text)?.let { it to role } }
            if (heading != null) {
                val (match, role) = heading
                val title = match.groups["title"]!!.value.trim()
                close()
                when (role) {
                    HeadingRole.SECTION -> section = title
                    HeadingRole.RULE -> current = Draft(section, title, match.groupOrNull("number"), line.page)
                }
            } else {
                val draft = current
                if (draft != null) {
                    draft.lines += line
                } else if (line.text.isNotBlank()) {
                    skipped++
                }
            }
        }
        close()
        val warnings =
            if (skipped > 0) {
                listOf(ImportWarning(WarningCode.SKIPPED_TEXT, null, "$skipped lines outside any rule were skipped"))
            } else {
                emptyList()
            }
        return ParseResult(rules, warnings)
    }

    private fun MatchResult.groupOrNull(name: String): String? =
        try {
            groups[name]?.value?.trim()
        } catch (_: IllegalArgumentException) {
            null
        }

    companion object {
        /** Joins wrapped lines, removing end-of-line hyphenation and keeping paragraph breaks. */
        fun joinLines(lines: List<TextLine>): String {
            val out = StringBuilder()
            lines.forEachIndexed { index, line ->
                val text = line.text.trim()
                if (text.isEmpty()) return@forEachIndexed
                if (out.isNotEmpty()) {
                    val previous = lines[index - 1]
                    when {
                        previous.paragraphEnd -> {
                            out.append('\n')
                        }

                        out.endsWith("-") && out.length > 1 && out[out.length - 2].isLetter() && text.first().isLowerCase() -> {
                            out.setLength(out.length - 1)
                        }

                        else -> {
                            out.append(' ')
                        }
                    }
                }
                out.append(text)
            }
            return out.toString()
        }
    }
}
