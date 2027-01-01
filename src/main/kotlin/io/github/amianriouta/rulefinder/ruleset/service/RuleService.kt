package io.github.amianriouta.rulefinder.ruleset.service

import io.github.amianriouta.rulefinder.config.api.NotFoundException
import io.github.amianriouta.rulefinder.release.service.ReleaseService
import io.github.amianriouta.rulefinder.ruleset.model.Rule
import io.github.amianriouta.rulefinder.ruleset.repository.RuleRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

@Service
class RuleService(
    private val rulesets: RulesetService,
    private val releases: ReleaseService,
    private val repository: RuleRepository,
) {
    /** The rule in the latest release. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun get(
        rulesetSlug: String,
        key: String,
    ): Rule {
        val ruleset = rulesets.get(rulesetSlug)
        val rule = releases.latest(ruleset.id)?.let { repository.findCurrent(ruleset.id, key, it) }
        return rule ?: throw NotFoundException("Rule '$key' not found in '$rulesetSlug'")
    }

    /** The rule as it was in a past release; 404 when the release does not exist or did not contain it. */
    @Transactional(readOnly = true)
    fun get(
        rulesetSlug: String,
        key: String,
        release: Int,
    ): Rule {
        val ruleset = rulesets.get(rulesetSlug)
        return repository.findAt(ruleset.id, key, releases.get(ruleset, release))
            ?: throw NotFoundException("Rule '$key' not found in release $release of '$rulesetSlug'")
    }
}
