package io.github.amianriouta.rulefinder.publication.controller

import io.github.amianriouta.rulefinder.IntegrationTest
import io.github.amianriouta.rulefinder.TEST_READER_KEY
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile

class ImportWorkflowIT : IntegrationTest() {
    @Test
    fun `an import is a draft until it is reviewed and published`() {
        val slug = newRuleset()
        val id = importRulebook(slug, 1)

        val details = importDetails(id)
        assertThat(details["status"].asString()).isEqualTo("DRAFT")
        assertThat(details["scope"].asString()).isEqualTo("core")
        assertThat(details["ruleCount"].asInt()).isEqualTo(8)
        assertThat(details["warnings"].items().map { it["code"].asString() to it["ruleKey"].asString() })
            .contains("SHORT_RULE" to "core.3.3", "UNRESOLVED_REFERENCE" to "core.3.1")
        rule(slug, "core.1.1").andExpect { status { isNotFound() } }

        val changes = diff(id)
        assertThat(changes.items().map { it["change"].asString() }.distinct()).containsExactly("ADDED")
        assertThat(changes.size()).isEqualTo(8)

        publish(id).andExpect {
            status { isOk() }
            jsonPath("$.status") { value("PUBLISHED") }
            jsonPath("$.publishedAt") { exists() }
        }
        val published = rule(slug, "core.2.1").andExpect { status { isOk() } }.body()
        assertThat(published["title"].asString()).isEqualTo("Turn Sequence")
        assertThat(published["section"].asString()).isEqualTo("Playing a Turn")
        assertThat(published["page"].asInt()).isEqualTo(1)
        assertThat(published["references"].items().map { it.asString() }).containsExactly("core.2.3")
        assertThat(published["source"]["version"].asString()).isEqualTo("v1")
        assertThat(published["source"]["publishedOn"].asString()).isEqualTo("2026-06-01")
        assertThat(rule(slug, "core.3.1").body()["page"].asInt()).isEqualTo(2)
    }

    @Test
    fun `a new edition shows its differences and supersedes the previous one, which is kept`() {
        val slug = newRuleset()
        val first = importRulebook(slug, 1)
        publish(first).andExpect { status { isOk() } }

        val second = importRulebook(slug, 2)
        val changes = diff(second).items().associate { it["ruleKey"].asString() to it["change"].asString() }
        assertThat(changes).containsExactlyInAnyOrderEntriesOf(
            mapOf("core.1.2" to "CHANGED", "core.3.3" to "REMOVED", "core.3.4" to "ADDED"),
        )
        val changed = diff(second).items().single { it["ruleKey"].asString() == "core.1.2" }
        assertThat(changed["old"]["body"].asString()).contains("watered a plant")
        assertThat(changed["new"]["body"].asString()).contains("youngest player")

        publish(second).andExpect { status { isOk() } }
        assertThat(importDetails(first)["status"].asString()).isEqualTo("SUPERSEDED")
        assertThat(importDetails(first)["ruleCount"].asInt()).isEqualTo(8)
        rule(slug, "core.3.3").andExpect { status { isNotFound() } }
        assertThat(rule(slug, "core.1.2").body()["body"].asString()).contains("youngest player")
        assertThat(rule(slug, "core.1.2").body()["source"]["version"].asString()).isEqualTo("v2")
    }

    @Test
    fun `a rejected draft never affects published data`() {
        val slug = newRuleset()
        publish(importRulebook(slug, 1)).andExpect { status { isOk() } }
        val draft = importRulebook(slug, 2)

        reject(draft).andExpect { jsonPath("$.status") { value("REJECTED") } }
        rule(slug, "core.3.3").andExpect { status { isOk() } }
        publish(draft).andExpect { status { isConflict() } }
        reject(draft).andExpect { status { isConflict() } }
    }

    @Test
    fun `the same file cannot be imported twice into a ruleset`() {
        val slug = newRuleset()
        importRulebook(slug, 1)
        upload(slug, "lumen-orchard-rulebook", "Again", rulebook(1)).andExpect {
            status { isConflict() }
            content { contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON) }
        }
    }

    @Test
    fun `invalid uploads are refused and published data stays as it was`() {
        val slug = newRuleset()
        publish(importRulebook(slug, 1)).andExpect { status { isOk() } }
        val profile = "lumen-orchard-rulebook"

        val text = MockMultipartFile("file", "notes.pdf", "application/pdf", "just text".toByteArray())
        upload(slug, profile, "Fake", text).andExpect { status { isBadRequest() } }
        val corrupt = MockMultipartFile("file", "broken.pdf", "application/pdf", "%PDF-1.7 not really a pdf".toByteArray())
        // A file that passes the checks but cannot be parsed: accepted, then FAILED with a reason.
        val broken = awaitParsed(upload(slug, profile, "Broken", corrupt).parsed())
        assertThat(broken["status"].asString()).isEqualTo("FAILED")
        assertThat(broken["failure"]["code"].asString()).isEqualTo("UNREADABLE_FILE")
        assertThat(broken["failure"]["reason"].asString()).isEqualTo("The file is not a readable PDF")
        assertThat(broken["ruleCount"].asInt()).isZero()
        val wrongPart = MockMultipartFile("other", "rulebook.pdf", "application/pdf", rulebook(2).bytes)
        upload(slug, profile, "Wrong part", wrongPart).andExpect { status { isBadRequest() } }
        upload(slug, "no-such-profile", "Unknown", rulebook(2)).andExpect { status { isBadRequest() } }
        upload(slug, "../../etc/passwd", "Traversal", rulebook(2)).andExpect { status { isBadRequest() } }
        upload("no-such-ruleset", profile, "Missing", rulebook(2)).andExpect { status { isNotFound() } }
        upload(slug, profile, "Reader", rulebook(2), key = TEST_READER_KEY).andExpect { status { isForbidden() } }

        val current = rule(slug, "core.1.2").body()
        assertThat(current["source"]["version"].asString()).isEqualTo("v1")
        assertThat(current["body"].asString()).contains("watered a plant")
    }

    @Test
    fun `publication is refused when a key is already published in another scope`() {
        val slug = newRuleset()
        publish(importRulebook(slug, 1)).andExpect { status { isOk() } }
        val expansion =
            upload(slug, "lumen-orchard-rulebook", "Expansion", rulebook(2), scope = "expansion")
                .parsed()
        publish(expansion).andExpect {
            status { isConflict() }
            jsonPath("$.detail") { value(org.hamcrest.Matchers.containsString("already published in another scope")) }
        }
        assertThat(importDetails(expansion)["status"].asString()).isEqualTo("DRAFT")
    }

    @Test
    fun `publishing twice and unknown imports are refused`() {
        val slug = newRuleset()
        val id = importRulebook(slug, 1)
        publish(id).andExpect { status { isOk() } }
        publish(id).andExpect { status { isConflict() } }
        publish(Long.MAX_VALUE).andExpect { status { isNotFound() } }
        reject(Long.MAX_VALUE).andExpect { status { isNotFound() } }
    }
}
