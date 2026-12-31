package io.github.amianriouta.rulefinder.codegen

import liquibase.Scope
import liquibase.command.CommandScope
import liquibase.command.core.UpdateCommandStep
import liquibase.command.core.helpers.DbUrlConnectionArgumentsCommandStep
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.DirectoryResourceAccessor
import org.jooq.codegen.GenerationTool
import org.jooq.meta.jaxb.Configuration
import org.jooq.meta.jaxb.Database
import org.jooq.meta.jaxb.ForcedType
import org.jooq.meta.jaxb.Generate
import org.jooq.meta.jaxb.Generator
import org.jooq.meta.jaxb.Target
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName
import java.io.File
import java.sql.Connection

private const val DB_PACKAGE = "io.github.amianriouta.rulefinder.config.db"

/**
 * Generates the jOOQ classes from the migrated schema: starts a temporary pgvector container,
 * applies the Liquibase changelog, then runs the Kotlin generator.
 *
 * Arguments: changelog directory, output directory, target package, Docker image.
 */
fun main(args: Array<String>) {
    require(args.size == 4) { "Usage: JooqCodegen <changelogDir> <outputDir> <package> <image>" }
    val (changelogDir, outputDir, packageName, image) = args
    val imageName = DockerImageName.parse(image).asCompatibleSubstituteFor("postgres")
    PostgreSQLContainer(imageName).use { postgres ->
        postgres.start()
        postgres.createConnection("").use { connection ->
            migrate(connection, File(changelogDir))
            generate(connection, outputDir, packageName, extensionObjects(connection))
        }
    }
}

private fun migrate(
    connection: Connection,
    changelogDir: File,
) {
    val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
    Scope.child(Scope.Attr.resourceAccessor.name, DirectoryResourceAccessor(changelogDir)) {
        CommandScope(*UpdateCommandStep.COMMAND_NAME)
            .addArgumentValue(DbUrlConnectionArgumentsCommandStep.DATABASE_ARG, database)
            .addArgumentValue(UpdateCommandStep.CHANGELOG_FILE_ARG, "db.changelog-master.yaml")
            .execute()
    }
}

/** Names of the functions, types and relations that belong to PostgreSQL extensions. */
private fun extensionObjects(connection: Connection): Set<String> {
    val sql =
        """
        SELECT p.proname FROM pg_depend d JOIN pg_proc p ON d.classid = 'pg_proc'::regclass AND d.objid = p.oid
        WHERE d.deptype = 'e'
        UNION
        SELECT t.typname FROM pg_depend d JOIN pg_type t ON d.classid = 'pg_type'::regclass AND d.objid = t.oid
        WHERE d.deptype = 'e'
        UNION
        SELECT c.relname FROM pg_depend d JOIN pg_class c ON d.classid = 'pg_class'::regclass AND d.objid = c.oid
        WHERE d.deptype = 'e'
        """.trimIndent()
    return connection.createStatement().use { statement ->
        statement.executeQuery(sql).use { rs ->
            buildSet { while (rs.next()) add(rs.getString(1)) }
        }
    }
}

private fun generate(
    connection: Connection,
    outputDir: String,
    packageName: String,
    extensionObjects: Set<String>,
) {
    val excluded = listOf("databasechangelog", "databasechangeloglock") + extensionObjects
    val configuration =
        Configuration().withGenerator(
            Generator()
                .withName("org.jooq.codegen.KotlinGenerator")
                .withDatabase(
                    Database()
                        .withName("org.jooq.meta.postgres.PostgresDatabase")
                        .withInputSchema("public")
                        .withIncludes(".*")
                        .withExcludes(excluded.sorted().joinToString("|") { "\\Q$it\\E" })
                        .withForcedTypes(
                            forcedType("regconfig", "kotlin.String", "RegconfigBinding"),
                            forcedType("tsvector", "kotlin.String", "TsvectorBinding"),
                            forcedType("vector", "kotlin.FloatArray", "VectorBinding"),
                        ),
                ).withGenerate(
                    Generate()
                        .withPojos(false)
                        .withDaos(false)
                        .withKotlinNotNullRecordAttributes(true)
                        .withGlobalSequenceReferences(false),
                ).withTarget(Target().withPackageName(packageName).withDirectory(outputDir)),
        )
    GenerationTool().apply { setConnection(connection) }.run(configuration)
}

private fun forcedType(
    sqlType: String,
    userType: String,
    binding: String,
): ForcedType =
    ForcedType()
        .withIncludeTypes(sqlType)
        .withUserType(userType)
        .withBinding("$DB_PACKAGE.$binding")
