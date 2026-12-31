package io.github.amianriouta.rulefinder.config.ai

import org.springframework.ai.chat.model.ChatModel
import org.springframework.ai.chat.model.ChatResponse
import org.springframework.ai.chat.prompt.ChatOptions
import org.springframework.ai.chat.prompt.Prompt
import org.springframework.ai.model.tool.StructuredOutputChatOptions

/**
 * Sends the configured options with every request, so that none is lost in Spring AI's option merging.
 * A request may only add an output schema; everything else comes from configuration.
 */
class ConfiguredChatModel(
    private val delegate: ChatModel,
    private val options: ChatOptions,
) : ChatModel {
    override fun call(prompt: Prompt): ChatResponse = delegate.call(Prompt(prompt.instructions, merged(prompt.options)))

    private fun merged(requested: ChatOptions?): ChatOptions {
        val schema = (requested as? StructuredOutputChatOptions)?.outputSchema ?: return options
        val defaults = options as? StructuredOutputChatOptions ?: return options
        return defaults.mutate().outputSchema(schema).build()
    }
}
