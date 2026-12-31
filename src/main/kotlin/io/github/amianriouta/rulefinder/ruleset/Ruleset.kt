package io.github.amianriouta.rulefinder.ruleset

import io.github.amianriouta.rulefinder.api.ConflictException
import io.github.amianriouta.rulefinder.api.InvalidRequestException
import io.github.amianriouta.rulefinder.api.NotFoundException
import io.github.amianriouta.rulefinder.db.generated.tables.references.RULESET
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Repository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime

data class Ruleset(
    val id: Long,
    val slug: String,
    val name: String,
    val defaultLang: String,
    val createdAt: OffsetDateTime,
)

@Repository
class RulesetRepository(
    private val dsl: DSLContext,
) {
    fun findAll(): List<Ruleset> = dsl.selectFrom(RULESET).orderBy(RULESET.SLUG).fetch { it.toRuleset() }

    fun findBySlug(slug: String): Ruleset? = dsl.selectFrom(RULESET).where(RULESET.SLUG.eq(slug)).fetchOne { it.toRuleset() }

    fun existsBySlug(slug: String): Boolean = dsl.fetchExists(RULESET, RULESET.SLUG.eq(slug))

    /** A text search configuration installed in the database, such as `english` or `simple`. */
    fun isTextSearchConfig(name: String): Boolean = dsl.fetchExists(DSL.table("pg_ts_config"), DSL.field("cfgname").eq(name))

    fun insert(
        slug: String,
        name: String,
        defaultLang: String,
    ): Ruleset =
        dsl
            .insertInto(RULESET)
            .set(RULESET.SLUG, slug)
            .set(RULESET.NAME, name)
            .set(RULESET.DEFAULT_LANG, defaultLang)
            .returning()
            .fetchSingle { it.toRuleset() }

    private fun io.github.amianriouta.rulefinder.db.generated.tables.records.RulesetRecord.toRuleset() =
        Ruleset(id!!, slug, name, defaultLang!!, createdAt!!)
}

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

data class RulesetResponse(
    val slug: String,
    val name: String,
    val defaultLang: String,
)

data class CreateRulesetRequest(
    @field:NotBlank
    @field:Size(max = 64)
    @field:Pattern(regexp = SLUG_PATTERN)
    val slug: String,
    @field:NotBlank
    @field:Size(max = 200)
    val name: String,
    @field:Size(max = 64)
    @field:Pattern(regexp = "^[a-z_]+$")
    val defaultLang: String = "english",
)

const val SLUG_PATTERN = "^[a-z0-9]+(-[a-z0-9]+)*$"

private fun Ruleset.toResponse() = RulesetResponse(slug, name, defaultLang)

@RestController
@RequestMapping("/api/v1")
class RulesetController(
    private val service: RulesetService,
) {
    @GetMapping("/rulesets")
    fun list(): List<RulesetResponse> = service.list().map { it.toResponse() }

    @PostMapping("/admin/rulesets")
    @ResponseStatus(HttpStatus.CREATED)
    fun create(
        @Valid @RequestBody request: CreateRulesetRequest,
    ): RulesetResponse = service.create(request.slug, request.name, request.defaultLang).toResponse()
}
