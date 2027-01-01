package io.github.amianriouta.rulefinder.release.controller

import io.github.amianriouta.rulefinder.IntegrationTest
import io.github.amianriouta.rulefinder.TEST_READER_KEY
import io.github.amianriouta.rulefinder.fixtures.FakeChatModel
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import tools.jackson.databind.JsonNode
import java.util.zip.GZIPInputStream

class ReleaseApiIT : IntegrationTest() {
    @Autowired
    private lateinit var model: FakeChatModel

    @BeforeEach
    fun resetModel() = model.reset()

    private val oldFirstPlayer = "watered a plant"
    private val correction = "The player who most recently planted a seed goes first."

    private fun read(
        path: String,
        vararg params: Pair<String, String>,
        ifNoneMatch: String? = null,
    ): ResultActionsDsl =
        mvc.get(path) {
            header(HttpHeaders.AUTHORIZATION, bearer(TEST_READER_KEY))
            params.forEach { (name, value) -> param(name, value) }
            ifNoneMatch?.let { header(HttpHeaders.IF_NONE_MATCH, it) }
        }

    private fun gunzip(result: ResultActionsDsl): JsonNode =
        json.readTree(
            GZIPInputStream(
                result
                    .andReturn()
                    .response.contentAsByteArray
                    .inputStream(),
            ).readAllBytes(),
        )

    /**
     * Five releases: 1 edition 1; 2 edition 2 (rule 1.2 changed, 3.3 removed, 3.4 added); 3 edition 3 (3.3
     * restored, 1.2 unchanged); 4 an override of 1.2; 5 that override deleted. A draft and a rejected import follow.
     */
    private fun history(): String {
        val slug = newRuleset()
        (1..3).forEach { publish(importRulebook(slug, it)).andExpect { status { isOk() } } }
        putOverride(slug, "core.1.2", correction).andExpect { status { isOk() } }
        deleteOverride(slug, "core.1.2").andExpect { status { isNoContent() } }
        upload(slug, "lumen-orchard-cards", "Cards", csv("file", "cards-v1.csv"), csv("effects", "effects-v1.csv"), scope = "cards")
            .andExpect { status { isCreated() } }
        val rejected =
            upload(slug, "lumen-orchard-cards", "Cards", csv("file", "cards-v2.csv"), csv("effects", "effects-v1.csv"), scope = "more")
                .andExpect { status { isCreated() } }
                .body()["id"]
                .asLong()
        reject(rejected).andExpect { status { isOk() } }
        return slug
    }

