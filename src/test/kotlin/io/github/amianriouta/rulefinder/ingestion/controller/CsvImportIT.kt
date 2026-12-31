package io.github.amianriouta.rulefinder.ingestion.controller

import io.github.amianriouta.rulefinder.IntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class CsvImportIT : IntegrationTest() {
    private val profile = "lumen-orchard-cards"

    private fun importCards(
        slug: String,
        cards: String,
    ): Long =
        upload(slug, profile, "Lumen Orchard Cards", csv("file", cards), csv("effects", "effects-v1.csv"))
            .andExpect { status { isCreated() } }
            .body()["id"]
            .asLong()

    @Test
    fun `imports joined CSV files with attributes, references and HTML stripped`() {
        val slug = newRuleset()
        val id = importCards(slug, "cards-v1.csv")
        assertThat(importDetails(id)["scope"].asString()).isEqualTo("cards")
        publish(id).andExpect { status { isOk() } }

        val moth = rule(slug, "card.lantern-moth").andExpect { status { isOk() } }.body()
        assertThat(moth["title"].asString()).isEqualTo("Lantern Moth")
        assertThat(moth["section"].asString()).isEqualTo("Creature")
        assertThat(moth["body"].asString())
            .isEqualTo("A moth drawn to lantern light.\nIt never leaves the orchard.\nWhen played: Move one lantern to an adjacent plot.")
        assertThat(moth["attributes"]["cost"].asString()).isEqualTo("2")
        assertThat(moth["attributes"]["effects"][0]["effect"].asString()).isEqualTo("Move one lantern to an adjacent plot.")
        assertThat(moth["references"].items().map { it.asString() }).containsExactly("card.glow-pear")

        val pear = rule(slug, "card.glow-pear").body()
        assertThat(pear["body"].asString()).startsWith("Ripens after two turns & scores double at night.").doesNotContain("alert", "<")
        assertThat(pear["attributes"]["effects"].size()).isEqualTo(2)
    }

    @Test
    fun `a change of attributes alone appears in the diff`() {
        val slug = newRuleset()
        publish(importCards(slug, "cards-v1.csv")).andExpect { status { isOk() } }
        val changes = diff(importCards(slug, "cards-v2.csv")).items().associateBy { it["ruleKey"].asString() }

        assertThat(changes.keys).containsExactlyInAnyOrder("card.lantern-moth", "card.rain-barrel")
        val moth = changes.getValue("card.lantern-moth")
        assertThat(moth["change"].asString()).isEqualTo("CHANGED")
        assertThat(moth["old"]["body"].asString()).isEqualTo(moth["new"]["body"].asString())
        assertThat(moth["old"]["attributes"]["cost"].asString()).isEqualTo("2")
        assertThat(moth["new"]["attributes"]["cost"].asString()).isEqualTo("3")
    }

    @Test
    fun `a missing joined file is refused`() {
        val slug = newRuleset()
        upload(slug, profile, "Cards only", csv("file", "cards-v1.csv")).andExpect { status { isBadRequest() } }
    }
}
