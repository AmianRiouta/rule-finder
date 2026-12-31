package io.github.amianriouta.rulefinder.ask.pipeline

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ModelAnswerParserTest {
    private val parser = ModelAnswerParser()
    private val supplied = setOf("core.1", "core.2")

    @Test
    fun `accepts a valid answer citing supplied rules`() {
        val answer = parser.parse("""{"status":"ANSWERED","answer":" Two turns. ","rules":["core.2","core.2"," core.1"]}""", supplied)
        assertThat(answer).isEqualTo(ModelAnswer.Answered("Two turns.", listOf("core.2", "core.1")))
    }

    @Test
    fun `tolerates code fences and words around the JSON`() {
        val reply = "Sure:\n```json\n{\"status\": \"ANSWERED\", \"answer\": \"Yes.\", \"rules\": [\"core.1\"], \"extra\": 1}\n```"
        assertThat(parser.parse(reply, supplied)).isInstanceOf(ModelAnswer.Answered::class.java)
    }

    @Test
    fun `NOT_FOUND ignores whatever else the model wrote`() {
        assertThat(parser.parse("""{"status":"not_found","answer":"","rules":["core.9"]}""", supplied)).isEqualTo(ModelAnswer.NotFound)
    }

    @Test
    fun `rejects citations of rules that were not supplied`() {
        val answer = parser.parse("""{"status":"ANSWERED","answer":"Ten points.","rules":["core.1","core.9.9"]}""", supplied)
        assertThat(answer).isEqualTo(ModelAnswer.Invalid("it cites rules that were not given: core.9.9", citations = true))
        assertThat(
            (parser.parse("""{"status":"ANSWERED","answer":"Yes.","rules":[]}""", supplied) as ModelAnswer.Invalid).citations,
        ).isTrue()
    }

    @Test
    fun `rejects malformed or incomplete replies`() {
        for (reply in listOf(
            "",
            "I think the answer is two.",
            """{"status":"ANSWERED","answer":"Yes.","rules":"core.1"}""",
            """{"status":"ANSWERED","answer":"","rules":["core.1"]}""",
            """{"status":"MAYBE","answer":"Yes.","rules":["core.1"]}""",
            """{"status":"ANSWERED","answer":"Yes.","rules":["core.1"]""",
            """{"status":"ANSWERED","answer":"${"x".repeat(4001)}","rules":["core.1"]}""",
        )) {
            val answer = parser.parse(reply, supplied)
            assertThat(answer).describedAs(reply.take(60)).isInstanceOf(ModelAnswer.Invalid::class.java)
            assertThat((answer as ModelAnswer.Invalid).citations).isFalse()
        }
    }
}
