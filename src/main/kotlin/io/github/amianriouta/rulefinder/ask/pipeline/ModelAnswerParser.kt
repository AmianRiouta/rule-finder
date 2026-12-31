package io.github.amianriouta.rulefinder.ask.pipeline

import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

sealed interface ModelAnswer {
    data class Answered(
        val answer: String,
        val keys: List<String>,
    ) : ModelAnswer

    data object NotFound : ModelAnswer

    data class Invalid(
        val problem: String,
        val citations: Boolean,
    ) : ModelAnswer
}

/**
 * Validates the model's reply in code: small models do not always respect a JSON schema. An answer must cite
 * at least one rule, and only rules that were supplied.
 */
class ModelAnswerParser(
    private val mapper: JsonMapper = JsonMapper.builder().build(),
    private val maxAnswerLength: Int = 4000,
) {
    fun parse(
        reply: String,
        suppliedKeys: Set<String>,
    ): ModelAnswer {
        val json = jsonObject(reply) ?: return ModelAnswer.Invalid("it is not a JSON object", citations = false)
        val node =
            try {
                mapper.readTree(json)
            } catch (_: JacksonException) {
                return ModelAnswer.Invalid("it is not valid JSON", citations = false)
            }
        return when (node.text("status")?.uppercase()) {
            "NOT_FOUND" -> ModelAnswer.NotFound
            "ANSWERED" -> answered(node, suppliedKeys)
            else -> ModelAnswer.Invalid("\"status\" must be ANSWERED or NOT_FOUND", citations = false)
        }
    }

    private fun answered(
        node: JsonNode,
        suppliedKeys: Set<String>,
    ): ModelAnswer {
        val answer = node.text("answer")?.trim()
        if (answer.isNullOrEmpty()) return ModelAnswer.Invalid("\"answer\" is empty", citations = false)
        if (answer.length > maxAnswerLength) return ModelAnswer.Invalid("\"answer\" is too long", citations = false)
        val rules = node.get("rules")
        if (rules == null || !rules.isArray) return ModelAnswer.Invalid("\"rules\" must be a list of keys", citations = false)
        val keys =
            (0 until rules.size())
                .mapNotNull {
                    rules
                        .get(it)
                        .takeIf { k -> k.isString }
                        ?.asString()
                        ?.trim()
                }.distinct()
        if (keys.isEmpty()) return ModelAnswer.Invalid("an answer must cite at least one rule", citations = true)
        val unknown = keys.filterNot { it in suppliedKeys }
        if (unknown.isNotEmpty()) {
            return ModelAnswer.Invalid(
                "it cites rules that were not given: ${unknown.joinToString()}",
                citations = true,
            )
        }
        return ModelAnswer.Answered(answer, keys)
    }

    private fun JsonNode.text(field: String): String? = get(field)?.takeIf { it.isString }?.asString()

    /** Tolerates code fences or words around the object, which small models sometimes add. */
    private fun jsonObject(reply: String): String? {
        val start = reply.indexOf('{')
        val end = reply.lastIndexOf('}')
        return if (start >= 0 && end > start) reply.substring(start, end + 1) else null
    }
}