    @Test
    fun `lists releases newest first, paginated, with both dates`() {
        val slug = history()
        val first = read("/api/v1/rulesets/$slug/releases", "size" to "2").andExpect { status { isOk() } }
        val page = first.body()
        assertThat(page["totalItems"].asLong()).isEqualTo(5)
        assertThat(page["totalPages"].asLong()).isEqualTo(3)
        assertThat(page["items"].items().map { it["number"].asInt() to it["cause"].asString() })
            .containsExactly(5 to "OVERRIDE_DELETED", 4 to "OVERRIDE_CREATED")
        assertThat(page["items"][0]["ruleKey"].asString()).isEqualTo("core.1.2")
        assertThat(page["items"][0]["document"].isNull).isTrue()

        val last = read("/api/v1/rulesets/$slug/releases", "page" to "2", "size" to "2").body()["items"].items().single()
        assertThat(last["number"].asInt()).isEqualTo(1)
        assertThat(last["cause"].asString()).isEqualTo("PUBLICATION")
        assertThat(last["document"]["version"].asString()).isEqualTo("v1")
        // The official date of the document, and the date of the release here.
        assertThat(last["document"]["publishedOn"].asString()).isEqualTo("2026-06-01")
        assertThat(last["releasedAt"].asString()).startsWith("20").doesNotStartWith("2026-06-01")

        // New releases can follow: the list is revalidated with its ETag.
        val etag = first.andReturn().response.getHeader(HttpHeaders.ETAG)!!
        assertThat(first.andReturn().response.getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-cache, private")
        read("/api/v1/rulesets/$slug/releases", "size" to "2", ifNoneMatch = etag).andExpect { status { isNotModified() } }
        assertThat(read("/api/v1/rulesets/$slug/releases", "page" to "9").body()["items"].size()).isZero()
    }

    @Test
    fun `lists the rules a release added, changed and removed, with old and new text`() {
        val slug = history()
        val first = read("/api/v1/rulesets/$slug/releases/1/changes", "size" to "3").andExpect { status { isOk() } }.body()
        assertThat(first["totalItems"].asLong()).isEqualTo(8)
        assertThat(first["items"].items().map { it["change"].asString() }).containsOnly("ADDED")
        assertThat(first["items"][0]["old"].isNull).isTrue()

        val second = read("/api/v1/rulesets/$slug/releases/2/changes").body()["items"].items().associateBy { it["key"].asString() }
        assertThat(second.mapValues { it.value["change"].asString() })
            .containsExactlyInAnyOrderEntriesOf(mapOf("core.1.2" to "CHANGED", "core.3.3" to "REMOVED", "core.3.4" to "ADDED"))
        val changed = second.getValue("core.1.2")
        assertThat(changed["old"]["body"].asString()).contains(oldFirstPlayer)
        assertThat(changed["old"]["source"]["version"].asString()).isEqualTo("v1")
        assertThat(changed["new"]["body"].asString()).contains("youngest player")
        assertThat(second.getValue("core.3.3")["old"]["body"].asString()).isEqualTo("Share the win.")
        assertThat(second.getValue("core.3.3")["new"].isNull).isTrue()

        // A new edition that repeats a text does not change that rule.
        val third = read("/api/v1/rulesets/$slug/releases/3/changes").body()["items"].items()
        assertThat(third.map { it["key"].asString() to it["change"].asString() }).containsExactly("core.3.3" to "ADDED")

        val overridden = read("/api/v1/rulesets/$slug/releases/4/changes").body()["items"].items().single()
        assertThat(overridden["old"]["overridden"].asBoolean()).isFalse()
        assertThat(overridden["new"]["body"].asString()).isEqualTo(correction)
        assertThat(overridden["new"]["overridden"].asBoolean()).isTrue()
    }

    @Test
    fun `past releases are cached for a year and revalidate with their ETag`() {
        val slug = history()
        val response = read("/api/v1/rulesets/$slug/releases/2/changes").andExpect { status { isOk() } }.andReturn().response
        assertThat(response.getHeader(HttpHeaders.CACHE_CONTROL)).contains("max-age=31536000", "private", "immutable")
        val etag = response.getHeader(HttpHeaders.ETAG)!!
        read("/api/v1/rulesets/$slug/releases/2/changes", ifNoneMatch = etag).andExpect {
            status { isNotModified() }
            header { string(HttpHeaders.ETAG, etag) }
        }
        // The same release gives the same ETag after further releases.
        putOverride(slug, "core.2.2", "Planting clarified.").andExpect { status { isOk() } }
        assertThat(read("/api/v1/rulesets/$slug/releases/2/changes").andReturn().response.getHeader(HttpHeaders.ETAG)).isEqualTo(etag)
    }

    @Test
    fun `the history of a rule lists its distinct versions, newest first`() {
        val slug = history()
        val versions = read("/api/v1/rulesets/$slug/rules/core.1.2/history").andExpect { status { isOk() } }.body()
        assertThat(versions["totalItems"].asLong()).isEqualTo(4)
        val items = versions["items"].items()
        assertThat(items.map { it["firstRelease"].asInt() to it["lastRelease"].asInt() }).containsExactly(5 to 5, 4 to 4, 2 to 3, 1 to 1)
        assertThat(items.map { it["current"].asBoolean() }).containsExactly(true, false, false, false)
        assertThat(items.map { it["overridden"].asBoolean() }).containsExactly(false, true, false, false)
        assertThat(items[1]["body"].asString()).isEqualTo(correction)
        assertThat(items[3]["body"].asString()).contains(oldFirstPlayer)
        // Releases 2 and 3 are merged: the source is the edition where the text first appeared.
        assertThat(items[2]["source"]["version"].asString()).isEqualTo("v2")
        assertThat(items[2]["source"]["publishedOn"].asString()).isEqualTo("2026-06-01")
        assertThat(items[2]["firstReleasedAt"].asString()).isNotBlank()
        assertThat(items[2]["page"].asInt()).isEqualTo(1)
        assertThat(items.map { it["removedInRelease"].isNull }).containsOnly(true)

        val page = read("/api/v1/rulesets/$slug/rules/core.1.2/history", "page" to "1", "size" to "3").body()
        assertThat(page["items"].items().map { it["firstRelease"].asInt() }).containsExactly(1)
        assertThat(page["totalPages"].asLong()).isEqualTo(2)

        val unchanged = read("/api/v1/rulesets/$slug/rules/core.2.2/history").body()["items"].items().single()
        assertThat(unchanged["firstRelease"].asInt() to unchanged["lastRelease"].asInt()).isEqualTo(1 to 5)
        assertThat(unchanged["source"]["version"].asString()).isEqualTo("v1")
    }

    @Test
    fun `the history shows when a rule was removed, and both periods of a restored rule`() {
        val slug = history()
        val items = read("/api/v1/rulesets/$slug/rules/core.3.3/history").body()["items"].items()
        assertThat(items).hasSize(2)
        assertThat(items[0]["firstRelease"].asInt()).isEqualTo(3)
        assertThat(items[0]["current"].asBoolean()).isTrue()
        assertThat(items[0]["source"]["version"].asString()).isEqualTo("v3")
        assertThat(items[1]["firstRelease"].asInt() to items[1]["lastRelease"].asInt()).isEqualTo(1 to 1)
        assertThat(items[1]["removedInRelease"].asInt()).isEqualTo(2)
        assertThat(items[1]["removedAt"].asString()).isNotBlank()

        // A rule that no longer exists still has its history.
        val removed = newRuleset()
        publish(importRulebook(removed, 1)).andExpect { status { isOk() } }
        publish(importRulebook(removed, 2)).andExpect { status { isOk() } }
        rule(removed, "core.3.3").andExpect { status { isNotFound() } }
        val gone = read("/api/v1/rulesets/$removed/rules/core.3.3/history").body()["items"].items().single()
        assertThat(gone["current"].asBoolean()).isFalse()
        assertThat(gone["removedInRelease"].asInt()).isEqualTo(2)
        assertThat(gone["body"].asString()).isEqualTo("Share the win.")
    }

    @Test
    fun `a rule can be read as it was in any release`() {
        val slug = history()
        val old = read("/api/v1/rulesets/$slug/rules/core.1.2", "release" to "1").andExpect { status { isOk() } }
        assertThat(old.body()["body"].asString()).contains(oldFirstPlayer)
        assertThat(old.body()["source"]["version"].asString()).isEqualTo("v1")
        assertThat(old.body()["release"]["number"].asInt()).isEqualTo(1)
        assertThat(old.andReturn().response.getHeader(HttpHeaders.CACHE_CONTROL)).contains("immutable")

        val overridden = read("/api/v1/rulesets/$slug/rules/core.1.2", "release" to "4").body()
        assertThat(overridden["body"].asString()).isEqualTo(correction)
        assertThat(overridden["overridden"].asBoolean()).isTrue()
        read("/api/v1/rulesets/$slug/rules/core.3.3", "release" to "2").andExpect { status { isNotFound() } }

        // Without a release: the current rule, as before.
        val current = rule(slug, "core.1.2").andExpect { status { isOk() } }
        assertThat(current.body()["body"].asString()).contains("youngest player")
        assertThat(current.body()["release"]["number"].asInt()).isEqualTo(5)
        assertThat(current.andReturn().response.getHeader(HttpHeaders.CACHE_CONTROL)).doesNotContain("immutable")
    }

    @Test
    fun `a past release can be downloaded as a snapshot`() {
        val slug = history()
        val response =
            read("/api/v1/rulesets/$slug/releases/1/snapshot").andExpect {
                status { isOk() }
                header { string(HttpHeaders.CONTENT_ENCODING, "gzip") }
                header { string(HttpHeaders.ETAG, "\"f2-r1\"") }
            }
        assertThat(response.andReturn().response.getHeader(HttpHeaders.CACHE_CONTROL)).contains("max-age=31536000", "immutable")
        val snapshot = gunzip(response)
        assertThat(snapshot["version"].asString()).isEqualTo("1")
        assertThat(snapshot["documents"].items().map { it["version"].asString() }).containsExactly("v1")
        val rules = snapshot["rules"].items().associateBy { it["key"].asString() }
        assertThat(rules.keys).contains("core.3.3").doesNotContain("core.3.4")
        assertThat(rules.getValue("core.1.2")["body"].asString()).contains(oldFirstPlayer)
        assertThat(rules.getValue("core.1.2")["versionCount"].asInt()).isEqualTo(1)
        read("/api/v1/rulesets/$slug/releases/1/snapshot", ifNoneMatch = "\"f2-r1\"").andExpect { status { isNotModified() } }
    }

    @Test
    fun `the current snapshot stays light and marks what changed`() {
        val slug = history()
        val snapshot = gunzip(read("/api/v1/rulesets/$slug/snapshot").andExpect { status { isOk() } })
        assertThat(snapshot["version"].asString()).isEqualTo("5")
        assertThat(snapshot.toString()).doesNotContain(oldFirstPlayer, correction)
        val rules = snapshot["rules"].items().associateBy { it["key"].asString() }
        val firstPlayer = rules.getValue("core.1.2")
        assertThat(firstPlayer["versionCount"].asInt()).isEqualTo(4)
        assertThat(firstPlayer["lastChangedRelease"].asInt()).isEqualTo(5)
        assertThat(firstPlayer["lastChangedAt"].asString()).isNotBlank()
        assertThat(rules.getValue("core.3.3")["versionCount"].asInt()).isEqualTo(2)
        assertThat(rules.getValue("core.3.3")["lastChangedRelease"].asInt()).isEqualTo(3)
        assertThat(rules.getValue("core.2.2")["versionCount"].asInt()).isEqualTo(1)
        assertThat(rules.getValue("core.2.2")["lastChangedRelease"].asInt()).isEqualTo(1)
        // Drafts and rejected imports are not part of it.
        assertThat(rules.keys).allMatch { it.startsWith("core.") }
    }

    @Test
    fun `drafts and rejected imports never appear, and unknown releases are 404 without details`() {
        val slug = history()
        // The cards exist only in a draft and a rejected import.
        read("/api/v1/rulesets/$slug/rules/card.lantern-moth/history").andExpect { status { isNotFound() } }
        rule(slug, "card.lantern-moth").andExpect { status { isNotFound() } }
        read("/api/v1/rulesets/$slug/rules/card.lantern-moth", "release" to "5").andExpect { status { isNotFound() } }
        val all = read("/api/v1/rulesets/$slug/releases").body()["items"].items()
        assertThat(all.mapNotNull { it["document"].takeUnless { d -> d.isNull }?.get("scope")?.asString() }).containsOnly("core")

        // A ruleset with a draft and one without give the same answer for a release that does not exist.
        val empty = newRuleset()
        val withDraft = read("/api/v1/rulesets/$slug/releases/6/changes").andExpect { status { isNotFound() } }.body()
        val withoutDraft = read("/api/v1/rulesets/$empty/releases/6/changes").andExpect { status { isNotFound() } }.body()
        assertThat(withDraft["detail"].asString()).isEqualTo("Release 6 not found in '$slug'")
        assertThat(withoutDraft["detail"].asString()).isEqualTo("Release 6 not found in '$empty'")
        listOf("0", "-1", "6").forEach { number ->
            read("/api/v1/rulesets/$slug/releases/$number/snapshot").andExpect { status { isNotFound() } }
            read("/api/v1/rulesets/$slug/rules/core.1.2", "release" to number).andExpect { status { isNotFound() } }
        }
        read("/api/v1/rulesets/$empty/releases").andExpect { status { isOk() } }.body().let {
            assertThat(it["totalItems"].asLong()).isZero()
        }
        read("/api/v1/rulesets/$empty/rules/core.1.2/history").andExpect { status { isNotFound() } }
    }

    @Test
    fun `old texts never reach search or the model`() {
        // A removed rule is not found, even by its exact words.
        val removed = newRuleset()
        publish(importRulebook(removed, 1)).andExpect { status { isOk() } }
        publish(importRulebook(removed, 2)).andExpect { status { isOk() } }
        val removedRule = read("/api/v1/rulesets/$removed/search", "q" to "Ties share the win").andExpect { status { isOk() } }.body()
        assertThat(removedRule["results"].items().map { it["key"].asString() }).doesNotContain("core.3.3")

        val slug = history()
        val oldText = read("/api/v1/rulesets/$slug/search", "q" to "who most recently watered a plant").body()
        assertThat(oldText["results"].toString()).doesNotContain(oldFirstPlayer)
        val oldOverride = read("/api/v1/rulesets/$slug/search", "q" to "most recently planted a seed").body()
        assertThat(oldOverride["results"].toString()).doesNotContain(correction)

        mvc
            .post("/api/v1/rulesets/$slug/ask") {
                header(HttpHeaders.AUTHORIZATION, bearer(TEST_READER_KEY))
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("question" to "Who goes first: the one who most recently watered a plant?"))
            }.andExpect { status { isOk() } }
        val prompt =
            model.prompts
                .single()
                .instructions
                .last()
                .text!!
        val rules = prompt.substringBefore("\n\nQuestion:")
        assertThat(rules).contains("youngest player").doesNotContain(oldFirstPlayer, correction)
    }

    @Test
    fun `history endpoints need a key and validate paging`() {
        val slug = history()
        listOf("releases", "releases/1/changes", "releases/1/snapshot", "rules/core.1.2/history").forEach { path ->
            mvc.get("/api/v1/rulesets/$slug/$path").andExpect { status { isUnauthorized() } }
        }
        listOf("page" to "-1", "size" to "0", "size" to "201").forEach { param ->
            read("/api/v1/rulesets/$slug/releases", param).andExpect { status { isBadRequest() } }
            read("/api/v1/rulesets/$slug/rules/core.1.2/history", param).andExpect { status { isBadRequest() } }
        }
        read("/api/v1/rulesets/$slug/releases/x/changes").andExpect { status { isBadRequest() } }

        val paths = read("/v3/api-docs").body()["paths"]
        assertThat(paths.propertyNames()).contains(
            "/api/v1/rulesets/{slug}/releases",
            "/api/v1/rulesets/{slug}/releases/{number}/changes",
            "/api/v1/rulesets/{slug}/releases/{number}/snapshot",
            "/api/v1/rulesets/{slug}/rules/{key}/history",
        )
    }
}
