package io.github.amianriouta.rulefinder

import io.github.amianriouta.rulefinder.fixtures.FictionalRulebook
import org.assertj.core.api.Assertions.assertThat
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.core.io.ClassPathResource
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpSession
import org.springframework.mock.web.MockMultipartFile
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.util.concurrent.atomic.AtomicInteger

/**
 * Base for tests against the whole application and a pgvector container. All subclasses share one Spring
 * context and one database, so each test works in rulesets of its own.
 *
 * Settings are given like the environment variables of a deployment, so they go through application.yml:
 * a property name that does not match its @ConfigurationProperties prefix fails the tests.
 */
@SpringBootTest(
    properties = [
        "RULEFINDER_READER_KEYS=$TEST_READER_KEY",
        "RULEFINDER_ADMIN_KEYS=$TEST_ADMIN_KEY",
        "RULEFINDER_PROFILE_DIRS=examples/profiles",
        // Fake models instead of Ollama, and no background backfill: tests trigger it themselves.
        "spring.ai.model.embedding=none",
        "spring.ai.model.chat=none",
        "rulefinder.ai.embedding.backfill-enabled=false",
        "rulefinder.ai.embedding.query-timeout=1s",
        // Many questions are asked across tests; AskLimitsIT checks the limit itself.
        "RULEFINDER_ASK_REQUESTS_PER_MINUTE=10000",
    ],
)
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, FakeAiConfiguration::class)
abstract class IntegrationTest {
    @Autowired
    protected lateinit var mvc: MockMvc

    /** Signs in to the admin interface and returns the session. */
    protected fun adminSession(address: String = "127.0.0.1"): MockHttpSession {
        val result =
            mvc
                .post("/admin/login") {
                    with(csrf())
                    with(from(address))
                    param("username", TEST_ADMIN_USERNAME)
                    param("password", TEST_ADMIN_PASSWORD)
                }.andExpect {
                    status { is3xxRedirection() }
                    redirectedUrl("/admin")
                }.andReturn()
        return result.request.session as MockHttpSession
    }

    @Autowired
    protected lateinit var json: JsonMapper

    protected fun bearer(key: String) = "Bearer $key"

    /** Sets the client address of a request. */
    protected fun from(address: String) =
        RequestPostProcessor { request ->
            request.remoteAddr = address
            request
        }

    protected fun JsonNode.items(): List<JsonNode> = (0 until size()).map { get(it) }

    protected fun ResultActionsDsl.body(): JsonNode = json.readTree(andReturn().response.contentAsString)

    /** Creates a ruleset with a unique slug and returns the slug. */
    protected fun newRuleset(prefix: String = "game"): String {
        val slug = "$prefix-${counter.incrementAndGet()}-${System.nanoTime() % 100000}"
        mvc
            .post("/api/v1/admin/rulesets") {
                header(HttpHeaders.AUTHORIZATION, bearer(TEST_ADMIN_KEY))
                contentType = MediaType.APPLICATION_JSON
                content = """{"slug":"$slug","name":"Test $slug"}"""
            }.andExpect { status { isCreated() } }
        return slug
    }

    protected fun upload(
        slug: String,
        profile: String,
        title: String,
        vararg files: MockMultipartFile,
        version: String? = null,
        scope: String? = null,
        key: String = TEST_ADMIN_KEY,
    ): ResultActionsDsl =
        mvc.multipart("/api/v1/admin/rulesets/$slug/imports") {
            files.forEach { file(it) }
            param("profile", profile)
            param("title", title)
            version?.let { param("version", it) }
            scope?.let { param("scope", it) }
            param("publishedOn", "2026-06-01")
            header(HttpHeaders.AUTHORIZATION, bearer(key))
        }

    protected fun rulebook(version: Int) =
        MockMultipartFile("file", "rulebook-v$version.pdf", "application/pdf", FictionalRulebook.edition(version))

    protected fun csv(
        part: String,
        fixture: String,
    ) = MockMultipartFile(part, fixture, "text/csv", ClassPathResource("fixtures/lumen-orchard/$fixture").contentAsByteArray)

    /** Uploads an edition of the fictional rulebook and returns the import id. */
    protected fun importRulebook(
        slug: String,
        version: Int,
    ): Long = upload(slug, "lumen-orchard-rulebook", "Lumen Orchard Rulebook", rulebook(version), version = "v$version").parsed()

    /**
     * Expects an upload to be accepted (202, PARSING), waits until the background parsing is over, and
     * returns the import id. The import is then DRAFT or FAILED.
     */
    protected fun ResultActionsDsl.parsed(): Long {
        val accepted =
            andExpect {
                status { isAccepted() }
                header { exists(HttpHeaders.LOCATION) }
            }.body()
        assertThat(accepted["status"].asString()).isIn("PARSING", "DRAFT", "FAILED")
        val id = accepted["id"].asLong()
        awaitParsed(id)
        return id
    }

    /** Polls the import until it is no longer PARSING, and returns its details. */
    protected fun awaitParsed(id: Long): JsonNode {
        val deadline =
            System.nanoTime() +
                java.time.Duration
                    .ofSeconds(30)
                    .toNanos()
        while (true) {
            val details = importDetails(id)
            if (details["status"].asString() != "PARSING") return details
            check(System.nanoTime() < deadline) { "Import $id is still PARSING" }
            Thread.sleep(20)
        }
    }

    protected fun publish(id: Long): ResultActionsDsl = mvc.post("/api/v1/admin/imports/$id/publish") { asAdmin() }

    protected fun reject(id: Long): ResultActionsDsl = mvc.post("/api/v1/admin/imports/$id/reject") { asAdmin() }

    protected fun importDetails(id: Long): JsonNode = mvc.get("/api/v1/admin/imports/$id") { asAdmin() }.body()

    protected fun diff(id: Long): JsonNode = mvc.get("/api/v1/admin/imports/$id/diff") { asAdmin() }.body()

    protected fun rule(
        slug: String,
        key: String,
    ): ResultActionsDsl = mvc.get("/api/v1/rulesets/$slug/rules/$key") { header(HttpHeaders.AUTHORIZATION, bearer(TEST_READER_KEY)) }

    protected fun putOverride(
        slug: String,
        key: String,
        body: String,
    ): ResultActionsDsl =
        mvc.put("/api/v1/admin/rulesets/$slug/overrides/$key") {
            header(HttpHeaders.AUTHORIZATION, bearer(TEST_ADMIN_KEY))
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(mapOf("body" to body, "reason" to "Clarified by the designers"))
        }

    protected fun deleteOverride(
        slug: String,
        key: String,
    ): ResultActionsDsl =
        mvc.delete("/api/v1/admin/rulesets/$slug/overrides/$key") {
            header(HttpHeaders.AUTHORIZATION, bearer(TEST_ADMIN_KEY))
        }

    protected fun MockHttpServletRequestDsl.asAdmin() = header(HttpHeaders.AUTHORIZATION, bearer(TEST_ADMIN_KEY))

    companion object {
        private val counter = AtomicInteger()

        /** The admin account of the web interface: only a hash of the password is configured, as in production. */
        @JvmStatic
        @DynamicPropertySource
        fun adminAccount(registry: DynamicPropertyRegistry) {
            registry.add("RULEFINDER_ADMIN_UI_USERNAME") { TEST_ADMIN_USERNAME }
            registry.add("RULEFINDER_ADMIN_UI_PASSWORD_HASH") { adminPasswordHash }
        }

        private val adminPasswordHash: String by lazy { BCryptPasswordEncoder(4).encode(TEST_ADMIN_PASSWORD)!! }
    }
}
