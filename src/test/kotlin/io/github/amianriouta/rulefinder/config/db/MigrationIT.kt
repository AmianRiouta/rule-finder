package io.github.amianriouta.rulefinder.config.db

import io.github.amianriouta.rulefinder.pgvectorImage
import liquibase.Scope
import liquibase.command.CommandScope
import liquibase.command.core.RollbackCountCommandStep
import liquibase.command.core.UpdateCommandStep
import liquibase.command.core.UpdateCountCommandStep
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
                "ruleset_release",
                "rule_override_revision",
                "batch_activity",
            )

        /** Changesets applied before the releases. */
        private const val BEFORE_RELEASES = 9
    }

    @Test
    fun `migrations apply, roll back completely and apply again`() {
        postgres.createConnection("").use { connection ->
            update(connection)
            assertThat(relations(connection)).containsAll(SCHEMA_OBJECTS)
            assertThat(routines(connection)).contains("batch_diff", "publish_batch", "create_release", "release_rule")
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

    @Test
    fun `existing publications and overrides are backfilled as releases, and the rollback keeps the data`() {
        PostgreSQLContainer(pgvectorImage).use { fresh ->
            fresh.start()
            fresh.createConnection("").use { connection ->
                run(connection, UpdateCountCommandStep.COMMAND_NAME) { addArgumentValue(UpdateCountCommandStep.COUNT_ARG, BEFORE_RELEASES) }
                assertThat(count(connection, "SELECT count(*) FROM databasechangelog")).isEqualTo(BEFORE_RELEASES)
                execute(connection, EXISTING_DATA)

                update(connection)
                // Ruleset 1: edition 1 (superseded), an override edited later, edition 2. Drafts and rejected imports are skipped.
                assertThat(releases(connection, 1)).containsExactly(
                    "1 PUBLICATION 1 null 2026-03-01T10:00Z",
                    "2 OVERRIDE_CREATED null core.1 2026-04-01T10:00Z",
                    "3 PUBLICATION 2 null 2026-05-01T10:00Z",
                )
                assertThat(releases(connection, 2)).containsExactly("1 PUBLICATION 5 null 2026-02-01T10:00Z")
                assertThat(
                    strings(connection, "SELECT body FROM release_rule(1, 1) WHERE rule_key = 'core.1'"),
                ).containsExactly("Old text.")
                assertThat(
                    strings(connection, "SELECT body FROM release_rule(1, 2) WHERE rule_key = 'core.1'"),
                ).containsExactly("Corrected.")
                assertThat(strings(connection, "SELECT rule_key FROM release_rule(1, 2)")).containsExactlyInAnyOrder("core.1", "core.2")
                assertThat(strings(connection, "SELECT rule_key || ':' || body FROM release_rule(1, 3)"))
                    .containsExactlyInAnyOrder("core.1:Corrected.", "core.3:Third.")
                assertThat(
                    strings(
                        connection,
                        "SELECT batch_id || ':' || first_release || ':' || coalesce(last_release::text, '-') FROM batch_activity",
                    ),
                ).containsExactlyInAnyOrder("1:1:2", "2:3:-", "5:1:-")

                // The new procedure numbers the next publication after the backfilled releases.
                execute(connection, "CALL publish_batch(4)")
                assertThat(releases(connection, 1).last()).startsWith("4 PUBLICATION 4 null")

                // Rolling back removes the releases, restores the original procedure and keeps every import and rule.
                rollback(connection, count(connection, "SELECT count(*) FROM databasechangelog") - BEFORE_RELEASES)
                assertThat(relations(connection)).doesNotContain("ruleset_release", "rule_override_revision", "batch_activity")
                assertThat(routines(connection)).doesNotContain("create_release", "release_rule", "rule_timeline")
                assertThat(strings(connection, "SELECT pg_get_functiondef('publish_batch'::regproc)").single())
                    .doesNotContain("create_release")
                    .contains("published_at = now()")
                assertThat(count(connection, "SELECT count(*) FROM rule_version")).isEqualTo(6)
                assertThat(count(connection, "SELECT count(*) FROM import_batch WHERE status = 'PUBLISHED'")).isEqualTo(2)
                assertThat(count(connection, "SELECT count(*) FROM rule_override")).isEqualTo(1)

                // Applying it again backfills the same history, with the later publication in its place.
                update(connection)
                assertThat(releases(connection, 1).map { it.substringBeforeLast(' ') }).containsExactly(
                    "1 PUBLICATION 1 null",
                    "2 OVERRIDE_CREATED null core.1",
                    "3 PUBLICATION 2 null",
                    "4 PUBLICATION 4 null",
                )
            }
        }
    }

    @Test
    fun `rolling back the background imports removes the imports the previous schema cannot hold`() {
        PostgreSQLContainer(pgvectorImage).use { fresh ->
            fresh.start()
            fresh.createConnection("").use { connection ->
                update(connection)
                execute(
                    connection,
                    """
                    INSERT INTO ruleset (slug, name) VALUES ('orchard', 'Lumen Orchard');
                    INSERT INTO source_document (ruleset_id, scope, title, sha256) VALUES
                        (1, 'core', 'Parsing', repeat('a', 64)), (1, 'core', 'Failed', repeat('b', 64)), (1, 'core', 'Draft', repeat('c', 64));
                    INSERT INTO import_batch (document_id, ruleset_id, scope, status, progress, failure_code, failure_reason) VALUES
                        (1, 1, 'core', 'PARSING', 40, NULL, NULL),
                        (2, 1, 'core', 'FAILED', NULL, 'NO_RULES', 'No rule found'),
                        (3, 1, 'core', 'DRAFT', 100, NULL, NULL);
                    INSERT INTO rule_version (batch_id, rule_key, section, title, body, position, lang)
                        VALUES (3, 'core.1', 'Setup', 'First', 'Text.', 1, 'english');
                    """.trimIndent(),
                )
                // A FAILED import needs its reason, and only FAILED ones have one.
                assertThat(
                    runCatching { execute(connection, "UPDATE import_batch SET failure_code = NULL WHERE id = 2") }.isFailure,
                ).isTrue()
                connection.rollback()

                rollback(connection, 1)
                assertThat(strings(connection, "SELECT status FROM import_batch")).containsExactly("DRAFT")
                assertThat(strings(connection, "SELECT title FROM source_document")).containsExactly("Draft")
                assertThat(columns(connection, "import_batch")).doesNotContain("progress", "failure_code", "failure_reason")
                assertThat(runCatching { execute(connection, "UPDATE import_batch SET status = 'FAILED'") }.isFailure).isTrue()
                connection.rollback()

                update(connection)
                assertThat(columns(connection, "import_batch")).contains("progress", "failure_code", "failure_reason")
            }
        }
    }

    private fun releases(
        connection: Connection,
        ruleset: Long,
    ) = connection.createStatement().use { statement ->
        statement
            .executeQuery(
                "SELECT number, cause, batch_id, rule_key, created_at AT TIME ZONE 'UTC' FROM ruleset_release " +
                    "WHERE ruleset_id = $ruleset ORDER BY number",
            ).use { rs ->
                buildList {
                    while (rs.next()) {
                        val at = rs.getTimestamp(5).toLocalDateTime().toString() + "Z"
                        add("${rs.getInt(1)} ${rs.getString(2)} ${rs.getObject(3)} ${rs.getString(4)} $at")
                    }
                }
            }
    }

    private fun execute(
        connection: Connection,
        sql: String,
    ) {
        connection.createStatement().use { it.execute(sql) }
        // Liquibase leaves auto-commit off, and would roll back what is left uncommitted.
        if (!connection.autoCommit) connection.commit()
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

/** Data written by the previous version: two rulesets, superseded, published, rejected and draft imports, one override. */
private val EXISTING_DATA =
    """
    INSERT INTO ruleset (slug, name) VALUES ('orchard', 'Lumen Orchard'), ('orchard-solo', 'Lumen Orchard Solo');
    INSERT INTO source_document (ruleset_id, scope, title, version, published_on, sha256) VALUES
        (1, 'core', 'Rulebook', 'v1', '2026-01-15', repeat('a', 64)),
        (1, 'core', 'Rulebook', 'v2', '2026-04-15', repeat('b', 64)),
        (1, 'core', 'Rulebook', 'v3', '2026-06-15', repeat('c', 64)),
        (1, 'core', 'Rulebook', 'v4', '2026-07-15', repeat('d', 64)),
        (2, 'core', 'Solo Rules', 'v1', '2026-01-20', repeat('e', 64));
    INSERT INTO import_batch (document_id, ruleset_id, scope, status, created_at, published_at) VALUES
        (1, 1, 'core', 'SUPERSEDED', '2026-03-01 09:00Z', '2026-03-01 10:00Z'),
        (2, 1, 'core', 'PUBLISHED', '2026-05-01 09:00Z', '2026-05-01 10:00Z'),
        (3, 1, 'core', 'REJECTED', '2026-06-01 09:00Z', NULL),
        (4, 1, 'core', 'DRAFT', '2026-07-01 09:00Z', NULL),
        (5, 2, 'core', 'PUBLISHED', '2026-02-01 09:00Z', '2026-02-01 10:00Z');
    INSERT INTO rule_version (batch_id, rule_key, section, title, body, position, lang) VALUES
        (1, 'core.1', 'Setup', 'First', 'Old text.', 1, 'english'),
        (1, 'core.2', 'Setup', 'Second', 'Second.', 2, 'english'),
        (2, 'core.1', 'Setup', 'First', 'New text.', 1, 'english'),
        (2, 'core.3', 'Setup', 'Third', 'Third.', 2, 'english'),
        (4, 'core.1', 'Setup', 'First', 'Draft text.', 1, 'english'),
        (5, 'solo.1', 'Solo', 'Alone', 'Play alone.', 1, 'english');
    INSERT INTO rule_override (ruleset_id, rule_key, body, reason, base_hash, updated_at)
        VALUES (1, 'core.1', 'Corrected.', 'Clarified', md5('First' || E'\n' || 'Old text.'), '2026-04-01 10:00Z');
    """.trimIndent()
