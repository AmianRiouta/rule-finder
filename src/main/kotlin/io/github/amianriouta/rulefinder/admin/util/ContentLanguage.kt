package io.github.amianriouta.rulefinder.admin.util

import org.springframework.stereotype.Component

/**
 * The HTML `lang` of rule text, from the PostgreSQL text search language it is searched in. Rule text is
 * marked with the language of its ruleset, never the interface language. Unknown or language-neutral
 * configurations (such as `simple`) give an empty value: undetermined. In templates:
 * `th:lang="${@contentLanguage.tag(rule.lang)}"`.
 */
@Component("contentLanguage")
class ContentLanguage {
    private val tags =
        mapOf(
            "arabic" to "ar",
            "armenian" to "hy",
            "basque" to "eu",
            "catalan" to "ca",
            "danish" to "da",
            "dutch" to "nl",
            "english" to "en",
            "estonian" to "et",
            "finnish" to "fi",
            "french" to "fr",
            "german" to "de",
            "greek" to "el",
            "hindi" to "hi",
            "hungarian" to "hu",
            "indonesian" to "id",
            "irish" to "ga",
            "italian" to "it",
            "lithuanian" to "lt",
            "nepali" to "ne",
            "norwegian" to "no",
            "polish" to "pl",
            "portuguese" to "pt",
            "romanian" to "ro",
            "russian" to "ru",
            "serbian" to "sr",
            "spanish" to "es",
            "swedish" to "sv",
            "tamil" to "ta",
            "turkish" to "tr",
            "yiddish" to "yi",
        )

    fun tag(textSearchLanguage: String?): String = tags[textSearchLanguage].orEmpty()
}
