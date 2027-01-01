package io.github.amianriouta.rulefinder.admin

import io.github.amianriouta.rulefinder.IntegrationTest
import io.github.amianriouta.rulefinder.TEST_ADMIN_KEY
import io.github.amianriouta.rulefinder.TEST_ADMIN_PASSWORD
import io.github.amianriouta.rulefinder.TEST_ADMIN_USERNAME
import io.github.amianriouta.rulefinder.TEST_READER_KEY
import org.assertj.core.api.Assertions.assertThat
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post

class AdminSecurityIT : IntegrationTest() {
    private fun signIn(
        password: String,
        address: String,
        username: String = TEST_ADMIN_USERNAME,
    ): ResultActionsDsl =
        mvc.post("/admin/login") {
            with(csrf())
            with(from(address))
            param("username", username)
            param("password", password)
        }

    @Test
    fun `only the health check, the login page and its assets are public`() {
        mvc.get("/actuator/health").andExpect { status { isOk() } }
        mvc.get("/admin/login").andExpect { status { isOk() } }
        mvc.get("/admin/assets/admin.css").andExpect { status { isOk() } }
        mvc.get("/admin/assets/admin.js").andExpect { status { isOk() } }
        mvc.get("/admin/assets/webjars/htmx.org/dist/htmx.min.js").andExpect { status { isOk() } }
        mvc.get("/admin/assets/icon.svg").andExpect { status { isOk() } }
        // Only htmx among the WebJars on the classpath, even for a signed-in admin.
        mvc.get("/admin/assets/webjars/swagger-ui/index.html").andExpect { status { is3xxRedirection() } }
        val session = adminSession("10.6.0.1")
        mvc.get("/admin/assets/webjars/swagger-ui/index.html") { this.session = session }.andExpect { status { isForbidden() } }

        mvc.get("/admin").andExpect {
            status { is3xxRedirection() }
            redirectedUrl("/admin/login")
        }
        mvc.get("/admin/anything").andExpect { status { is3xxRedirection() } }
        // An htmx request cannot follow a redirect to a page: it is told where to go instead.
        mvc.get("/admin") { header("HX-Request", "true") }.andExpect {
            status { isUnauthorized() }
            header { string("HX-Redirect", "/admin/login") }
        }
        mvc.get("/api/v1/rulesets").andExpect { status { isUnauthorized() } }
        mvc.get("/").andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `an API key does not open the admin interface, and an admin session does not open the API`() {
        listOf(TEST_ADMIN_KEY, TEST_READER_KEY).forEach { key ->
            mvc.get("/admin") { header(HttpHeaders.AUTHORIZATION, bearer(key)) }.andExpect {
                status { is3xxRedirection() }
                redirectedUrl("/admin/login")
            }
        }
        val session = adminSession("10.1.0.1")
        mvc.get("/admin/rulesets") { this.session = session }.andExpect { status { isOk() } }
        mvc.get("/api/v1/rulesets") { this.session = session }.andExpect { status { isUnauthorized() } }
        mvc
            .post("/api/v1/admin/rulesets") {
                this.session = session
                with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"slug":"from-session","name":"No"}"""
            }.andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `signing in needs the right password, and signing out ends the session`() {
        signIn("wrong-password", "10.2.0.1").andExpect { redirectedUrl("/admin/login?error") }
        val session = adminSession("10.2.0.2")
        val home = mvc.get("/admin/rulesets") { this.session = session }.andExpect { status { isOk() } }
        assertThat(home.andReturn().response.contentAsString).contains(TEST_ADMIN_USERNAME)

        mvc
            .post("/admin/logout") {
                this.session = session
                with(csrf())
            }.andExpect { redirectedUrl("/admin/login?logout") }
        mvc.get("/admin/rulesets") { this.session = session }.andExpect { status { is3xxRedirection() } }
    }

    @Test
    fun `state-changing requests need the CSRF token, in the form or in the htmx header`() {
        val session = adminSession("10.3.0.1")
        signInWithoutToken().andExpect { status { isForbidden() } }
        mvc
            .post("/admin/logout") { this.session = session }
            .andExpect { status { isForbidden() } }
        mvc
            .post("/admin/language") {
                this.session = session
                param("lang", "fr")
            }.andExpect { status { isForbidden() } }

        // The token the page gives to htmx, sent in the header like admin.js does.
        val page =
            Jsoup.parse(
                mvc
                    .get("/admin/rulesets") { this.session = session }
                    .andReturn()
                    .response.contentAsString,
            )
        val token = page.selectFirst("meta[name=_csrf]")!!.attr("content")
        val header = page.selectFirst("meta[name=_csrf_header]")!!.attr("content")
        mvc
            .post("/admin/language") {
                this.session = session
                header("HX-Request", "true")
                header(header, token)
                param("lang", "fr")
            }.andExpect { status { is3xxRedirection() } }
        mvc
            .post("/admin/language") {
                this.session = session
                header(header, "not-the-token")
                param("lang", "fr")
            }.andExpect { status { isForbidden() } }
    }

    private fun signInWithoutToken() =
        mvc.post("/admin/login") {
            param("username", TEST_ADMIN_USERNAME)
            param("password", TEST_ADMIN_PASSWORD)
        }

    @Test
    fun `too many failed sign-ins from one address lock it out, even with the right password`() {
        val address = "10.4.0.1"
        repeat(5) { signIn("wrong-$it", address, username = "someone-$it").andExpect { redirectedUrl("/admin/login?error") } }
        signIn(TEST_ADMIN_PASSWORD, address).andExpect { redirectedUrl("/admin/login?locked") }
        // Another address is not concerned.
        signIn(TEST_ADMIN_PASSWORD, "10.4.0.2").andExpect { redirectedUrl("/admin") }
    }

    @Test
    fun `too many failed sign-ins for one username lock it out, from any address`() {
        repeat(5) { signIn("wrong-$it", "10.5.0.$it", username = "targeted").andExpect { redirectedUrl("/admin/login?error") } }
        signIn("wrong", "10.5.1.1", username = "Targeted").andExpect { redirectedUrl("/admin/login?locked") }
        val page =
            mvc
                .get("/admin/login?locked")
                .andReturn()
                .response.contentAsString
        assertThat(page).contains("Too many failed attempts")
    }

    @Test
    fun `admin pages forbid scripts and styles from anywhere else`() {
        val response = mvc.get("/admin/login").andReturn().response
        assertThat(response.getHeader("Content-Security-Policy")).contains("script-src 'self'", "frame-ancestors 'none'")
        assertThat(response.getHeader("X-Frame-Options")).isEqualTo("DENY")
        assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff")
    }

    @Test
    fun `the language switch only goes back to admin pages`() {
        val outside = listOf("https://elsewhere.example/", "//elsewhere.example/", "/api/v1/rulesets", "/admin\\@elsewhere")
        (outside + "/admin/{missing}").forEach { target ->
            mvc
                .post("/admin/language") {
                    with(csrf())
                    param("lang", "fr")
                    param("redirect", target)
                }.andExpect { redirectedUrl("/admin") }
        }
        mvc
            .post("/admin/language") {
                with(csrf())
                param("lang", "fr")
                param("redirect", "/admin/login?error")
            }.andExpect { redirectedUrl("/admin/login?error") }
    }
}
