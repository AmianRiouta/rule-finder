package io.github.amianriouta.rulefinder.config.db

import org.jooq.Condition
import org.jooq.Field
import org.jooq.impl.DSL
import org.jooq.impl.SQLDataType

/**
 * PostgreSQL full-text and trigram expressions that jOOQ does not model. They are the only plain SQL
 * templates of the application: values always go in as bind variables, never into the SQL text.
 */
object PgSql {
    /** Parses free user input as a web-style query (`"quoted phrase"`, `or`, `-excluded`) in a text search language. */
    fun websearchQuery(
        lang: Field<String?>,
        query: String,
    ): Field<Any> = DSL.field("websearch_to_tsquery({0}, {1})", Any::class.java, lang, DSL.`val`(query))

    /**
     * The search vector of the effective text: the stored, indexed vector of the source, or one computed from the
     * override, weighted like the stored one (title A, body B).
     */
    fun effectiveSearchVector(
        overridden: Field<Boolean?>,
        lang: Field<String?>,
        title: Field<String?>,
        body: Field<String?>,
        storedVector: Field<String?>,
    ): Field<Any> =
        DSL.field(
            "CASE WHEN {0} THEN setweight(to_tsvector({1}, {2}), 'A') || setweight(to_tsvector({1}, {3}), 'B') ELSE {4} END",
            Any::class.java,
            overridden,
            lang,
            title,
            body,
            storedVector,
        )

    fun matches(
        vector: Field<Any>,
        query: Field<Any>,
    ): Condition = DSL.condition("{0} @@ {1}", vector, query)

    fun textRank(
        vector: Field<Any>,
        query: Field<Any>,
    ): Field<Double> = DSL.field("ts_rank_cd({0}, {1})", SQLDataType.DOUBLE, vector, query)

    /** How well the query matches a part of the text, from 0 to 1, tolerating typos (pg_trgm). */
    fun wordSimilarity(
        query: String,
        text: Field<String?>,
    ): Field<Double> = DSL.field("word_similarity({0}, {1})", SQLDataType.DOUBLE, DSL.`val`(query), text)

    /**
     * The text that is embedded for a rule: its title and effective body. Its hash is the same as
     * `current_rule.effective_hash`, so a draft can be embedded before it is published.
     */
    fun embeddingText(
        title: Field<String?>,
        body: Field<String?>,
    ): Field<String> = DSL.field("{0} || chr(10) || {1}", SQLDataType.CLOB, title, body)

    fun sha256Hex(text: Field<String>): Field<String> = DSL.field("encode(sha256(convert_to({0}, 'UTF8')), 'hex')", SQLDataType.CLOB, text)

    /** pgvector cosine distance, from 0 (same direction) to 2; the query vector is a bind value. */
    fun cosineDistance(
        column: Field<FloatArray?>,
        vector: FloatArray,
    ): Field<Double> = DSL.field("{0} <=> {1}", SQLDataType.DOUBLE, column, DSL.`val`(vector, column))
}
