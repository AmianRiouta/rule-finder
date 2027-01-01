package io.github.amianriouta.rulefinder.admin

import io.github.amianriouta.rulefinder.IntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.jupiter.api.BeforeEach
import org.springframework.http.HttpHeaders
import org.springframework.mock.web.MockHttpSession
import org.springframework.mock.web.MockMultipartFile
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post

/** Signs in before each test, and drives the admin pages like a browser without JavaScript. */
abstract class AdminPageTest : IntegrationTest() {
    protected lateinit var session: MockHttpSession

    @BeforeEach
    fun signIn() {
        session = adminSession("10.20.0.1")
    }

    protected fun html(
        path: String,
        language: String = "en",
    ): String =
        mvc
            .get(path) {
                session = this@AdminPageTest.session
                header(HttpHeaders.ACCEPT_LANGUAGE, language)
            }.andExpect { status { isOk() } }
            .andReturn()
            .response.contentAsString

    protected fun page(
        path: String,
        language: String = "en",
    ): Document = Jsoup.parse(html(path, language))

    protected fun submit(
        path: String,
        vararg params: Pair<String, String>,
    ): ResultActionsDsl =
        mvc.post(path) {
            session = this@AdminPageTest.session
            with(csrf())
            params.forEach { (name, value) -> param(name, value) }
        }

    /** Follows a redirect and returns the page, with its one-time message. */
    protected fun ResultActionsDsl.follow(): Document {
        val result = andExpect { status { is3xxRedirection() } }.andReturn()
        val html =
            mvc
                .get(result.response.redirectedUrl!!) {
                    session = this@AdminPageTest.session
                    flashAttrs = result.flashMap
                }.andReturn()
                .response.contentAsString
        return Jsoup.parse(html)
    }

    protected fun uploadPage(
        slug: String,
        profile: String,
        title: String,
        vararg files: MockMultipartFile,
        version: String? = null,
        scope: String? = null,
    ): ResultActionsDsl =
        mvc.multipart("/admin/rulesets/$slug/imports") {
            session = this@AdminPageTest.session
            with(csrf())
            files.forEach { file(it) }
            param("profile", profile)
            param("title", title)
            version?.let { param("version", it) }
            scope?.let { param("scope", it) }
            param("publishedOn", "2026-06-01")
        }

    /** Uploads through the page, waits for the parsing, and returns the import id. */
    protected fun uploaded(result: ResultActionsDsl): Long {
        val location =
            result
                .andExpect { status { is3xxRedirection() } }
                .andReturn()
                .response.redirectedUrl!!
        assertThat(location).matches("/admin/imports/\\d+")
        val id = location.substringAfterLast('/').toLong()
        awaitParsed(id)
        return id
    }

    protected fun uploadRulebook(
        slug: String,
        version: Int,
    ) = uploaded(uploadPage(slug, "lumen-orchard-rulebook", "Lumen Orchard Rulebook", rulebook(version), version = "v$version"))

    /** Publishes through the confirmation page, as a reviewer would. */
    protected fun publishPage(
        id: Long,
        confirmation: String? = null,
    ): ResultActionsDsl {
        val form = page("/admin/imports/$id/publish")
        val reviewed = form.selectFirst("input[name=reviewedRelease]")!!.attr("value")
        val params = listOfNotNull("reviewedRelease" to reviewed, confirmation?.let { "confirmation" to it })
        return submit("/admin/imports/$id/publish", *params.toTypedArray())
    }

    protected fun Document.flash() = selectFirst(".messages")?.text().orEmpty()
}
