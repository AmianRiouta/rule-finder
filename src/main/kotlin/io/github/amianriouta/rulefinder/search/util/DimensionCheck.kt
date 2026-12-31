package io.github.amianriouta.rulefinder.search.util

/**
 * The configured dimension must match the database column and, when the model can be reached, the model
 * output. A mismatch would make every vector unusable, so it stops the application with a clear message.
 */
object DimensionCheck {
    /** @return a warning when the model could not be checked, null when everything matches. */
    fun verify(
        model: String,
        configured: Int,
        column: Int,
        probe: () -> Int,
    ): String? {
        check(configured == column) {
            "rulefinder.ai.embedding.dimensions is $configured but the rule_embedding.embedding column has $column " +
                "dimensions. Configure $column, or add a Liquibase changeset changing the column for model '$model'."
        }
        val produced =
            try {
                probe()
            } catch (e: RuntimeException) {
                return "Embedding model '$model' could not be reached to check its dimensions (${e.javaClass.simpleName}); " +
                    "search runs without vectors until it is available"
            }
        check(produced == configured) {
            "Embedding model '$model' produces $produced dimensions but rulefinder.ai.embedding.dimensions is $configured. " +
                "Use a model with $configured dimensions, or change the setting and the rule_embedding.embedding column."
        }
        return null
    }
}
