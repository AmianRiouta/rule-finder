package io.github.amianriouta.rulefinder.config.db

import io.github.amianriouta.rulefinder.pgvectorImage
import liquibase.Scope
import liquibase.command.CommandScope
import liquibase.command.core.RollbackCountCommandStep
import liquibase.command.core.UpdateCommandStep
import liquibase.command.core.helpers.DbUrlConnectionArgumentsCommandStep
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection

/** Applies the whole changelog, rolls every changeset back, then applies it again. */
@Testcontainers
class MigrationIT {
    companion object {
        @Container
        @JvmStatic
        val postgres = PostgreSQLContainer(pgvectorImage)

        private const val CHANGELOG = "db/changelog/db.changelog-master.yaml"
        private val SCHEMA_OBJECTS =
            setOf(
                "ruleset",
                "source_document",
                "import_batch",
                "rule_version",
                "rule_reference",
                "rule_override",
                "import_warning",
                "rule_embedding",
                "current_rule",
            )
    }

    @Test
    fun `migrations apply, roll back completely and apply again`() {
        postgres.createConnection("").use { connection ->
            update(connection)
            assertThat(relations(connection)).containsAll(SCHEMA_OBJECTS)
            assertThat(routines(connection)).contains("batch_diff", "publish_batch")
            assertThat(extensions(connection)).contains("vector", "pg_trgm")
            val applied = count(connection, "SELECT count(*) FROM databasechangelog")

            rollback(connection, applied)
            assertThat(relations(connection)).doesNotContainAnyElementsOf(SCHEMA_OBJECTS)
            assertThat(routines(connection)).doesNotContain("batch_diff", "publish_batch")
            assertThat(extensions(connection)).doesNotContain("vector", "pg_trgm")
            assertThat(count(connection, "SELECT count(*) FROM databasechangelog")).isZero()

            update(connection)
            assertThat(relations(connection)).containsAll(SCHEMA_OBJECTS)
            assertThat(diffColumns(connection)).contains("old_attributes", "new_attributes")
        }
    }

    @Test
    fun `rolling back the additions restores the original diff and view`() {
        PostgreSQLContainer(pgvectorImage).use { fresh ->
            fresh.start()
            fresh.createConnection("").use { connection ->
                update(connection)
                val original = 4
                val applied = count(connection, "SELECT count(*) FROM databasechangelog")
                rollback(connection, applied - original)
                assertThat(diffColumns(connection)).doesNotContain("old_attributes").contains("old_body", "new_body")
                assertThat(columns(connection, "current_rule")).doesNotContain("effective_hash").contains("override_stale")
            }
        }
    }

    private fun run(
        connection: Connection,
        command: Array<String>,
        configure: CommandScope.() -> Unit,
    ) {
        val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
        Scope.child(Scope.Attr.resourceAccessor.name, ClassLoaderResourceAccessor()) {
            CommandScope(*command)
                .addArgumentValue(DbUrlConnectionArgumentsCommandStep.DATABASE_ARG, database)
                .addArgumentValue(UpdateCommandStep.CHANGELOG_FILE_ARG, CHANGELOG)
                .apply(configure)
                .execute()
        }
    }

    private fun update(connection: Connection) = run(connection, UpdateCommandStep.COMMAND_NAME) {}

    private fun rollback(
        connection: Connection,
        changesets: Int,
    ) = run(connection, RollbackCountCommandStep.COMMAND_NAME) {
        addArgumentValue(RollbackCountCommandStep.COUNT_ARG, changesets)
    }

    private fun strings(
        connection: Connection,
        sql: String,
    ): Set<String> =
        connection.createStatement().use { statement ->
            statement.executeQuery(sql).use { rs -> buildSet { while (rs.next()) add(rs.getString(1)) } }
        }

    private fun count(
        connection: Connection,
        sql: String,
    ): Int = connection.createStatement().use { s -> s.executeQuery(sql).use { rs -> rs.next().let { rs.getInt(1) } } }

    private fun relations(connection: Connection) =
        strings(connection, "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'")

    private fun routines(connection: Connection) =
        strings(connection, "SELECT routine_name FROM information_schema.routines WHERE routine_schema = 'public'")

    private fun extensions(connection: Connection) = strings(connection, "SELECT extname FROM pg_extension")

    private fun columns(
        connection: Connection,
        table: String,
    ) = strings(
        connection,
        "SELECT column_name FROM information_schema.columns WHERE table_schema = 'public' AND table_name = '$table'",
    )

    private fun diffColumns(connection: Connection) =
        strings(
            connection,
            """
            SELECT p.parameter_name FROM information_schema.parameters p
            JOIN information_schema.routines r ON r.specific_name = p.specific_name
            WHERE r.routine_name = 'batch_diff' AND p.parameter_mode = 'OUT'
            """.trimIndent(),
        )
}
