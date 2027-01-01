package io.github.amianriouta.rulefinder.ruleset.service

import io.github.amianriouta.rulefinder.config.api.ConflictException
import io.github.amianriouta.rulefinder.config.api.InputPatterns
import io.github.amianriouta.rulefinder.config.api.InvalidRequestException
import io.github.amianriouta.rulefinder.config.api.NotFoundException
import io.github.amianriouta.rulefinder.ruleset.model.Ruleset
import io.github.amianriouta.rulefinder.ruleset.model.RulesetOverview
import io.github.amianriouta.rulefinder.ruleset.model.SLUG_PATTERN
import io.github.amianriouta.rulefinder.ruleset.repository.RulesetRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class RulesetService(
    private val repository: RulesetRepository,
) {
    @Transactional(readOnly = true)
    fun list(): List<Ruleset> = repository.findAll()

    @Transactional(readOnly = true)
    fun get(slug: String): Ruleset = repository.findBySlug(slug) ?: throw NotFoundException("Ruleset '$slug' not found")

    @Transactional(readOnly = true)
    fun overview(): List<RulesetOverview> = repository.overview()

    @Transactional(readOnly = true)
    fun overview(slug: String): RulesetOverview = repository.overview(slug) ?: throw NotFoundException("Ruleset '$slug' not found")

    /** The languages rules can be searched in: PostgreSQL's text search configurations. */
    @Transactional(readOnly = true)
    fun languages(): List<String> = repository.textSearchConfigs()

    /** The language decides how rules are searched, so it cannot change once the ruleset has imports. */
    @Transactional
    fun changeLanguage(
        slug: String,
        defaultLang: String,
    ): Ruleset {
        val ruleset = get(slug)
        if (!repository.isTextSearchConfig(defaultLang)) throw InvalidRequestException("Unknown text search language '$defaultLang'")
        if (!repository.changeLanguage(ruleset.id, defaultLang)) {
            throw ConflictException("The language of '$slug' cannot change: the ruleset has imports")
        }
        return get(slug)
    }

    @Transactional
    fun create(
        slug: String,
        name: String,
        defaultLang: String,
    ): Ruleset {
        if (slug.length > 64 || !slug.matches(Regex(SLUG_PATTERN))) {
            throw InvalidRequestException(
                "The slug must be lowercase letters and digits separated by single hyphens, at most 64 characters",
            )
        }
        if (name.isBlank() || name.length > 200 || !InputPatterns.isSingleLine(name)) {
            throw InvalidRequestException("The name must be a single line of 1 to 200 characters")
        }
        if (!repository.isTextSearchConfig(defaultLang)) {
            throw InvalidRequestException("Unknown text search language '$defaultLang'")
        }
        if (repository.existsBySlug(slug)) throw ConflictException("Ruleset '$slug' already exists")
        return repository.insert(slug, name.trim(), defaultLang)
    }
}
