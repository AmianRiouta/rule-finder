package io.github.amianriouta.rulefinder.fixtures

import org.springframework.ai.chat.messages.AssistantMessage
import org.springframework.ai.chat.metadata.ChatResponseMetadata
import org.springframework.ai.chat.metadata.DefaultUsage
import org.springframework.ai.chat.model.ChatModel
import org.springframework.ai.chat.model.ChatResponse
import org.springframework.ai.chat.model.Generation
import org.springframework.ai.chat.prompt.Prompt
import org.springframework.web.client.ResourceAccessException
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/**
 * A deterministic stand-in for the chat model. By default it answers from the supplied rule sharing the most
 * words with the question, or replies NOT_FOUND. Tests can script replies, make it slow or unavailable, and
 * check how many calls ran at the same time.
 */
class FakeChatModel : ChatModel {
    @Volatile
    var available = true

    @Volatile
    var delayMillis = 0L

    /** Scripted replies, used in order before the default behaviour. */
    val replies: MutableList<String> = Collections.synchronizedList(mutableListOf())

    val prompts: MutableList<Prompt> = Collections.synchronizedList(mutableListOf())

    private val running = AtomicInteger()

    @Volatile
    var maxConcurrent = 0

    fun reset() {
        available = true
        delayMillis = 0
        replies.clear()
        prompts.clear()
        maxConcurrent = 0
    }

    override fun call(prompt: Prompt): ChatResponse {
        val now = running.incrementAndGet()
        synchronized(this) { maxConcurrent = maxOf(maxConcurrent, now) }
        try {
            if (delayMillis > 0) Thread.sleep(delayMillis)
            if (!available) throw ResourceAccessException("Connection refused")
            prompts += prompt
            val reply = synchronized(replies) { if (replies.isNotEmpty()) replies.removeAt(0) else null } ?: answer(prompt)
            val input = prompt.instructions.sumOf { it.text.orEmpty().length } / 4
            val metadata =
                ChatResponseMetadata
                    .builder()
                    .model(MODEL)
                    .usage(DefaultUsage(input, reply.length / 4))
                    .build()
            return ChatResponse(listOf(Generation(AssistantMessage(reply))), metadata)
        } finally {
            running.decrementAndGet()
        }
    }

    private fun answer(prompt: Prompt): String {
        val user =
            prompt.instructions
                .last()
                .text
                .orEmpty()
        val question = words(user.substringAfterLast("Question:"))
        val best =
            RULE
                .findAll(user)
                .map { it.groupValues[1] to words(it.groupValues[3]).count { word -> word in question } }
                .filter { it.second >= 2 }
                .maxByOrNull { it.second }
                ?: return """{"status":"NOT_FOUND","answer":"","rules":[]}"""
        return """{"status":"ANSWERED","answer":"According to rule ${best.first}, yes.","rules":["${best.first}"]}"""
    }

    private fun words(text: String) =
        WORD
            .findAll(text.lowercase())
            .map { it.value.removeSuffix("s") }
            .filter { it.length > 3 }
            .toSet()

    companion object {
        const val MODEL = "fake-chat-model"
        private val RULE = Regex("<rule key=\"([^\"]+)\" title=\"([^\"]*)\"[^>]*>\\n(.*?)\\n</rule>", RegexOption.DOT_MATCHES_ALL)
        private val WORD = Regex("\\p{L}+")
    }
}
