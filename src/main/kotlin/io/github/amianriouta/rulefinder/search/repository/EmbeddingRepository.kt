package io.github.amianriouta.rulefinder.search.repository

import io.github.amianriouta.rulefinder.config.db.PgSql
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.CURRENT_RULE
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.IMPORT_BATCH
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULE_EMBEDDING
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULE_OVERRIDE
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULE_VERSION
import io.github.amianriouta.rulefinder.search.model.EmbeddingText
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional

/** Vectors are stored by hash of the effective text and model, so unchanged text is never embedded twice. */
@Repository
class EmbeddingRepository(
    private val dsl: DSLContext,
) {
    private val embedding = RULE_EMBEDDING

    /** Dimension declared by the `vector(n)` column. */
    fun columnDimensions(): Int =
        dsl
            .select(DSL.field("atttypmod", Int::class.java))
            .from(DSL.table("pg_attribute"))
            .where(DSL.field("attrelid").eq(DSL.field("{0}::regclass", Any::class.java, DSL.inline(embedding.name))))
            .and(DSL.field("attname").eq(embedding.EMBEDDING.name))
            .fetchSingle()
            .value1()

    private fun missing(
        hash: Field<String?>,
        model: String,
    ) = DSL.notExists(DSL.selectOne().from(embedding).where(embedding.TEXT_HASH.eq(hash).and(embedding.MODEL.eq(model))))

    /** Texts of a draft, as they will read once published (with the ruleset's overrides), that have no vector yet. */
    fun missingForBatch(
        batchId: Long,
        model: String,
        limit: Int,
    ): List<EmbeddingText> {
        val text = PgSql.embeddingText(RULE_VERSION.TITLE, DSL.coalesce(RULE_OVERRIDE.BODY, RULE_VERSION.BODY))
        val hash = PgSql.sha256Hex(text).coerce(embedding.TEXT_HASH)
        return dsl
            .selectDistinct(hash, text)
            .from(RULE_VERSION)
            .join(IMPORT_BATCH)
            .on(IMPORT_BATCH.ID.eq(RULE_VERSION.BATCH_ID))
            .leftJoin(RULE_OVERRIDE)
            .on(RULE_OVERRIDE.RULESET_ID.eq(IMPORT_BATCH.RULESET_ID).and(RULE_OVERRIDE.RULE_KEY.eq(RULE_VERSION.RULE_KEY)))
            .where(RULE_VERSION.BATCH_ID.eq(batchId))
            .and(missing(hash, model))
            .limit(limit)
            .fetch { EmbeddingText(it.value1()!!, it.value2()) }
    }

    /** Published texts without a vector, in one ruleset or in all of them. */
    fun missingForPublished(
        model: String,
        limit: Int,
        rulesetId: Long? = null,
    ): List<EmbeddingText> {
        val rule = CURRENT_RULE
        val text = PgSql.embeddingText(rule.TITLE, rule.BODY)
        val hash = rule.EFFECTIVE_HASH
        return dsl
            .selectDistinct(hash, text)
            .from(rule)
            .where(if (rulesetId != null) rule.RULESET_ID.eq(rulesetId) else DSL.noCondition())
            .and(missing(hash, model))
            .limit(limit)
            .fetch { EmbeddingText(it.value1()!!, it.value2()) }
    }

    /** One short transaction per batch; a vector stored meanwhile by another call is kept. */
    @Transactional
    fun save(
        model: String,
        vectors: Map<String, FloatArray>,
    ) {
        if (vectors.isEmpty()) return
        vectors.entries
            .fold(dsl.insertInto(embedding, embedding.TEXT_HASH, embedding.MODEL, embedding.EMBEDDING)) { insert, (hash, vector) ->
                insert.values(hash, model, vector)
            }.onConflictDoNothing()
            .execute()
    }

    fun count(model: String): Int = dsl.fetchCount(embedding, embedding.MODEL.eq(model))

    /** Published keys closest to the query vector, among those at least `minSimilarity` similar (cosine). */
    fun nearest(
        rulesetId: Long,
        scope: String?,
        model: String,
        vector: FloatArray,
        minSimilarity: Double,
        limit: Int,
    ): List<String> {
        val rule = CURRENT_RULE
        val distance = PgSql.cosineDistance(embedding.EMBEDDING, vector)
        return dsl
            .select(rule.RULE_KEY)
            .from(rule)
            .join(embedding)
            .on(embedding.TEXT_HASH.eq(rule.EFFECTIVE_HASH).and(embedding.MODEL.eq(model)))
            .where(rule.RULESET_ID.eq(rulesetId))
            .and(if (scope != null) rule.SCOPE.eq(scope) else DSL.noCondition())
            .and(distance.le(1.0 - minSimilarity))
            .orderBy(distance, rule.POSITION)
            .limit(limit)
            .fetch(rule.RULE_KEY)
            .filterNotNull()
    }
}
