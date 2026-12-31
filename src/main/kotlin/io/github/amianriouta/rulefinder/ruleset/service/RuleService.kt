package io.github.amianriouta.rulefinder.ruleset.service

import io.github.amianriouta.rulefinder.config.api.NotFoundException
import io.github.amianriouta.rulefinder.ruleset.model.Rule
import io.github.amianriouta.rulefinder.ruleset.repository.RuleRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class RuleService(
    private val rulesets: RulesetService,
    private val repository: RuleRepository,
) {
    @Transactional(readOnly = true)
    fun get(
        rulesetSlug: String,
        key: String,
    ): Rule {
        val ruleset = rulesets.get(rulesetSlug)
        return repository.findCurrent(ruleset.id, key) ?: throw NotFoundException("Rule '$key' not found in '$rulesetSlug'")
    }
}
