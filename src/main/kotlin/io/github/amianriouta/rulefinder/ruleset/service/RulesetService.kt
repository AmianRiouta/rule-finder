package io.github.amianriouta.rulefinder.ruleset.service

import io.github.amianriouta.rulefinder.config.api.ConflictException
import io.github.amianriouta.rulefinder.config.api.InvalidRequestException
import io.github.amianriouta.rulefinder.config.api.NotFoundException
import io.github.amianriouta.rulefinder.ruleset.model.Ruleset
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

    @Transactional
    fun create(
        slug: String,
        name: String,
        defaultLang: String,
    ): Ruleset {
        if (!repository.isTextSearchConfig(defaultLang)) {
            throw InvalidRequestException("Unknown text search language '$defaultLang'")
        }
        if (repository.existsBySlug(slug)) throw ConflictException("Ruleset '$slug' already exists")
        return repository.insert(slug, name.trim(), defaultLang)
    }
}
