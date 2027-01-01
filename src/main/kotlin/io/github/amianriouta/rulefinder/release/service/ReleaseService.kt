package io.github.amianriouta.rulefinder.release.service

import io.github.amianriouta.rulefinder.config.api.NotFoundException
import io.github.amianriouta.rulefinder.config.api.Page
import io.github.amianriouta.rulefinder.config.api.Paging
import io.github.amianriouta.rulefinder.release.model.Release
import io.github.amianriouta.rulefinder.release.model.ReleaseRef
import io.github.amianriouta.rulefinder.release.model.RuleChange
import io.github.amianriouta.rulefinder.release.model.RuleVersion
import io.github.amianriouta.rulefinder.release.repository.ReleaseRepository
import io.github.amianriouta.rulefinder.ruleset.model.Ruleset
import io.github.amianriouta.rulefinder.ruleset.service.RulesetService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/** Each page is read in one snapshot of the database, so its items and total always agree. */
@Service
class ReleaseService(
    private val rulesets: RulesetService,
    private val repository: ReleaseRepository,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun list(
        rulesetSlug: String,
        paging: Paging,
    ): Page<Release> {
        val ruleset = rulesets.get(rulesetSlug)
        return Page.of(repository.list(ruleset.id, paging), paging, repository.count(ruleset.id))
    }

    /** The same message for every missing release: it never says whether a draft exists. */
    @Transactional(readOnly = true)
    fun get(
        ruleset: Ruleset,
        number: Int,
    ): ReleaseRef = repository.find(ruleset.id, number) ?: throw NotFoundException("Release $number not found in '${ruleset.slug}'")

    @Transactional(readOnly = true)
    fun latest(rulesetId: Long): ReleaseRef? = repository.latest(rulesetId)

    /** A release with its cause and source document; the same 404 as [get] when it does not exist. */
    @Transactional(readOnly = true)
    fun describe(
        rulesetSlug: String,
        number: Int,
    ): Release {
        val ruleset = rulesets.get(rulesetSlug)
        return repository.describe(ruleset.id, number) ?: throw NotFoundException("Release $number not found in '$rulesetSlug'")
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun changes(
        rulesetSlug: String,
        number: Int,
        paging: Paging,
    ): Page<RuleChange> {
        val ruleset = rulesets.get(rulesetSlug)
        val release = get(ruleset, number)
        val (items, total) = repository.changes(ruleset.id, release.number, paging)
        return Page.of(items, paging, total)
    }

    /** Works for removed rules too; 404 only for a key that was never published. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun history(
        rulesetSlug: String,
        key: String,
        paging: Paging,
    ): Page<RuleVersion> {
        val ruleset = rulesets.get(rulesetSlug)
        val notFound = NotFoundException("Rule '$key' not found in '$rulesetSlug'")
        val latest = repository.latest(ruleset.id) ?: throw notFound
        val (items, total) = repository.history(ruleset.id, key, latest.number, paging)
        if (total == 0L) throw notFound
        return Page.of(items, paging, total)
    }
}
