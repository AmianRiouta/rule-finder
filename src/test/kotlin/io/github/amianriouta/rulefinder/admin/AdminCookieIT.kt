package io.github.amianriouta.rulefinder.admin

import io.github.amianriouta.rulefinder.FakeAiConfiguration
import io.github.amianriouta.rulefinder.TestcontainersConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Import
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

/** Cookie attributes are set by the servlet container: checked on a real server. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = [
        "spring.ai.model.embedding=none",
        "spring.ai.model.chat=none",
        "rulefinder.ai.embedding.backfill-enabled=false",
    ],
)
@Import(TestcontainersConfiguration::class, FakeAiConfiguration::class)
class AdminCookieIT {
    @LocalServerPort
    private var port = 0

    private val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()

    private fun cookies(response: HttpResponse<*>) = response.headers().allValues("Set-Cookie")

    @Test
    fun `the session cookie is HttpOnly, SameSite=Strict, Secure and limited to the admin pages`() {
        // The login page holds a CSRF token, kept in the session.
        val response =
            client.send(
                HttpRequest.newBuilder(URI("http://localhost:$port/admin/login")).build(),
                HttpResponse.BodyHandlers.ofString(),
            )
        assertThat(response.statusCode()).isEqualTo(200)
        val session = cookies(response).single { it.startsWith("RULEFINDER_ADMIN_SESSION=") }
        assertThat(session.split(";").map { it.trim().lowercase() })
            .contains("path=/admin", "httponly", "secure", "samesite=strict")
        assertThat(response.body()).doesNotContain(";jsessionid", "RULEFINDER_ADMIN_SESSION=")
    }

    @Test
    fun `the language cookie has the same protections`() {
        val page =
            client.send(
                HttpRequest.newBuilder(URI("http://localhost:$port/admin/login")).build(),
                HttpResponse.BodyHandlers.ofString(),
            )
        val session = cookies(page).single { it.startsWith("RULEFINDER_ADMIN_SESSION=") }.substringBefore(';')
        val token = Regex("name=\"_csrf\" content=\"([^\"]+)\"").find(page.body())!!.groupValues[1]
        val request =
            HttpRequest
                .newBuilder(URI("http://localhost:$port/admin/language"))
                .header("Cookie", session)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("lang=fr&_csrf=${java.net.URLEncoder.encode(token, Charsets.UTF_8)}"))
                .build()
        val response = client.send(request, HttpResponse.BodyHandlers.discarding())
        assertThat(response.statusCode()).isEqualTo(302)
        val language = cookies(response).single { it.startsWith("RULEFINDER_ADMIN_LANG=") }
        assertThat(language.split(";").map { it.trim().lowercase() })
            .contains("rulefinder_admin_lang=fr", "path=/admin", "httponly", "secure", "samesite=strict")
    }
}
