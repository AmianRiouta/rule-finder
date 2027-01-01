package io.github.amianriouta.rulefinder.admin

import org.assertj.core.api.Assertions.assertThat
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.get

class AdminHistoryIT : AdminPageTest() {
    private val correction = "The player who most recently planted a seed goes first."

    /**
     * Five releases: 1 edition 1; 2 an override of rule 1.2; 3 edition 2 (1.2 changed, 3.3 removed, 3.4
     * added); 4 the override deleted; 5 edition 3 (3.3 restored).
     */
    private fun history(): String {
        val slug = newRuleset()
        publishPage(uploadRulebook(slug, 1)).follow()
        submit("/admin/rulesets/$slug/rules/core.1.2/override", "body" to correction, "reason" to "Clarified").follow()
        publishPage(uploadRulebook(slug, 2)).follow()
        submit("/admin/rulesets/$slug/rules/core.1.2/override/delete").follow()
        publishPage(uploadRulebook(slug, 3)).follow()
        return slug
    }

    @Test
    fun `releases are listed newest first with their date, cause and source`() {
        val slug = history()
        val rows = page("/admin/rulesets/$slug/releases").select("tbody tr")
        assertThat(rows.map { it.selectFirst("td")!!.text() }).containsExactly("5", "4", "3", "2", "1")
        assertThat(rows.map { it.select("td")[2].text() })
            .containsExactly("Import published", "Override deleted", "Import published", "Override created", "Import published")
        assertThat(rows[4].select("td")[3].text()).contains("Lumen Orchard Rulebook", "v1", "core", "official date Jun 1, 2026")
        assertThat(rows[3].select("td")[3].text()).isEqualTo("core.1.2")
        assertThat(rows[0].select("td")[1].text()).endsWith("UTC")
        val page = page("/admin/rulesets/$slug/releases")
        assertThat(page.select("thead th").eachText()).contains("Date of the release (on this server)")
        assertThat(page.select("form")).allMatch { it.attr("method") == "post" && it.parents().`is`("header") }
    }

    @Test
    fun `a release page shows the rules it changed, with a word diff`() {
        val slug = history()
        val release = page("/admin/rulesets/$slug/releases/3")
        assertThat(release.selectFirst("h1")!!.text()).isEqualTo("Release 3")
        assertThat(release.select("dl.facts").text()).contains("Import published", "Lumen Orchard Rulebook", "v2", "Jun 1, 2026")
        // Rule 1.2 changed in the document, but its override kept its effective text: not a change here.
        assertThat(release.selectFirst("h2")!!.text()).isEqualTo("Rules changed compared with the previous release: 2")
        val changes = release.select("article.change").associateBy { it.selectFirst("code")!!.text() }
        assertThat(changes.keys).containsExactlyInAnyOrder("core.3.3", "core.3.4")
        assertThat(changes.getValue("core.3.3").selectFirst(".badge")!!.text()).isEqualTo("Removed")
        assertThat(changes.getValue("core.3.3").selectFirst("header a")!!.attr("href")).isEqualTo("/admin/rulesets/$slug/rules/core.3.3")

        val deleted = page("/admin/rulesets/$slug/releases/4").select("article.change").single()
        assertThat(deleted.select("del").text()).contains("most recently planted a seed")
        assertThat(deleted.select("ins").text()).contains("youngest")
        assertThat(page("/admin/rulesets/$slug/releases/2").select("dl.facts").text()).contains("Override created", "core.1.2")

        assertThat(release.select("nav.pager a").eachText()).containsExactly("Previous release", "Next release")
        mvc.get("/admin/rulesets/$slug/releases/6") { session = this@AdminHistoryIT.session }.andExpect { status { isNotFound() } }
        assertThat(release.select("form[method=post]")).allMatch { it.parents().`is`("header") }
    }

    @Test
    fun `the rule page lists past versions and compares any two of them`() {
        val slug = history()
        val rule = page("/admin/rulesets/$slug/rules/core.1.2")
        val versions = rule.select("li.version")
        // The override kept the same text from release 2 to 3, while the document changed below it.
        assertThat(rule.selectFirst("section.history h2")!!.text()).isEqualTo("Versions (3)")
        assertThat(versions.map { it.selectFirst("header a")!!.text() })
            .containsExactly("Releases 4 to 5", "Releases 2 to 3", "Release 1")
        assertThat(versions[0].select(".badge").eachText()).contains("Current")
        assertThat(versions[1].select(".badge").eachText()).contains("Override")
        assertThat(versions[1].selectFirst("p.text")!!.text()).isEqualTo(correction)
        assertThat(versions[2].selectFirst("p.text")!!.text()).contains("watered a plant")
        assertThat(
            versions[2].selectFirst("p.muted")!!.text(),
        ).contains("version v1", "official date Jun 1, 2026", "Page 1", "First released on")

        // By default, the current version against the one before it.
        val diff = rule.selectFirst("#version-diff")!!
        assertThat(diff.selectFirst("select[name=from] option[selected]")!!.text()).isEqualTo("Releases 2 to 3")
        assertThat(diff.selectFirst("select[name=to] option[selected]")!!.text()).isEqualTo("Releases 4 to 5")
        assertThat(diff.select("del").text()).contains("most recently planted a seed")

        val chosen = page("/admin/rulesets/$slug/rules/core.1.2?from=1&to=4").selectFirst("#version-diff")!!
        assertThat(chosen.select("del").text()).contains("most recently watered a plant")
        assertThat(chosen.select("ins").text()).contains("youngest")
        assertThat(chosen.attr("id")).isEqualTo("version-diff")
        assertThat(rule.selectFirst("#version-diff form")!!.attr("hx-select")).isEqualTo("#version-diff")
        assertThat(page("/admin/rulesets/$slug/rules/core.1.2?from=2&to=2").text()).contains("The same version is selected twice.")
    }

