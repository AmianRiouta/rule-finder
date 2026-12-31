package io.github.amianriouta.rulefinder.snapshot.controller

import io.github.amianriouta.rulefinder.IntegrationTest
import io.github.amianriouta.rulefinder.TEST_READER_KEY
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import tools.jackson.databind.JsonNode
import java.util.zip.GZIPInputStream

class SnapshotIT : IntegrationTest() {
    private fun version(slug: String): String =
        mvc
            .get("/api/v1/rulesets/$slug/snapshot/version") { header(HttpHeaders.AUTHORIZATION, bearer(TEST_READER_KEY)) }
            .andExpect { status { isOk() } }
            .body()["version"]
            .asString()

    private fun download(
        slug: String,
        ifNoneMatch: String? = null,
    ): ResultActionsDsl =
        mvc.get("/api/v1/rulesets/$slug/snapshot") {
            header(HttpHeaders.AUTHORIZATION, bearer(TEST_READER_KEY))
            ifNoneMatch?.let { header(HttpHeaders.IF_NONE_MATCH, it) }
        }

    private fun content(result: ResultActionsDsl): JsonNode =
        json.readTree(
            GZIPInputStream(
                result
                    .andReturn()
                    .response.contentAsByteArray
                    .inputStream(),
            ).readAllBytes(),
        )

    @Test
    fun `the snapshot is gzipped JSON of the published rules with the version as ETag`() {
        val slug = newRuleset()
        publish(importRulebook(slug, 1)).andExpect { status { isOk() } }
        importRulebook(slug, 2) // a draft: not part of the snapshot
        val version = version(slug)

        val response =
            download(slug).andExpect {
                status { isOk() }
                header { string(HttpHeaders.CONTENT_ENCODING, "gzip") }
                header { string(HttpHeaders.ETAG, "\"$version\"") }
                header { string(HttpHeaders.CACHE_CONTROL, "no-cache, private") }
            }
        val snapshot = content(response)
        assertThat(snapshot["format"].asInt()).isEqualTo(1)
        assertThat(snapshot["version"].asString()).isEqualTo(version)
        assertThat(snapshot["ruleset"]["slug"].asString()).isEqualTo(slug)
        assertThat(snapshot["documents"].items().map { it["version"].asString() }).containsExactly("v1")
        val rules = snapshot["rules"].items()
        assertThat(rules.map { it["key"].asString() }).hasSize(8).contains("core.3.3").doesNotContain("core.3.4")
        val turn = rules.single { it["key"].asString() == "core.2.1" }
        assertThat(turn["references"].items().map { it.asString() }).containsExactly("core.2.3")
        assertThat(turn["page"].asInt()).isEqualTo(1)
    }

    @Test
    fun `a client with the current version gets 304 Not Modified`() {
        val slug = newRuleset()
        publish(importRulebook(slug, 1)).andExpect { status { isOk() } }
        val version = version(slug)
        download(slug, "\"$version\"").andExpect {
            status { isNotModified() }
            header { string(HttpHeaders.ETAG, "\"$version\"") }
        }
        download(slug, "W/\"$version\"").andExpect { status { isNotModified() } }
        download(slug, "\"outdated\"").andExpect { status { isOk() } }
    }

    @Test
    fun `the version changes with each publication and override change, and only then`() {
        val slug = newRuleset()
        val empty = version(slug)
        assertThat(version(slug)).isEqualTo(empty)

        val first = importRulebook(slug, 1)
        assertThat(version(slug)).describedAs("a draft changes nothing").isEqualTo(empty)
        publish(first).andExpect { status { isOk() } }
        val published = version(slug)
        assertThat(published).isNotEqualTo(empty)

        putOverride(slug, "core.1.1", "Corrected setup.").andExpect { status { isOk() } }
        val overridden = version(slug)
        assertThat(overridden).isNotEqualTo(published)
        putOverride(slug, "core.1.1", "Corrected setup, again.").andExpect { status { isOk() } }
        val edited = version(slug)
        assertThat(edited).isNotEqualTo(overridden)
        assertThat(
            content(download(slug))
                .get("rules")
                .items()
                .single { it["key"].asString() == "core.1.1" }["body"]
                .asString(),
        ).isEqualTo("Corrected setup, again.")

        deleteOverride(slug, "core.1.1").andExpect { status { isNoContent() } }
        val removed = version(slug)
        assertThat(removed).isNotIn(overridden, edited)

        reject(importRulebook(slug, 2)).andExpect { status { isOk() } }
        assertThat(version(slug)).describedAs("a rejected draft changes nothing").isEqualTo(removed)
    }

    @Test
    fun `snapshots of other rulesets are independent and need a key`() {
        val first = newRuleset()
        val second = newRuleset()
        publish(importRulebook(first, 1)).andExpect { status { isOk() } }
        assertThat(content(download(second))["rules"].size()).isZero()
        mvc.get("/api/v1/rulesets/$first/snapshot").andExpect { status { isUnauthorized() } }
        download("no-such-ruleset").andExpect { status { isNotFound() } }
    }
}
