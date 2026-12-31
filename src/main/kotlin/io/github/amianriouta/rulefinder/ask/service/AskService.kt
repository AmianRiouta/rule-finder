package io.github.amianriouta.rulefinder.ask.service

import io.github.amianriouta.rulefinder.ask.model.AskMetadata
import io.github.amianriouta.rulefinder.ask.model.AskProperties
import io.github.amianriouta.rulefinder.ask.model.AskResponse
import io.github.amianriouta.rulefinder.ask.model.AskStatus
import io.github.amianriouta.rulefinder.ask.model.Citation
import io.github.amianriouta.rulefinder.ask.model.ContextRule
import io.github.amianriouta.rulefinder.ask.model.NotFoundReason
import io.github.amianriouta.rulefinder.ask.pipeline.AskPrompt
import io.github.amianriouta.rulefinder.ask.pipeline.ContextBudget
import io.github.amianriouta.rulefinder.ask.pipeline.ContextSelector
import io.github.amianriouta.rulefinder.ask.pipeline.ModelAnswer
import io.github.amianriouta.rulefinder.ask.pipeline.ModelAnswerParser
import io.github.amianriouta.rulefinder.ask.repository.AskRepository
import io.github.amianriouta.rulefinder.ask.util.RateLimiter
import io.github.amianriouta.rulefinder.config.ai.AiProperties
import io.github.amianriouta.rulefinder.config.api.InputPatterns
import io.github.amianriouta.rulefinder.config.api.InvalidRequestException
import io.github.amianriouta.rulefinder.config.api.ServiceUnavailableException
import io.github.amianriouta.rulefinder.config.api.TooManyRequestsException
import io.github.amianriouta.rulefinder.ruleset.service.RulesetService
import io.github.amianriouta.rulefinder.search.service.SearchService
import org.slf4j.LoggerFactory
import org.springframework.ai.chat.messages.AssistantMessage
import org.springframework.ai.chat.messages.Message
import org.springframework.ai.chat.messages.SystemMessage
import org.springframework.ai.chat.messages.UserMessage
import org.springframework.ai.chat.model.ChatModel
import org.springframework.ai.chat.prompt.Prompt
import org.springframework.ai.model.tool.StructuredOutputChatOptions
import org.springframework.stereotype.Service
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * A fixed pipeline, not an agent: retrieve the rules, ask the model to answer from them only, check its
 * citations in code, and return the cited rules as stored in the database. When the rules do not support an
 * answer, the result is NOT_FOUND; the model's general knowledge is never used instead.
 */