    @Test
    fun `a removed rule stays reachable with its history, read-only`() {
        val slug = newRuleset()
        publishPage(uploadRulebook(slug, 1)).follow()
        publishPage(uploadRulebook(slug, 2)).follow()
        rule(slug, "core.3.3").andExpect { status { isNotFound() } }

        val removed = page("/admin/rulesets/$slug/rules/core.3.3")
        assertThat(removed.selectFirst("h1")!!.text()).isEqualTo("Ties")
        assertThat(removed.selectFirst(".notice.removed")!!.text()).contains("This rule was removed in release 2")
        assertThat(removed.select("textarea, form[method=post]")).allMatch { it.parents().`is`("header") }
        val version = removed.select("li.version").single()
        assertThat(version.selectFirst("p.text")!!.text()).isEqualTo("Share the win.")
        assertThat(version.select(".badge").eachText()).anyMatch { it.startsWith("Removed in release 2") }
        assertThat(removed.select("#version-diff")).isEmpty()

        // Through the lookup form too.
        mvc
            .get("/admin/rulesets/$slug/rules?key=core.3.3") { session = this@AdminHistoryIT.session }
            .andExpect { redirectedUrl("/admin/rulesets/$slug/rules/core.3.3") }

        // Restored: both periods.
        publishPage(uploadRulebook(slug, 3)).follow()
        val restored = page("/admin/rulesets/$slug/rules/core.3.3")
        assertThat(restored.select(".notice.removed")).isEmpty()
        assertThat(restored.select("li.version header a:first-child").eachText()).containsExactly("Release 3", "Release 1")
        assertThat(restored.select("textarea[name=body]")).hasSize(1)

        mvc.get("/admin/rulesets/$slug/rules/core.9.9") { session = this@AdminHistoryIT.session }.andExpect { status { isNotFound() } }
    }

    @Test
    fun `history pages escape imported text and mark it with the ruleset language`() {
        val slug = newRuleset()

        fun cards(text: String) =
            MockMultipartFile(
                "file",
                "cards-${text.hashCode()}.csv",
                "text/csv",
                "id;name;kind;cost;season;text;related\nevil;Evil;Kind;1;x;\"$text\";\n".toByteArray(),
            )
        publishPage(
            uploaded(
                uploadPage(
                    slug,
                    "lumen-orchard-cards",
                    "Cards",
                    cards("Plain text of the first edition."),
                    csv("effects", "effects-v1.csv"),
                ),
            ),
        ).follow()
        publishPage(
            uploaded(
                uploadPage(
                    slug,
                    "lumen-orchard-cards",
                    "Cards",
                    cards("&lt;script&gt;alert(1)&lt;/script&gt; second edition."),
                    csv("effects", "effects-v1.csv"),
                ),
            ),
        ).follow()

        listOf("/admin/rulesets/$slug/releases/2", "/admin/rulesets/$slug/rules/card.evil").forEach { path ->
            val html = html(path)
            assertThat(html).describedAs(path).doesNotContain("<script>alert")
            val document = Jsoup.parse(html)
            assertThat(document.select("script").eachAttr("src")).allMatch { it.startsWith("/admin/assets/") }
            assertThat(document.text()).contains("<script>alert(1)</script>")
            assertThat(document.select("p.text").eachAttr("lang")).containsOnly("en")
        }
    }

    @Test
    fun `release and history pages render in English and in French`() {
        val slug = history()
        val paths =
            listOf(
                "/admin/rulesets/$slug/releases",
                "/admin/rulesets/$slug/releases/3",
                "/admin/rulesets/$slug/rules/core.1.2",
                "/admin/rulesets/$slug/rules/core.3.4?from=3&to=3",
            )
        paths.forEach { path ->
            listOf("en", "fr").forEach { language ->
                val html = html(path, language)
                assertThat(Jsoup.parse(html).selectFirst("html")!!.attr("lang")).isEqualTo(language)
                assertThat(html).describedAs("missing message on $path in $language").doesNotContain("??")
            }
        }
        val french = page("/admin/rulesets/$slug/releases", "fr")
        assertThat(
            french.select("tbody tr td:nth-child(3)").eachText(),
        ).contains("Import publié", "Correction créée", "Correction supprimée")
        assertThat(page("/admin/rulesets/$slug/rules/core.1.2", "fr").select("li.version header a").eachText()).contains("Versions 4 à 5")
    }
}
