package io.github.amianriouta.rulefinder.search.controller

import io.github.amianriouta.rulefinder.IntegrationTest
import io.github.amianriouta.rulefinder.TEST_READER_KEY
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import tools.jackson.databind.JsonNode

class SearchIT : IntegrationTest() {
    private fun search(
        slug: String,
        q: String,
        scope: String? = null,
    ): ResultActionsDsl =
        mvc.get("/api/v1/rulesets/$slug/search") {
            header(HttpHeaders.AUTHORIZATION, bearer(TEST_READER_KEY))
            param("q", q)
            scope?.let { param("scope", it) }
        }

    private fun keys(response: JsonNode) = response["results"].items().map { it["key"].asString() }

    private fun publishedOrchard(): String {
        val slug = newRuleset()
        publish(importRulebook(slug, 1)).andExpect { status { isOk() } }
        val cards =
            upload(slug, "lumen-orchard-cards", "Cards", csv("file", "cards-v1.csv"), csv("effects", "effects-v1.csv"))
                .andExpect { status { isCreated() } }
                .body()["id"]
                .asLong()
        publish(cards).andExpect { status { isOk() } }
        return slug
    }

    @Test
    fun `finds rules by language-aware full text, best match first`() {
        val slug = publishedOrchard()
        val response = search(slug, "harvested fruit").andExpect { status { isOk() } }.body()
        assertThat(keys(response)).first().isEqualTo("core.3.1")
        val hit = response["results"][0]
        assertThat(hit["title"].asString()).isEqualTo("Fruit Points")
        assertThat(hit["page"].asInt()).isEqualTo(2)
        assertThat(hit["excerpt"].asString()).startsWith("Each harvested fruit")
        assertThat(hit["matchedBy"].items().map { it.asString() }).contains("FULL_TEXT")
        // Stemming: "harvests" finds "Harvesting" and "harvest".
        assertThat(keys(search(slug, "harvests").body())).contains("core.2.3")
    }

    @Test
    fun `tolerates typos in titles`() {
        val slug = publishedOrchard()
        val response = search(slug, "Harvsting").body()
        assertThat(keys(response)).first().isEqualTo("core.2.3")
        assertThat(response["results"][0]["matchedBy"].items().map { it.asString() }).containsExactly("TITLE")
        assertThat(keys(search(slug, "Lanturn Moth").body())).first().isEqualTo("card.lantern-moth")
    }

    @Test
    fun `filters by scope`() {
        val slug = publishedOrchard()
        assertThat(keys(search(slug, "lantern").body())).anyMatch { it.startsWith("core.") }.anyMatch { it.startsWith("card.") }
        assertThat(keys(search(slug, "lantern", scope = "cards").body())).isNotEmpty.allMatch { it.startsWith("card.") }
        assertThat(keys(search(slug, "lantern", scope = "core").body())).isNotEmpty.allMatch { it.startsWith("core.") }
        assertThat(keys(search(slug, "lantern", scope = "unknown").body())).isEmpty()
    }

    @Test
    fun `only published rules are searchable`() {
        val slug = newRuleset()
        importRulebook(slug, 1)
        assertThat(keys(search(slug, "harvest").body())).isEmpty()

        val published = newRuleset()
        publish(importRulebook(published, 1)).andExpect { status { isOk() } }
        publish(importRulebook(published, 2)).andExpect { status { isOk() } }
        // "Share the win" belonged to rule 3.3, removed by the second edition; the first one is superseded.
        assertThat(keys(search(published, "share win").body())).doesNotContain("core.3.3")
        assertThat(keys(search(published, "solo variant").body())).first().isEqualTo("core.3.4")
    }

    @Test
    fun `searches the effective text, overrides included`() {
        val slug = newRuleset()
        publish(importRulebook(slug, 1)).andExpect { status { isOk() } }
        assertThat(keys(search(slug, "watered").body())).containsExactly("core.1.2")

        putOverride(slug, "core.1.2", "The tallest player starts. Play continues clockwise.").andExpect { status { isOk() } }
        assertThat(keys(search(slug, "watered").body())).doesNotContain("core.1.2")
        val hits = search(slug, "tallest").body()
        assertThat(keys(hits)).containsExactly("core.1.2")
        assertThat(hits["results"][0]["excerpt"].asString()).startsWith("The tallest player")
    }

    @Test
    fun `does not mix rulesets`() {
        val first = newRuleset()
        publish(importRulebook(first, 1)).andExpect { status { isOk() } }
        val second = newRuleset()
        assertThat(keys(search(second, "harvest").body())).isEmpty()
        search("no-such-ruleset", "harvest").andExpect { status { isNotFound() } }
    }

    @Test
    fun `validates the query and treats hostile input as text`() {
        val slug = newRuleset()
        publish(importRulebook(slug, 1)).andExpect { status { isOk() } }
        search(slug, "   ").andExpect { status { isBadRequest() } }
        search(slug, "x".repeat(201)).andExpect { status { isBadRequest() } }
        search(slug, "line\nbreak").andExpect { status { isBadRequest() } }
        mvc
            .get("/api/v1/rulesets/$slug/search") { header(HttpHeaders.AUTHORIZATION, bearer(TEST_READER_KEY)) }
            .andExpect { status { isBadRequest() } }
        for (hostile in listOf("x'; DROP TABLE rule_version; --", "harvest & | ! (", "\"unclosed", "%_%", "<script>alert(1)</script>")) {
            search(slug, hostile).andExpect { status { isOk() } }
        }
        assertThat(keys(search(slug, "harvest").body())).isNotEmpty()
        mvc.get("/api/v1/rulesets/$slug/search") { param("q", "harvest") }.andExpect { status { isUnauthorized() } }
    }
}
