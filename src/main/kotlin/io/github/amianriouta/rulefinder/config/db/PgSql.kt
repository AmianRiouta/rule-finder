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
}
