package io.github.amianriouta.rulefinder.config.security

import io.github.amianriouta.rulefinder.IntegrationTest
import io.github.amianriouta.rulefinder.TEST_ADMIN_KEY
import io.github.amianriouta.rulefinder.TEST_READER_KEY
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post

class AccessControlIT : IntegrationTest() {
    private val suffix = System.nanoTime() % 100000

    private val newRuleset = """{"slug":"access-test-$suffix","name":"Access test"}"""

    @Test
    fun `health check is public`() {
        mvc.get("/actuator/health").andExpect { status { isOk() } }
    }

    @Test
    fun `requests without a key are rejected with a problem detail`() {
        mvc.get("/api/v1/rulesets").andExpect {
            status { isUnauthorized() }
            content { contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON) }
            header { string(HttpHeaders.WWW_AUTHENTICATE, "Bearer") }
        }
    }

    @Test
    fun `an unknown key is rejected`() {
        mvc
            .get("/api/v1/rulesets") { header(HttpHeaders.AUTHORIZATION, bearer("x".repeat(40))) }
            .andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `OpenAPI documentation requires a key`() {
        mvc.get("/v3/api-docs").andExpect { status { isUnauthorized() } }
        mvc
            .get("/v3/api-docs") { header(HttpHeaders.AUTHORIZATION, bearer(TEST_READER_KEY)) }
            .andExpect { status { isOk() } }
    }

    @Test
    fun `a reader can read but not administer`() {
        mvc
            .get("/api/v1/rulesets") { header(HttpHeaders.AUTHORIZATION, bearer(TEST_READER_KEY)) }
            .andExpect { status { isOk() } }
        mvc
            .post("/api/v1/admin/rulesets") {
                header(HttpHeaders.AUTHORIZATION, bearer(TEST_READER_KEY))
                contentType = MediaType.APPLICATION_JSON
                content = newRuleset
            }.andExpect {
                status { isForbidden() }
                content { contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON) }
            }
    }

    @Test
    fun `an admin can administer and read`() {
        mvc
            .post("/api/v1/admin/rulesets") {
                header(HttpHeaders.AUTHORIZATION, bearer(TEST_ADMIN_KEY))
                contentType = MediaType.APPLICATION_JSON
                content = newRuleset
            }.andExpect {
                status { isCreated() }
                jsonPath("$.slug") { value("access-test-$suffix") }
            }
        mvc
            .get("/api/v1/rulesets") { header(HttpHeaders.AUTHORIZATION, bearer(TEST_ADMIN_KEY)) }
            .andExpect { jsonPath("$[?(@.slug == 'access-test-$suffix')]") { exists() } }
        mvc
            .post("/api/v1/admin/rulesets") {
                header(HttpHeaders.AUTHORIZATION, bearer(TEST_ADMIN_KEY))
                contentType = MediaType.APPLICATION_JSON
                content = newRuleset
            }.andExpect { status { isConflict() } }
    }

    @Test
    fun `invalid input is reported as a problem detail`() {
        mvc
            .post("/api/v1/admin/rulesets") {
                header(HttpHeaders.AUTHORIZATION, bearer(TEST_ADMIN_KEY))
                contentType = MediaType.APPLICATION_JSON
                content = """{"slug":"Not A Slug","name":"x"}"""
            }.andExpect {
                status { isBadRequest() }
                content { contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON) }
            }
        mvc
            .post("/api/v1/admin/rulesets") {
                header(HttpHeaders.AUTHORIZATION, bearer(TEST_ADMIN_KEY))
                contentType = MediaType.APPLICATION_JSON
                content = """{"slug":"lang-test","name":"x","defaultLang":"klingonese"}"""
            }.andExpect { status { isBadRequest() } }
    }

    @Test
    fun `unmapped paths are denied`() {
        mvc
            .get("/actuator/env") { header(HttpHeaders.AUTHORIZATION, bearer(TEST_ADMIN_KEY)) }
            .andExpect { status { isForbidden() } }
    }
}
