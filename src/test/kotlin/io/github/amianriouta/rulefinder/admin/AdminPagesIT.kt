package io.github.amianriouta.rulefinder.admin

import io.github.amianriouta.rulefinder.IntegrationTest
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.IMPORT_BATCH
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULESET
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.SOURCE_DOCUMENT
import org.assertj.core.api.Assertions.assertThat
import org.jooq.DSLContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.mock.web.MockHttpSession
import org.springframework.mock.web.MockMultipartFile
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post

class AdminPagesIT : IntegrationTest() {
    @Autowired
    private lateinit var dsl: DSLContext

    private lateinit var session: MockHttpSession

    @BeforeEach
    fun signIn() {
        session = adminSession("10.20.0.1")
    }

    private fun html(
        path: String,
        language: String = "en",
    ): String =
        mvc
            .get(path) {
                session = this@AdminPagesIT.session
                header(HttpHeaders.ACCEPT_LANGUAGE, language)
            }.andExpect { status { isOk() } }
            .andReturn()
            .response.contentAsString

    private fun page(
        path: String,
        language: String = "en",
    ): Document = Jsoup.parse(html(path, language))

    private fun submit(
        path: String,
        vararg params: Pair<String, String>,
    ): ResultActionsDsl =
        mvc.post(path) {
            session = this@AdminPagesIT.session
            with(csrf())
            params.forEach { (name, value) -> param(name, value) }
        }

    /** Follows a redirect and returns the page, with its one-time message. */
    private fun ResultActionsDsl.follow(): Document {
        val result = andExpect { status { is3xxRedirection() } }.andReturn()
        val html =
            mvc
                .get(result.response.redirectedUrl!!) {
                    session = this@AdminPagesIT.session
                    flashAttrs = result.flashMap
                }.andReturn()
                .response.contentAsString
        return Jsoup.parse(html)
    }

    private fun uploadPage(
        slug: String,
        profile: String,
        title: String,
        vararg files: MockMultipartFile,
        version: String? = null,
        scope: String? = null,
    ): ResultActionsDsl =
        mvc.multipart("/admin/rulesets/$slug/imports") {
            session = this@AdminPagesIT.session
            with(csrf())
            files.forEach { file(it) }
            param("profile", profile)
            param("title", title)
            version?.let { param("version", it) }
            scope?.let { param("scope", it) }
            param("publishedOn", "2026-06-01")
        }