@Service
class AskService(
    private val rulesets: RulesetService,
    private val search: SearchService,
    private val repository: AskRepository,
    private val chatModel: ChatModel,
    private val properties: AskProperties,
    aiProperties: AiProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val chat = aiProperties.chat
    private val budget = ContextBudget(chat.contextSize, chat.maxAnswerTokens, properties.charsPerToken)
    private val parser = ModelAnswerParser()
    private val rateLimiter = RateLimiter(properties.requestsPerMinute)

    /** One question at a time: a small local model is slower, not faster, when it answers several at once. */
    private val modelLock = Semaphore(1, true)
    private val options = StructuredOutputChatOptions.builder().outputSchema(AskPrompt.SCHEMA).build()

    fun ask(
        rulesetSlug: String,
        rawQuestion: String,
        scope: String?,
        client: String,
    ): AskResponse {
        val question = rawQuestion.trim()
        validate(question, scope)
        rateLimiter.acquire(client)?.let { throw TooManyRequestsException("Too many questions; retry in $it seconds", it) }

        val started = System.nanoTime()
        val ruleset = rulesets.get(rulesetSlug)
        val (ranked, _) = search.rank(ruleset.id, question, scope, properties.maxRules, anyWord = true)
        val retrieved = repository.rules(ruleset.id, ranked.map { it.key })
        val referenced = repository.rules(ruleset.id, retrieved.flatMap { it.references }.distinct()).associateBy { it.key }
        val selected = ContextSelector.select(retrieved, referenced, properties.maxRules)

        val fit = budget.fit(listOf(AskPrompt.SYSTEM, AskPrompt.frame(question)), selected, AskPrompt::block)
        if (fit.dropped.isNotEmpty()) {
            log.info("Ask: {} of {} rules left out to fit a context of {} tokens", fit.dropped.size, selected.size, chat.contextSize)
        }
        val context = fit.kept
        val base = Metadata(context.map { it.key }, fit.dropped.map { it.key }, started)
        if (context.isEmpty()) return notFound(NotFoundReason.NO_RULES, base)

        return withModel { converse(context, question, base) }
    }

    private fun converse(
        context: List<ContextRule>,
        question: String,
        base: Metadata,
    ): AskResponse {
        val messages = mutableListOf<Message>(SystemMessage(AskPrompt.SYSTEM), UserMessage(AskPrompt.user(context, question)))
        val supplied = context.map { it.key }.toSet()
        var last: ModelAnswer.Invalid? = null
        repeat(2) { attempt ->
            val response =
                try {
                    chatModel.call(Prompt(messages.toList(), options))
                } catch (e: RuntimeException) {
                    // The exception type only: messages may quote the request, which holds rule text.
                    log.warn("Chat model unavailable: {}", e.javaClass.simpleName)
                    throw ServiceUnavailableException("The answer model is unavailable; try again later")
                }
            base.record(response.metadata.model, response.metadata.usage)
            val reply =
                response.result
                    ?.output
                    ?.text
                    .orEmpty()
            when (val answer = parser.parse(reply, supplied)) {
                is ModelAnswer.Answered -> {
                    return answered(answer, context, base.withAttempts(attempt + 1))
                }

                ModelAnswer.NotFound -> {
                    return notFound(NotFoundReason.NO_EVIDENCE, base.withAttempts(attempt + 1))
                }

                is ModelAnswer.Invalid -> {
                    last = answer
                    log.info("Ask: invalid model reply on attempt {} ({})", attempt + 1, if (answer.citations) "citations" else "format")
                    messages += AssistantMessage(reply)
                    messages += UserMessage(AskPrompt.retry(answer.problem))
                }
            }
        }
        val reason = if (last?.citations == true) NotFoundReason.INVALID_CITATIONS else NotFoundReason.INVALID_OUTPUT
        return notFound(reason, base.withAttempts(2))
    }

    private fun <T> withModel(block: () -> T): T {
        if (!modelLock.tryAcquire(properties.queueTimeout.toMillis(), TimeUnit.MILLISECONDS)) {
            throw ServiceUnavailableException("The answer model is busy; try again later")
        }
        try {
            return block()
        } finally {
            modelLock.release()
        }
    }

    private fun validate(
        question: String,
        scope: String?,
    ) {
        if (question.isEmpty()) throw InvalidRequestException("The question must not be empty")
        if (question.length > properties.maxQuestionLength) {
            throw InvalidRequestException("The question must have at most ${properties.maxQuestionLength} characters")
        }
        if (!Regex(InputPatterns.MULTI_LINE).matches(question)) throw InvalidRequestException("The question contains control characters")
        if (scope != null && (scope.isBlank() || !InputPatterns.isSingleLine(scope))) throw InvalidRequestException("Invalid scope")
    }

    /** The citations hold the text from the database, in the order the model cited the rules. */
    private fun answered(
        answer: ModelAnswer.Answered,
        context: List<ContextRule>,
        metadata: Metadata,
    ): AskResponse {
        val byKey = context.associateBy { it.key }
        val citations =
            answer.keys.map { key ->
                byKey.getValue(key).let { Citation(it.key, it.scope, it.section, it.title, it.page, it.body, it.source) }
            }
        return AskResponse(AskStatus.ANSWERED, answer.answer, citations, metadata.build(chat.model, null))
    }

    private fun notFound(
        reason: NotFoundReason,
        metadata: Metadata,
    ) = AskResponse(AskStatus.NOT_FOUND, null, emptyList(), metadata.build(chat.model, reason))

    /** Collects what the response reports about the model calls. */
    private class Metadata(
        val contextRules: List<String>,
        val droppedRules: List<String>,
        val started: Long,
        var attempts: Int = 0,
    ) {
        private var model: String? = null
        private var prompt: Int? = null
        private var completion: Int? = null

        fun record(
            model: String?,
            usage: org.springframework.ai.chat.metadata.Usage?,
        ) {
            if (!model.isNullOrBlank()) this.model = model
            usage?.promptTokens?.let { prompt = (prompt ?: 0) + it }
            usage?.completionTokens?.let { completion = (completion ?: 0) + it }
        }

        fun withAttempts(attempts: Int) = also { it.attempts = attempts }

        fun build(
            configuredModel: String,
            reason: NotFoundReason?,
        ) = AskMetadata(
            model = if (attempts == 0) null else model ?: configuredModel,
            latencyMs = (System.nanoTime() - started) / 1_000_000,
            promptTokens = prompt,
            completionTokens = completion,
            totalTokens = if (prompt == null && completion == null) null else (prompt ?: 0) + (completion ?: 0),
            attempts = attempts,
            contextRules = contextRules,
            droppedRules = droppedRules,
            reason = reason,
        )
    }
}
