package io.github.amianriouta.rulefinder.admin

import io.github.amianriouta.rulefinder.IntegrationTest
import jakarta.servlet.http.Cookie
import org.assertj.core.api.Assertions.assertThat
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post

class AdminLanguageIT : IntegrationTest() {
    private fun page(
        path: String,
        acceptLanguage: String? = null,
        cookie: String? = null,
        address: String = "10.9.0.1",
    ): Document {
        val session = adminSession(address)
        val html =
            mvc
                .get(path) {
                    this.session = session
                    acceptLanguage?.let { header(HttpHeaders.ACCEPT_LANGUAGE, it) }
                    cookie?.let { cookie(Cookie("RULEFINDER_ADMIN_LANG", it)) }
                }.andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString
        return Jsoup.parse(html)
    }

    @Test
    fun `pages follow the browser language, English by default`() {
        assertThat(page("/admin/rulesets").title()).isEqualTo("Rulesets")
        assertThat(page("/admin/rulesets").selectFirst("html")!!.attr("lang")).isEqualTo("en")

        val french = page("/admin/rulesets", acceptLanguage = "fr-FR,fr;q=0.9,en;q=0.5")
        assertThat(french.selectFirst("html")!!.attr("lang")).isEqualTo("fr")
        assertThat(french.selectFirst("button[name=lang][value=fr]")!!.hasAttr("disabled")).isTrue()
        assertThat(french.text()).contains("Se déconnecter", "Jeux de règles")

        // A language without a translation falls back to English.
        assertThat(page("/admin/rulesets", acceptLanguage = "de-DE").selectFirst("html")!!.attr("lang")).isEqualTo("en")
    }

    @Test
    fun `the login page is translated too`() {
        val english =
            Jsoup.parse(
                mvc
                    .get("/admin/login")
                    .andReturn()
                    .response.contentAsString,
            )
        assertThat(english.select("label").eachText()).containsExactly("Username", "Password")
        val french =
            Jsoup.parse(
                mvc
                    .get("/admin/login") { header(HttpHeaders.ACCEPT_LANGUAGE, "fr") }
                    .andReturn()
                    .response.contentAsString,
            )
        assertThat(french.select("label").eachText()).containsExactly("Nom d'utilisateur", "Mot de passe")
        assertThat(french.title()).isEqualTo("Connexion")
    }

    @Test
    fun `the language switch is kept in a cookie and wins over the browser`() {
        val switched =
            mvc
                .post("/admin/language") {
                    with(csrf())
                    param("lang", "fr")
                    param("redirect", "/admin/login")
                    header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                }.andExpect { redirectedUrl("/admin/login") }
                .andReturn()
                .response
        assertThat(switched.getCookie("RULEFINDER_ADMIN_LANG")!!.value).isEqualTo("fr")
        assertThat(page("/admin/rulesets", acceptLanguage = "en", cookie = "fr").selectFirst("html")!!.attr("lang")).isEqualTo("fr")
        assertThat(page("/admin/rulesets", acceptLanguage = "fr", cookie = "en").selectFirst("html")!!.attr("lang")).isEqualTo("en")

        // An unsupported language changes nothing.
        val ignored =
            mvc
                .post("/admin/language") {
                    with(csrf())
                    param("lang", "xx")
                }.andReturn()
                .response
        assertThat(ignored.getCookie("RULEFINDER_ADMIN_LANG")).isNull()
    }

    @Test
    fun `the interface language never changes what the API returns`() {
        val slug = newRuleset()
        val id = importRulebook(slug, 1)
        val english = importDetails(id)
        val french =
            json.readTree(
                mvc
                    .get("/api/v1/admin/imports/$id") {
                        asAdmin()
                        header(HttpHeaders.ACCEPT_LANGUAGE, "fr")
                        cookie(Cookie("RULEFINDER_ADMIN_LANG", "fr"))
                    }.andReturn()
                    .response.contentAsString,
            )
        assertThat(french).isEqualTo(english)
        // Times are in UTC.
        assertThat(english["createdAt"].asString()).endsWith("Z")
    }
}
