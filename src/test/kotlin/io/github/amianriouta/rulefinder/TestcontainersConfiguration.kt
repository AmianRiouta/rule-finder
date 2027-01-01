package io.github.amianriouta.rulefinder

import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.context.annotation.Bean
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName

/** The pgvector image pinned in the version catalog, passed in by the Gradle test task. */
val pgvectorImage: DockerImageName =
    DockerImageName
        .parse(System.getProperty("rulefinder.test.image", "pgvector/pgvector:1.0.0-pg18"))
        .asCompatibleSubstituteFor("postgres")

@TestConfiguration(proxyBeanMethods = false)
class TestcontainersConfiguration {
    @Bean
    @ServiceConnection
    fun postgres(): PostgreSQLContainer = PostgreSQLContainer(pgvectorImage)
}

const val TEST_READER_KEY = "reader-key-for-tests-0123456789abcdef"
const val TEST_ADMIN_KEY = "admin-key-for-tests-0123456789abcdef"
const val TEST_ADMIN_USERNAME = "test-admin"

/** A fake password for the admin interface of the test server; its hash is computed when the tests start. */
const val TEST_ADMIN_PASSWORD = "password-for-tests-only"
