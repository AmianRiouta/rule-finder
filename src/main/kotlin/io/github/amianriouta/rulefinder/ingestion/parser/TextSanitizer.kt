package io.github.amianriouta.rulefinder.ingestion.parser

/**
 * Cleans text extracted from imported documents before it is used or stored: unifies line breaks and
 * removes control characters (NUL included, which PostgreSQL refuses), keeping line breaks and tabs.
 */
object TextSanitizer {
    private val controls = Regex("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\x7F]")

    fun clean(text: String): String = controls.replace(text.replace("\r\n", "\n").replace('\r', '\n'), "")

    fun clean(rule: RawRule): RawRule =
        rule.copy(
            section = clean(rule.section),
            title = clean(rule.title),
            body = clean(rule.body),
            sourceKey = rule.sourceKey?.let(::clean),
            attributes = rule.attributes.mapKeys { clean(it.key) }.mapValues { cleanValue(it.value) },
            explicitReferences = rule.explicitReferences.map(::clean),
        )

    private fun cleanValue(value: Any): Any =
        when (value) {
            is String -> clean(value)
            is Map<*, *> -> value.entries.associate { (k, v) -> clean(k.toString()) to v?.let(::cleanValue) }
            is List<*> -> value.map { it?.let(::cleanValue) }
            else -> value
        }
}
