package io.github.amianriouta.rulefinder.publication.controller

import io.github.amianriouta.rulefinder.IntegrationTest
import io.github.amianriouta.rulefinder.TEST_READER_KEY
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.put

class OverrideIT : IntegrationTest() {
    private val correction = "The player who most recently planted a seed goes first. Play continues clockwise."

    @Test
    fun `an override replaces the published text until it is removed`() {
        val slug = newRuleset()
        publish(importRulebook(slug, 1)).andExpect { status { isOk() } }

        val overridden = putOverride(slug, "core.1.2", correction).andExpect { status { isOk() } }.body()
        assertThat(overridden["body"].asString()).isEqualTo(correction)
        assertThat(overridden["overridden"].asBoolean()).isTrue()
        assertThat(overridden["overrideStale"].asBoolean()).isFalse()
        assertThat(rule(slug, "core.1.2").body()["body"].asString()).isEqualTo(correction)

        deleteOverride(slug, "core.1.2").andExpect { status { isNoContent() } }
        val restored = rule(slug, "core.1.2").body()
        assertThat(restored["body"].asString()).contains("watered a plant")
        assertThat(restored["overridden"].asBoolean()).isFalse()
        deleteOverride(slug, "core.1.2").andExpect { status { isNotFound() } }
    }

    @Test
    fun `an override becomes stale when a new edition changes the source text`() {
        val slug = newRuleset()
        publish(importRulebook(slug, 1)).andExpect { status { isOk() } }
        putOverride(slug, "core.1.2", correction).andExpect { status { isOk() } }
        putOverride(slug, "core.2.2", "Planting clarified.").andExpect { status { isOk() } }

        val next = importRulebook(slug, 2)
        val changed = diff(next).items().single { it["ruleKey"].asString() == "core.1.2" }
        assertThat(changed["overridden"].asBoolean()).isTrue()
        publish(next).andExpect { status { isOk() } }

        val stale = rule(slug, "core.1.2").body()
        assertThat(stale["body"].asString()).isEqualTo(correction)
        assertThat(stale["overrideStale"].asBoolean()).isTrue()
        assertThat(rule(slug, "core.2.2").body()["overrideStale"].asBoolean()).isFalse()

        // Writing the override again acknowledges the new source text.
        assertThat(putOverride(slug, "core.1.2", correction).body()["overrideStale"].asBoolean()).isFalse()
    }

    @Test
    fun `overrides need a published rule, a valid body and an admin key`() {
        val slug = newRuleset()
        publish(importRulebook(slug, 1)).andExpect { status { isOk() } }
        putOverride(slug, "core.9.9", correction).andExpect { status { isNotFound() } }
        putOverride(slug, "core.1.2", " ").andExpect { status { isBadRequest() } }
        mvc
            .put("/api/v1/admin/rulesets/$slug/overrides/core.1.2") {
                header(HttpHeaders.AUTHORIZATION, bearer(TEST_READER_KEY))
                contentType = MediaType.APPLICATION_JSON
                content = """{"body":"x","reason":"y"}"""
            }.andExpect { status { isForbidden() } }
    }
}
