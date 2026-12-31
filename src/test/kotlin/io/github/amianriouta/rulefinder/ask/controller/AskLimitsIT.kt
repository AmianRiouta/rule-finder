package io.github.amianriouta.rulefinder.ask.controller

import io.github.amianriouta.rulefinder.IntegrationTest
import io.github.amianriouta.rulefinder.TEST_READER_KEY
import io.github.amianriouta.rulefinder.fixtures.FakeChatModel
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.post
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Limits that need settings of their own: rate limit, one question at a time, and a small context window. */
@TestPropertySource(
    properties = [
        "RULEFINDER_READER_KEYS=$TEST_READER_KEY,$RATE_KEY,$QUEUE_KEY,$BUSY_KEY",
        "RULEFINDER_ASK_REQUESTS_PER_MINUTE=3",
        "rulefinder.ask.queue-timeout=300ms",
        "RULEFINDER_CHAT_CONTEXT_SIZE=600",
        "RULEFINDER_CHAT_MAX_ANSWER_TOKENS=100",
    ],
)
class AskLimitsIT : IntegrationTest() {
    @Autowired
    private lateinit var model: FakeChatModel

    @BeforeEach
    fun resetModel() = model.reset()

    private fun ask(
        slug: String,
        key: String,
        question: String = "How many points is golden fruit worth?",
    ): ResultActionsDsl =
        mvc.post("/api/v1/rulesets/$slug/ask") {
            header(HttpHeaders.AUTHORIZATION, bearer(key))
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(mapOf("question" to question))
        }

    private fun orchard(): String {
        val slug = newRuleset()
        publish(importRulebook(slug, 1)).andExpect { status { isOk() } }
        return slug
    }

    @Test
    fun `limits the questions per key and minute`() {
        val slug = orchard()
        repeat(3) { ask(slug, RATE_KEY).andExpect { status { isOk() } } }
        ask(slug, RATE_KEY).andExpect {
            status { isTooManyRequests() }
            header { exists(HttpHeaders.RETRY_AFTER) }
            content { contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON) }
        }
        // Another key has its own allowance.
        ask(slug, TEST_READER_KEY).andExpect { status { isOk() } }
    }

    @Test
    fun `the model answers one question at a time, and a question waiting too long gets 503`() {
        val slug = orchard()
        model.delayMillis = 200
        val pool = Executors.newFixedThreadPool(2)
        val queued = (1..2).map { pool.submit<Int> { ask(slug, QUEUE_KEY).andReturn().response.status } }
        assertThat(queued.map { it.get(30, TimeUnit.SECONDS) }).containsExactly(200, 200)
        assertThat(model.maxConcurrent).isEqualTo(1)

        model.delayMillis = 1_000
        val busy = (1..2).map { pool.submit<Int> { ask(slug, BUSY_KEY).andReturn().response.status } }
        assertThat(busy.map { it.get(30, TimeUnit.SECONDS) }).containsExactlyInAnyOrder(200, 503)
        pool.shutdown()
    }

    @Test
    fun `drops the lowest-ranked rules to fit the context window, never truncating one`() {
        val slug = orchard()
        val response = ask(slug, TEST_READER_KEY, "How do turns, planting, harvesting and fruit points work?").andReturn()
        val metadata = json.readTree(response.response.contentAsString)["metadata"]
        val kept = metadata["contextRules"].items().map { it.asString() }
        val dropped = metadata["droppedRules"].items().map { it.asString() }
        assertThat(dropped).isNotEmpty()
        assertThat(kept.size + dropped.size).isLessThanOrEqualTo(5)

        // Every rule given to the model is complete.
        val user =
            model.prompts
                .single()
                .instructions
                .last()
                .text!!
        kept.forEach { key -> assertThat(user).contains(rule(slug, key).body()["body"].asString()) }
        dropped.forEach { key -> assertThat(user).doesNotContain("key=\"$key\"") }
    }
}

// Fake keys made of a visible pattern: long enough to be accepted, obviously not secrets.
private const val RATE_KEY = "rate-limit-test-key-xxxxxxxxxxxxxxxxxxxx"
private const val QUEUE_KEY = "queue-test-key-xxxxxxxxxxxxxxxxxxxxxxxxx"
private const val BUSY_KEY = "busy-test-key-xxxxxxxxxxxxxxxxxxxxxxxxxx"
