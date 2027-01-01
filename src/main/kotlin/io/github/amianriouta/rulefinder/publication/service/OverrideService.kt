package io.github.amianriouta.rulefinder.publication.service

import io.github.amianriouta.rulefinder.config.api.NotFoundException
import io.github.amianriouta.rulefinder.publication.model.OverrideResult
import io.github.amianriouta.rulefinder.publication.model.OverrideState
import io.github.amianriouta.rulefinder.publication.repository.OverrideRepository
import io.github.amianriouta.rulefinder.ruleset.model.Rule
import io.github.amianriouta.rulefinder.ruleset.service.RuleService
import io.github.amianriouta.rulefinder.ruleset.service.RulesetService
import io.github.amianriouta.rulefinder.search.service.EmbeddingService
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/**
 * A manual correction of a published rule's body. It records the hash of the source text it corrects, so
 * a later import that changes that text marks it stale instead of silently hiding the change. Each change
 * creates a release; writing the same override again changes nothing and creates none.
 */
@Service
class OverrideService(
    private val rulesets: RulesetService,
    private val rules: RuleService,
    private val repository: OverrideRepository,
    private val embeddings: EmbeddingService,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** Not transactional: the new text is embedded after it is saved, and never inside a transaction. */
    fun put(
        rulesetSlug: String,
        key: String,
        body: String,
        reason: String,
    ): Rule {
        val ruleset = rulesets.get(rulesetSlug)
        when (repository.set(ruleset.id, key, body.trim(), reason.trim())) {
            OverrideResult.RULE_NOT_FOUND -> {
                throw NotFoundException("Rule '$key' not found in '$rulesetSlug'")
            }

            OverrideResult.UNCHANGED -> {
                log.info("Override for rule {} in ruleset {} unchanged", key, rulesetSlug)
            }

            OverrideResult.SAVED -> {
                log.info("Override set for rule {} in ruleset {}", key, rulesetSlug)
                embeddings.backfill(ruleset.id)
            }
        }
        return rules.get(rulesetSlug, key)
    }

    fun state(
        rulesetSlug: String,
        key: String,
    ): OverrideState {
        val ruleset = rulesets.get(rulesetSlug)
        return repository.state(ruleset.id, key) ?: throw NotFoundException("Rule '$key' not found in '$rulesetSlug'")
    }

    fun delete(
        rulesetSlug: String,
        key: String,
    ) {
        val ruleset = rulesets.get(rulesetSlug)
        if (!repository.delete(ruleset.id, key)) throw NotFoundException("No override for rule '$key' in '$rulesetSlug'")
        log.info("Override removed for rule {} in ruleset {}", key, rulesetSlug)
        embeddings.backfill(ruleset.id)
    }
}
