package io.github.amianriouta.rulefinder

import java.nio.file.Files
import java.nio.file.Path

/**
 * Reads a .env file written for the shell (`set -a; . ./.env; set +a`), so the same file works when the
 * application is started without it, from an IDE for example.
 *
 * Supported: `KEY=value`, an optional `export `, blank lines, `#` comments (also after an unquoted value),
 * and values between single or double quotes, which are taken literally. No variable is expanded.
 */
object DotEnv {
    private val line = Regex("""^(?:export\s+)?([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)$""")

    fun load(file: Path): Map<String, String> = if (Files.isRegularFile(file)) parse(Files.readAllLines(file)) else emptyMap()

    fun parse(lines: List<String>): Map<String, String> =
        lines
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { line.matchEntire(it) }
            .associate { match -> match.groupValues[1] to value(match.groupValues[2]) }

    private fun value(raw: String): String {
        val quote = raw.firstOrNull()
        if (quote == '\'' || quote == '"') {
            val end = raw.indexOf(quote, startIndex = 1)
            if (end > 0) return raw.substring(1, end)
        }
        return raw.substringBefore(" #").trim()
    }
}
