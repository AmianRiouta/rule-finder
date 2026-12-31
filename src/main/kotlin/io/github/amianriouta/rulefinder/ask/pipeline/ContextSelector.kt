package io.github.amianriouta.rulefinder.ask.pipeline

import io.github.amianriouta.rulefinder.ask.model.ContextRule

/**
 * Chooses the rules given to the model: each retrieved rule, best first, followed by the rules it references
 * (one level), until the limit is reached. A referenced rule therefore ranks right after the rule that needs it.
 */
object ContextSelector {
    fun select(
        retrieved: List<ContextRule>,
        referenced: Map<String, ContextRule>,
        maxRules: Int,
    ): List<ContextRule> {
        val selected = LinkedHashMap<String, ContextRule>()
        for (rule in retrieved) {
            if (selected.size >= maxRules) break
            selected.putIfAbsent(rule.key, rule)
            for (target in rule.references) {
                if (selected.size >= maxRules) break
                referenced[target]?.let { selected.putIfAbsent(it.key, it) }
            }
        }
        return selected.values.toList()
    }
}
