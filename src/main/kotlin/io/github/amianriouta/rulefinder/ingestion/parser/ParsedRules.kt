package io.github.amianriouta.rulefinder.ingestion.parser

import io.github.amianriouta.rulefinder.ingestion.profile.CheckConfig
import io.github.amianriouta.rulefinder.ingestion.profile.KeyConfig
import io.github.amianriouta.rulefinder.ingestion.profile.KeyStrategy
import io.github.amianriouta.rulefinder.ingestion.profile.ReferenceConfig
import java.text.Normalizer

/** A rule as read from a document, before its key is final. */
data class RawRule(
    val section: String,
    val title: String,
    val body: String,
    val page: Int? = null,
    /** Heading number (PDF) or key column value (CSV), when the document has one. */
    val sourceKey: String? = null,
    val attributes: Map<String, Any> = emptyMap(),
    /** Reference targets listed explicitly, before normalization. */
    val explicitReferences: List<String> = emptyList(),
)

data class ParsedRule(
    val key: String,
    val section: String,
    val title: String,
    val body: String,
    val page: Int?,
    val position: Int,
    val attributes: Map<String, Any>,
    val references: Set<String>,
)

enum class WarningCode {
    DUPLICATE_KEY,
    MISSING_KEY,
    SHORT_RULE,
    LONG_RULE,
    UNRESOLVED_REFERENCE,
    UNMATCHED_JOIN_ROW,
    SKIPPED_TEXT,

    /** The text seems to be in another language than the one it will be searched in. */
    LANGUAGE_MISMATCH,
}

/** Shown to the reviewer of a draft. The detail never quotes rule text, only keys and figures. */
data class ImportWarning(
    val code: WarningCode,
    val ruleKey: String?,
    val detail: String,
)

data class ParseResult(
    val rules: List<RawRule>,
    val warnings: List<ImportWarning> = emptyList(),
)

data class AnalyzedImport(
    val rules: List<ParsedRule>,
    val warnings: List<ImportWarning>,
)

/** Builds keys that stay the same between imports of successive versions of a document. */
class RuleKeys(
    private val config: KeyConfig,
) {
    fun keyFor(rule: RawRule): String? {
        val base =
            when (config.strategy) {
                KeyStrategy.NUMBER, KeyStrategy.COLUMN -> rule.sourceKey?.let(::normalize)
                KeyStrategy.TITLE -> titleKey(rule)
            }
        return base?.takeIf { it.isNotEmpty() }?.let { config.prefix + it }
    }

    fun titleKey(rule: RawRule): String = listOf(rule.section, rule.title).map(::slug).filter { it.isNotEmpty() }.joinToString(".")

    /** Reference targets are written like source keys, so they go through the same normalization. */
    fun referenceKey(raw: String): String? = normalize(raw).takeIf { it.isNotEmpty() }?.let { config.prefix + it }

    companion object {
        /** Case, accents, spacing and trailing dots do not change a key. */
        fun normalize(value: String): String =
            stripAccents(value)
                .lowercase()
                .trim()
                .replace(Regex("\\s+"), "-")
                .replace(Regex("[^a-z0-9._:-]"), "")
                .replace(Regex("-{2,}"), "-")
                .trim('.', '-', ':')

        fun slug(value: String): String =
            stripAccents(value)
                .lowercase()
                .replace(Regex("[^a-z0-9]+"), "-")
                .trim('-')

        private fun stripAccents(value: String) = Normalizer.normalize(value, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
    }
}

/** Assigns keys and positions, extracts references and reports what a reviewer should look at. */
class ImportAnalyzer(
    private val keyConfig: KeyConfig,
    private val referenceConfig: ReferenceConfig,
    private val checks: CheckConfig,
) {
    private val keys = RuleKeys(keyConfig)
    private val referencePatterns = referenceConfig.patterns.map(::Regex)

    /** @param externalKeys keys published in the other scopes of the ruleset, valid reference targets. */
    fun analyze(
        parsed: ParseResult,
        externalKeys: Set<String> = emptySet(),
    ): AnalyzedImport {
        val warnings = parsed.warnings.toMutableList()
        val seen = mutableMapOf<String, Int>()
        val rules =
            parsed.rules.map(TextSanitizer::clean).mapIndexed { index, raw ->
                val key = uniqueKey(raw, seen, warnings)
                val body = raw.body.trim()
                when {
                    body.length < checks.minLength -> {
                        warnings += ImportWarning(WarningCode.SHORT_RULE, key, "Body has ${body.length} characters")
                    }

                    body.length > checks.maxLength -> {
                        warnings += ImportWarning(WarningCode.LONG_RULE, key, "Body has ${body.length} characters")
                    }
                }
                ParsedRule(
                    key = key,
                    section = raw.section.trim(),
                    title = raw.title.trim(),
                    body = body,
                    page = raw.page,
                    position = index + 1,
                    attributes = raw.attributes,
                    references = references(raw, body) - key,
                )
            }
        val known = rules.map { it.key }.toSet() + externalKeys
        rules.forEach { rule ->
            rule.references.filterNot { it in known }.sorted().forEach { target ->
                warnings += ImportWarning(WarningCode.UNRESOLVED_REFERENCE, rule.key, "Reference to '$target' matches no rule")
            }
        }
        return AnalyzedImport(rules, warnings)
    }

    private fun uniqueKey(
        raw: RawRule,
        seen: MutableMap<String, Int>,
        warnings: MutableList<ImportWarning>,
    ): String {
        val candidate =
            keys.keyFor(raw) ?: (keyConfig.prefix + keys.titleKey(raw)).also {
                warnings += ImportWarning(WarningCode.MISSING_KEY, it, "No source key; the key was derived from the title")
            }
        val count = seen.merge(candidate, 1, Int::plus)!!
        if (count == 1) return candidate
        val renamed = "$candidate-dup$count"
        warnings += ImportWarning(WarningCode.DUPLICATE_KEY, renamed, "Key '$candidate' appears $count times; renamed to '$renamed'")
        return renamed
    }

    private fun references(
        raw: RawRule,
        body: String,
    ): Set<String> {
        val fromText = referencePatterns.flatMap { pattern -> pattern.findAll(body).mapNotNull { it.groups["key"]?.value }.toList() }
        return (fromText + raw.explicitReferences).mapNotNull(keys::referenceKey).toSet()
    }
}