    /** Uploads through the page, waits for the parsing, and returns the import id. */
    private fun uploaded(result: ResultActionsDsl): Long {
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

    private fun uploadRulebook(
        slug: String,
        version: Int,
    ) = uploaded(uploadPage(slug, "lumen-orchard-rulebook", "Lumen Orchard Rulebook", rulebook(version), version = "v$version"))

    /** Publishes through the confirmation page, as a reviewer would. */
    private fun publishPage(
        id: Long,
        confirmation: String? = null,
    ): ResultActionsDsl {
        val form = page("/admin/imports/$id/publish")
        val reviewed = form.selectFirst("input[name=reviewedRelease]")!!.attr("value")
        val params = listOfNotNull("reviewedRelease" to reviewed, confirmation?.let { "confirmation" to it })
        return submit("/admin/imports/$id/publish", *params.toTypedArray())
    }

    private fun Document.flash() = selectFirst(".messages")?.text().orEmpty()

    @Test
    fun `a ruleset is created with its language, which can change only until its first import`() {
        val slug = "pages-${System.nanoTime() % 1_000_000}"
        val created = submit("/admin/rulesets", "slug" to slug, "name" to "Lumen Orchard", "defaultLang" to "english").follow()
        assertThat(created.flash()).contains("Ruleset $slug created.")
        assertThat(page("/admin/rulesets").select("td a").eachText()).contains("Lumen Orchard")

        val changed = submit("/admin/rulesets/$slug/language", "defaultLang" to "french").follow()
        assertThat(changed.flash()).contains("Content language changed to french.")
        assertThat(changed.selectFirst("section.facts strong")!!.text()).isEqualTo("french")

        uploaded(uploadPage(slug, "lumen-orchard-cards", "Cartes", csv("file", "cards-fr.csv"), csv("effects", "effects-v1.csv")))
        val locked = page("/admin/rulesets/$slug")
        assertThat(locked.select("select[name=defaultLang]")).isEmpty()
        assertThat(locked.text()).contains("It cannot change: the ruleset has imports.")
        val refused = submit("/admin/rulesets/$slug/language", "defaultLang" to "english").follow()
        assertThat(refused.flash()).contains("This cannot be done in the current state.")
        assertThat(refused.selectFirst("section.facts strong")!!.text()).isEqualTo("french")

        val invalid = submit("/admin/rulesets", "slug" to "Not A Slug", "name" to "X", "defaultLang" to "english").follow()
        assertThat(invalid.flash()).contains("Some information is missing or invalid.")
        assertThat(invalid.selectFirst("input[name=slug]")!!.attr("value")).isEqualTo("Not A Slug")
    }

    @Test
    fun `upload, parse, review and publish, then review the next edition`() {
        val slug = newRuleset()
        val form = page("/admin/rulesets/$slug/imports/new")
        assertThat(form.text()).contains("Rules will be searched in english")
        assertThat(form.select("select[name=profile] option").eachAttr("value")).contains("lumen-orchard-rulebook", "lumen-orchard-cards")
        val files = page("/admin/rulesets/$slug/imports/new/files?profile=lumen-orchard-cards")
        assertThat(files.select("input[type=file]").eachAttr("name")).containsExactly("file", "effects")

        val first = uploadRulebook(slug, 1)
        val status = mvc.get("/admin/imports/$first/status") { session = this@AdminPagesIT.session }.andReturn().response
        assertThat(status.getHeader("HX-Refresh")).isEqualTo("true")

        val review = html("/admin/imports/$first")
        assertThat(review.indexOf("Parsing warnings")).isPositive().isLessThan(review.indexOf("Changes"))
        val document = Jsoup.parse(review)
        assertThat(document.select(".counts .badge").eachText()).containsExactly("Added 8", "Changed 0", "Removed 0")
        assertThat(document.select("article.change")).hasSize(8)
        assertThat(
            document
                .select("article.change header")
                .eachText()
                .filter { "core.3.1" in it }
                .single(),
        ).contains("Page 2")
        assertThat(document.select(".warnings li").eachText()).anyMatch { it.startsWith("Very short rule core.3.3") }

        val confirmation = page("/admin/imports/$first/publish")
        assertThat(confirmation.text()).contains("8 added, 0 changed, 0 removed, in scope core.", "Publishing creates release 1.")
        val published = publishPage(first).follow()
        assertThat(published.flash()).contains("Published in release 1.")
        assertThat(published.select(".badge.status-published").text()).isEqualTo("Published")
        rule(slug, "core.2.1").andExpect { status { isOk() } }
        assertThat(page("/admin/rulesets/$slug").select("tbody tr").single().text()).contains("Published", "8", "1")

        // The next edition: a word diff of the changed rule, the removed and added ones, and filters.
        val second = uploadRulebook(slug, 2)
        val next = page("/admin/imports/$second")
        assertThat(next.select(".counts .badge").eachText()).containsExactly("Added 1", "Changed 1", "Removed 1")
        val changed = next.select("article.change-changed").single()
        assertThat(changed.select("del").text()).contains("most recently watered a plant")
        assertThat(changed.select("ins").text()).contains("youngest")
        assertThat(changed.selectFirst("p.text")!!.attr("lang")).isEqualTo("en")
        val removed = page("/admin/imports/$second?change=REMOVED").select("article.change")
        assertThat(removed.map { it.selectFirst("code")!!.text() }).containsExactly("core.3.3")
        val searched = page("/admin/imports/$second?q=solo").select("article.change")
        assertThat(searched.map { it.selectFirst("code")!!.text() }).containsExactly("core.3.4")
        assertThat(page("/admin/imports/$second").selectFirst("form.filters")!!.attr("hx-select")).isEqualTo("#changes")

        assertThat(page("/admin/imports/$second/publish").text()).contains("It replaces the 8 rules", "Publishing creates release 2.")
        assertThat(publishPage(second).follow().flash()).contains("Published in release 2.")
    }

    @Test
    fun `a draft can be rejected, and is then final`() {
        val slug = newRuleset()
        val id = uploadRulebook(slug, 1)
        assertThat(page("/admin/imports/$id/reject").text()).contains("The 8 rules of this draft will be discarded.")
        val rejected = submit("/admin/imports/$id/reject").follow()
        assertThat(rejected.flash()).contains("The import was rejected.")
        assertThat(rejected.select(".badge.status-rejected").text()).isEqualTo("Rejected")
        assertThat(rejected.select("section.review")).isEmpty()
        mvc.get("/admin/imports/$id/publish") { session = this@AdminPagesIT.session }.andExpect { status { isConflict() } }
        rule(slug, "core.1.1").andExpect { status { isNotFound() } }
    }

    @Test
    fun `removing more than a fifth of the published rules needs the ruleset identifier`() {
        val slug = newRuleset()
        val cards =
            uploaded(uploadPage(slug, "lumen-orchard-cards", "Cards", csv("file", "cards-v1.csv"), csv("effects", "effects-v1.csv")))
        publishPage(cards).follow()
        val oneCard =
            MockMultipartFile(
                "file",
                "cards.csv",
                "text/csv",
                "id;name;kind;cost;season;text;related\nrain-barrel;Rain Barrel;Tool;3;spring;Store up to three water tokens for later turns.;\n"
                    .toByteArray(),
            )
        val draft = uploaded(uploadPage(slug, "lumen-orchard-cards", "Cards", oneCard, csv("effects", "effects-v1.csv")))
        val confirmation = page("/admin/imports/$draft/publish")
        assertThat(confirmation.text()).contains("This removes 2 of the 3 published rules (67%).", "type the ruleset identifier: $slug")

        assertThat(publishPage(draft).follow().flash()).contains("type the ruleset identifier to confirm")
        assertThat(publishPage(draft, confirmation = "something else").follow().flash()).contains("type the ruleset identifier to confirm")
        assertThat(importDetails(draft)["status"].asString()).isEqualTo("DRAFT")
        assertThat(publishPage(draft, confirmation = slug).follow().flash()).contains("Published in release 2.")
    }

    @Test
    fun `a draft reviewed before another publication goes back to its review`() {
        val slug = newRuleset()
        publishPage(uploadRulebook(slug, 1)).follow()
        val draft = uploadRulebook(slug, 2)
        val reviewed = page("/admin/imports/$draft/publish").selectFirst("input[name=reviewedRelease]")!!.attr("value")

        val cards =
            uploaded(uploadPage(slug, "lumen-orchard-cards", "Cards", csv("file", "cards-v1.csv"), csv("effects", "effects-v1.csv")))
        publishPage(cards).follow()

        val back = submit("/admin/imports/$draft/publish", "reviewedRelease" to reviewed).follow()
        assertThat(back.flash()).contains("The ruleset was published again since your review")
        assertThat(back.text()).contains("The ruleset was published after this draft was uploaded.")
        assertThat(importDetails(draft)["status"].asString()).isEqualTo("DRAFT")
        assertThat(publishPage(draft).follow().flash()).contains("Published in release 3.")
    }

    @Test
    fun `parsing progress is polled, and a failure is explained in the interface language`() {
        val slug = newRuleset()
        val corrupt = MockMultipartFile("file", "broken.pdf", "application/pdf", "%PDF-1.7 not really a pdf".toByteArray())
        val failed = uploaded(uploadPage(slug, "lumen-orchard-rulebook", "Broken", corrupt))
        val english = page("/admin/imports/$failed")
        assertThat(
            english.selectFirst("#import-status .notice.error")!!.text(),
        ).contains("Parsing failed. The file could not be read with this profile.")
        assertThat(english.selectFirst("#import-status [lang=en]")!!.text()).isEqualTo("The file is not a readable PDF")
        assertThat(english.selectFirst("#import-status")!!.hasAttr("hx-trigger")).isFalse()
        val french = page("/admin/imports/$failed", language = "fr")
        assertThat(french.selectFirst("#import-status .notice.error")!!.text()).contains("L'analyse a échoué.", "n'a pas pu être lu")

        // An import still being parsed polls its status every second.
        val rulesetId =
            dsl
                .select(RULESET.ID)
                .from(RULESET)
                .where(RULESET.SLUG.eq(slug))
                .fetchSingle(RULESET.ID)!!
        val document =
            dsl
                .insertInto(SOURCE_DOCUMENT)
                .set(SOURCE_DOCUMENT.RULESET_ID, rulesetId)
                .set(SOURCE_DOCUMENT.SCOPE, "core")
                .set(SOURCE_DOCUMENT.TITLE, "Slow")
                .set(SOURCE_DOCUMENT.SHA256, "d".repeat(64))
                .returningResult(SOURCE_DOCUMENT.ID)
                .fetchSingle()
                .value1()!!
        val parsing =
            dsl
                .insertInto(IMPORT_BATCH)
                .set(IMPORT_BATCH.DOCUMENT_ID, document)
                .set(IMPORT_BATCH.RULESET_ID, rulesetId)
                .set(IMPORT_BATCH.SCOPE, "core")
                .set(IMPORT_BATCH.STATUS, "PARSING")
                .set(IMPORT_BATCH.PROGRESS, 40.toShort())
                .returningResult(IMPORT_BATCH.ID)
                .fetchSingle()
                .value1()!!
        val status = page("/admin/imports/$parsing").selectFirst("#import-status")!!
        assertThat(status.attr("hx-get")).isEqualTo("/admin/imports/$parsing/status")
        assertThat(status.attr("hx-trigger")).isEqualTo("every 1s")
        assertThat(status.selectFirst("progress")!!.attr("value")).isEqualTo("40")
        assertThat(status.text()).contains("Parsing: 40%")
        val fragment = mvc.get("/admin/imports/$parsing/status") { session = this@AdminPagesIT.session }.andReturn().response
        assertThat(fragment.getHeader("HX-Refresh")).isNull()
        assertThat(fragment.contentAsString).startsWith("<section id=\"import-status\"")
    }

    @Test
    fun `imported text is always displayed escaped, never as HTML`() {
        val slug = newRuleset()
        val hostile =
            MockMultipartFile(
                "file",
                "cards.csv",
                "text/csv",
                (
                    "id;name;kind;cost;season;text;related\n" +
                        "evil;<img src=x onerror=alert(1)>;<b>Kind</b>;1;x;\"&lt;script&gt;alert(2)&lt;/script&gt; and &lt;a href=javascript:alert(3)&gt;link&lt;/a&gt; as text.\";\n"
                ).toByteArray(),
            )
        val title = "<script>alert(4)</script> Edition"
        val id = uploaded(uploadPage(slug, "lumen-orchard-cards", title, hostile, csv("effects", "effects-v1.csv")))

        val review = html("/admin/imports/$id")
        val reviewPage = Jsoup.parse(review)
        assertThat(reviewPage.select("script").eachAttr("src")).allMatch { it.startsWith("/admin/assets/") }
        assertThat(reviewPage.select("img, a[href^=javascript]")).isEmpty()
        assertThat(review).doesNotContain("<img src=x", "<script>alert", "<a href=javascript")
        assertThat(reviewPage.select("article.change p.text").text()).contains("<script>alert(2)</script>")
        assertThat(reviewPage.select("dl.facts dd").first()!!.text()).contains(title)

        publishPage(id).follow()
        val rule = html("/admin/rulesets/$slug/rules/card.evil")
        assertThat(rule).doesNotContain("<script>alert", "<img src=x", "<a href=javascript")
        assertThat(Jsoup.parse(rule).selectFirst("p.text")!!.text()).contains("<script>alert(2)</script>")
    }

    @Test
    fun `overrides are edited from the rule page, which says that saving publishes at once`() {
        val slug = newRuleset()
        publishPage(uploadRulebook(slug, 1)).follow()
        val rule = page("/admin/rulesets/$slug/rules/core.1.2")
        assertThat(rule.text()).contains("Saving or deleting an override publishes at once", "This rule has no override.")
        assertThat(rule.selectFirst("p.text")!!.attr("lang")).isEqualTo("en")
        assertThat(rule.selectFirst("textarea[name=body]")!!.text()).contains("watered a plant")

        val correction = "The player who most recently planted a seed goes first."
        val saved = submit("/admin/rulesets/$slug/rules/core.1.2/override", "body" to correction, "reason" to "Clarified").follow()
        assertThat(saved.flash()).contains("Override saved. Current release: 2.")
        assertThat(saved.selectFirst("p.text")!!.text()).isEqualTo(correction)
        assertThat(saved.text()).contains("This text is an override.", "Reason: Clarified")
        assertThat(saved.selectFirst("p.text.source")!!.text()).contains("watered a plant")
        assertThat(saved.select(".stale")).isEmpty()

        // A new edition changes the corrected text: the override is highlighted as stale.
        publishPage(uploadRulebook(slug, 2)).follow()
        val stale = page("/admin/rulesets/$slug/rules/core.1.2")
        assertThat(stale.select(".panel.stale")).hasSize(1)
        assertThat(stale.selectFirst(".notice.stale")!!.text()).contains("The source text changed after this override was written.")
        assertThat(stale.selectFirst("p.text.source")!!.text()).contains("youngest player")

        val deleted = submit("/admin/rulesets/$slug/rules/core.1.2/override/delete").follow()
        assertThat(deleted.flash()).contains("Override deleted.")
        assertThat(deleted.selectFirst("p.text")!!.text()).contains("youngest player")
        // The lookup form of the ruleset page opens a rule by its key.
        mvc
            .get("/admin/rulesets/$slug/rules?key= core.1.2 ") { session = this@AdminPagesIT.session }
            .andExpect { redirectedUrl("/admin/rulesets/$slug/rules/core.1.2") }
    }

    @Test
    fun `rule text is marked with the ruleset language, whatever the interface language`() {
        val slug = "fr-${System.nanoTime() % 1_000_000}"
        submit("/admin/rulesets", "slug" to slug, "name" to "Verger", "defaultLang" to "french").follow()
        val id = uploaded(uploadPage(slug, "lumen-orchard-cards", "Cartes", csv("file", "cards-fr.csv"), csv("effects", "effects-v1.csv")))
        val review = page("/admin/imports/$id", language = "en")
        assertThat(review.selectFirst("html")!!.attr("lang")).isEqualTo("en")
        assertThat(review.select("article.change p.text").eachAttr("lang")).containsOnly("fr")
        publishPage(id).follow()
        val rule = page("/admin/rulesets/$slug/rules/card.poire-lumineuse", language = "en")
        assertThat(rule.selectFirst("h1")!!.attr("lang")).isEqualTo("fr")
        assertThat(rule.selectFirst("p.text")!!.attr("lang")).isEqualTo("fr")
    }

    @Test
    fun `the main pages render in English and in French`() {
        val slug = newRuleset()
        val published = uploadRulebook(slug, 1)
        publishPage(published).follow()
        val draft = uploadRulebook(slug, 2)
        val paths =
            listOf(
                "/admin/rulesets",
                "/admin/rulesets/$slug",
                "/admin/rulesets/$slug/imports/new",
                "/admin/imports/$published",
                "/admin/imports/$draft",
                "/admin/imports/$draft/publish",
                "/admin/imports/$draft/reject",
                "/admin/rulesets/$slug/rules/core.1.2",
            )
        paths.forEach { path ->
            listOf("en", "fr").forEach { language ->
                val html = html(path, language)
                assertThat(Jsoup.parse(html).selectFirst("html")!!.attr("lang")).describedAs("$path in $language").isEqualTo(language)
                assertThat(html).describedAs("missing message on $path in $language").doesNotContain("??")
            }
        }
        assertThat(
            page("/admin/imports/$draft", "fr").select(".counts .badge").eachText(),
        ).containsExactly("Ajoutée 1", "Modifiée 1", "Supprimée 1")
        assertThat(page("/admin/imports/$published", "fr").select("dl.facts dd").eachText()).anyMatch { it.contains("1 juin 2026") }
    }

    @Test
    fun `admin forms need the CSRF token, and errors are shown as pages`() {
        val slug = newRuleset()
        mvc
            .multipart("/admin/rulesets/$slug/imports") {
                session = this@AdminPagesIT.session
                file(rulebook(1))
                param("profile", "lumen-orchard-rulebook")
                param("title", "No token")
            }.andExpect { status { isForbidden() } }
        mvc
            .post("/admin/rulesets/$slug/rules/core.1.1/override") {
                session = this@AdminPagesIT.session
                param("body", "x")
                param("reason", "y")
            }.andExpect { status { isForbidden() } }

        val missing = mvc.get("/admin/imports/999999999") { session = this@AdminPagesIT.session }.andExpect { status { isNotFound() } }
        assertThat(Jsoup.parse(missing.andReturn().response.contentAsString).title()).isEqualTo("Something went wrong")
        mvc.get("/admin/rulesets/no-such-ruleset") { session = this@AdminPagesIT.session }.andExpect { status { isNotFound() } }

        val refused = uploadPage(slug, "lumen-orchard-rulebook", "", rulebook(1)).follow()
        assertThat(refused.flash()).contains("Some information is missing or invalid.")
    }
}
