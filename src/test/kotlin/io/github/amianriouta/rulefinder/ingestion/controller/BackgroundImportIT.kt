package io.github.amianriouta.rulefinder.ingestion.controller

import io.github.amianriouta.rulefinder.IntegrationTest
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.IMPORT_BATCH
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULESET
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.SOURCE_DOCUMENT
import io.github.amianriouta.rulefinder.ingestion.service.InterruptedImports
import org.assertj.core.api.Assertions.assertThat
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.time.OffsetDateTime
import java.time.ZoneOffset

class BackgroundImportIT : IntegrationTest() {
    @Autowired
    private lateinit var dsl: DSLContext

    @Autowired
    private lateinit var interrupted: InterruptedImports

    private val noEffects = MockMultipartFile("effects", "effects.csv", "text/csv", "card_id;timing;effect\n".toByteArray())

    private fun cards(
        content: String,
        name: String = "cards.csv",
    ) = MockMultipartFile("file", name, "text/csv", content.toByteArray())

    private fun uploadCards(
        slug: String,
        file: MockMultipartFile,
    ) = upload(slug, "lumen-orchard-cards", "Cards", file, noEffects)

    private fun publish(
        id: Long,
        reviewedRelease: Int,
    ) = mvc.post("/api/v1/admin/imports/$id/publish") {
        asAdmin()
        param("reviewedRelease", reviewedRelease.toString())
    }

    private fun rulesetWithLanguage(language: String): String {
        val slug = "lang-$language-${System.nanoTime() % 1_000_000}"
        mvc
            .post("/api/v1/admin/rulesets") {
                asAdmin()
                contentType = MediaType.APPLICATION_JSON
                content = """{"slug":"$slug","name":"Orchard","defaultLang":"$language"}"""
            }.andExpect { status { isCreated() } }
        return slug
    }

    @Test
    fun `an upload is accepted at once and parsed in the background`() {
        val slug = newRuleset()
        val response = upload(slug, "lumen-orchard-rulebook", "Rulebook", rulebook(1), version = "v1").andExpect { status { isAccepted() } }
        val accepted = response.body()
        assertThat(accepted["status"].asString()).isIn("PARSING", "DRAFT")
        assertThat(
            response.andReturn().response.getHeader(HttpHeaders.LOCATION),
        ).endsWith("/api/v1/admin/imports/${accepted["id"].asLong()}")

        val done = awaitParsed(accepted["id"].asLong())
        assertThat(done["status"].asString()).isEqualTo("DRAFT")
        assertThat(done["progress"].asInt()).isEqualTo(100)
        assertThat(done["failure"].isNull).isTrue()
        assertThat(done["ruleCount"].asInt()).isEqualTo(8)

        // Checks that need no parsing still answer at once.
        upload(slug, "lumen-orchard-rulebook", "Again", rulebook(1)).andExpect { status { isConflict() } }
    }

    @Test
    fun `a failed parsing is recorded with a reason, cannot be published, and the file can be uploaded again`() {
        val slug = newRuleset()
        val headerOnly = cards("id;name;kind;cost;season;text;related\n")
        val failed = awaitParsed(uploadCards(slug, headerOnly).parsed())
        assertThat(failed["status"].asString()).isEqualTo("FAILED")
        assertThat(failed["failure"]["code"].asString()).isEqualTo("NO_RULES")
        assertThat(failed["failure"]["reason"].asString()).startsWith("No rule found")

        val id = failed["id"].asLong()
        publish(id).andExpect { status { isConflict() } }
        reject(id).andExpect { status { isConflict() } }
        mvc.post("/api/v1/admin/imports/$id/publish") { asAdmin() }.andExpect { status { isConflict() } }
        mvc.get("/api/v1/admin/imports/$id/diff") { asAdmin() }.andExpect { status { isConflict() } }

        // The failed attempt makes way for a new one with the same file.
        val retry = uploadCards(slug, headerOnly).parsed()
        assertThat(retry).isNotEqualTo(id)
        mvc.post("/api/v1/admin/imports/$id/reject") { asAdmin() }.andExpect { status { isNotFound() } }
    }

    @Test
    fun `an import interrupted by a restart ends as FAILED instead of staying stuck`() {
        val slug = newRuleset()
        val rulesetId =
            dsl
                .select(RULESET.ID)
                .from(RULESET)
                .where(RULESET.SLUG.eq(slug))
                .fetchSingle(RULESET.ID)!!
        val before = OffsetDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC)

        fun parsing(
            sha: Char,
            createdAt: OffsetDateTime,
        ): Long {
            val document =
                dsl
                    .insertInto(SOURCE_DOCUMENT)
                    .set(SOURCE_DOCUMENT.RULESET_ID, rulesetId)
                    .set(SOURCE_DOCUMENT.SCOPE, "core")
                    .set(SOURCE_DOCUMENT.TITLE, "Rulebook")
                    .set(SOURCE_DOCUMENT.SHA256, sha.toString().repeat(64))
                    .returningResult(SOURCE_DOCUMENT.ID)
                    .fetchSingle()
                    .value1()!!
            return dsl
                .insertInto(IMPORT_BATCH)
                .set(IMPORT_BATCH.DOCUMENT_ID, document)
                .set(IMPORT_BATCH.RULESET_ID, rulesetId)
                .set(IMPORT_BATCH.SCOPE, "core")
                .set(IMPORT_BATCH.STATUS, "PARSING")
                .set(IMPORT_BATCH.PROGRESS, 40.toShort())
                .set(IMPORT_BATCH.CREATED_AT, createdAt)
                .returningResult(IMPORT_BATCH.ID)
                .fetchSingle()
                .value1()!!
        }
        val stuck = parsing('a', before)
        val current = parsing('b', before.plusDays(2))

        // As at a start of the server on the next day.
        assertThat(interrupted.recover(before.plusDays(1))).containsExactly(stuck)
        val failed = importDetails(stuck)
        assertThat(failed["status"].asString()).isEqualTo("FAILED")
        assertThat(failed["failure"]["code"].asString()).isEqualTo("INTERRUPTED")
        assertThat(failed["failure"]["reason"].asString()).contains("upload the file again")
        // An import accepted after the start is left alone.
        assertThat(importDetails(current)["status"].asString()).isEqualTo("PARSING")
        publish(current).andExpect { status { isConflict() } }
    }

    @Test
    fun `a draft reviewed before the ruleset was published again must be reviewed again`() {
        val slug = newRuleset()
        publish(importRulebook(slug, 1)).andExpect { status { isOk() } }
        val draft = importRulebook(slug, 2)
        val reviewedRelease = 1

        // Another publication in the same ruleset changes what the draft would replace.
        val cards =
            upload(slug, "lumen-orchard-cards", "Cards", csv("file", "cards-v1.csv"), csv("effects", "effects-v1.csv")).parsed()
        publish(cards).andExpect { status { isOk() } }

        publish(draft, reviewedRelease).andExpect {
            status { isConflict() }
            jsonPath("$.detail") { value("The ruleset was published again after release 1: review import $draft again") }
        }
        assertThat(importDetails(draft)["status"].asString()).isEqualTo("DRAFT")
        publish(draft, reviewedRelease = 2).andExpect { status { isOk() } }
    }

    @Test
    fun `an override change after the review does not make a draft outdated`() {
        val slug = newRuleset()
        publish(importRulebook(slug, 1)).andExpect { status { isOk() } }
        val draft = importRulebook(slug, 2)
        putOverride(slug, "core.2.2", "Planting clarified.").andExpect { status { isOk() } }
        publish(draft, reviewedRelease = 1).andExpect { status { isOk() } }
    }

    @Test
    fun `a document that seems to be in another language than the ruleset gets a warning`() {
        val french = csv("file", "cards-fr.csv")
        val english = rulesetWithLanguage("english")
        val mismatch = importDetails(upload(english, "lumen-orchard-cards", "Cartes", french, csv("effects", "effects-v1.csv")).parsed())
        val warning = mismatch["warnings"].items().single { it["code"].asString() == "LANGUAGE_MISMATCH" }
        assertThat(warning["detail"].asString()).isEqualTo("The text looks like french, but it will be searched as english")
        assertThat(warning["ruleKey"].isNull).isTrue()

        val matching =
            importDetails(
                upload(rulesetWithLanguage("french"), "lumen-orchard-cards", "Cartes", french, csv("effects", "effects-v1.csv")).parsed(),
            )
        assertThat(matching["warnings"].items().map { it["code"].asString() }).doesNotContain("LANGUAGE_MISMATCH")
        val rulebook = importDetails(importRulebook(english, 1))
        assertThat(rulebook["warnings"].items().map { it["code"].asString() }).doesNotContain("LANGUAGE_MISMATCH")
    }
}
