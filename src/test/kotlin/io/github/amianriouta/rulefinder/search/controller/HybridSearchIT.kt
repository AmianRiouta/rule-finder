package io.github.amianriouta.rulefinder.search.controller

import io.github.amianriouta.rulefinder.IntegrationTest
import io.github.amianriouta.rulefinder.TEST_READER_KEY
import io.github.amianriouta.rulefinder.config.ai.AiProperties
import io.github.amianriouta.rulefinder.fixtures.FakeEmbeddingModel
import io.github.amianriouta.rulefinder.ruleset.service.RulesetService
import io.github.amianriouta.rulefinder.search.repository.EmbeddingRepository
import io.github.amianriouta.rulefinder.search.service.EmbeddingDimensionValidator
import io.github.amianriouta.rulefinder.search.service.EmbeddingService
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.DefaultApplicationArguments
import org.springframework.http.HttpHeaders
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.get
import tools.jackson.databind.JsonNode

// The fake model's bag-of-words vectors are less similar than real embeddings: lower the threshold.
@TestPropertySource(properties = ["rulefinder.search.vector-similarity=0.2"])
class HybridSearchIT : IntegrationTest() {
    @Autowired
    private lateinit var model: FakeEmbeddingModel

    @Autowired
    private lateinit var embeddings: EmbeddingService

    @Autowired
    private lateinit var repository: EmbeddingRepository

    @Autowired
    private lateinit var rulesets: RulesetService

    @Autowired
    private lateinit var properties: AiProperties

    @BeforeEach
    fun resetModel() = model.reset()

    @AfterEach
    fun restoreModel() = model.reset()

    /** Vectors are shared by all rulesets, so each test uses texts no other test has embedded. */
    private val nonce = "n${System.nanoTime()}"

    private fun cards(vararg rows: Pair<String, String>): MockMultipartFile {
        val lines = rows.joinToString("\n") { (id, text) -> "$id;Card $id;Kind;1;x;\"$text $nonce\";" }
        return MockMultipartFile("file", "cards.csv", "text/csv", ("id;name;kind;cost;season;text;related\n$lines").toByteArray())
    }

    private val noEffects = MockMultipartFile("effects", "effects.csv", "text/csv", "card_id;timing;effect\n".toByteArray())

    private fun importCards(
        slug: String,
        vararg rows: Pair<String, String>,
    ): Long =
        upload(slug, "lumen-orchard-cards", "Cards", cards(*rows), noEffects)
            .andExpect { status { isCreated() } }
            .body()["id"]
            .asLong()

    private fun missing(slug: String) = repository.missingForPublished(embeddings.modelName, 1000, rulesets.get(slug).id).size

    private fun search(
        slug: String,
        q: String,
    ): JsonNode =
        mvc
            .get("/api/v1/rulesets/$slug/search") {
                header(HttpHeaders.AUTHORIZATION, bearer(TEST_READER_KEY))
                param("q", q)
            }.andExpect { status { isOk() } }
            .body()

    private fun vectorHits(response: JsonNode) =
        response["results"]
            .items()
            .filter { hit -> hit["matchedBy"].items().any { it.asString() == "VECTOR" } }
            .map { it["key"].asString() }

    private val orchard =
        arrayOf(
            "harvest" to "Collect every ripe fruit from the orchard and keep the fruit in your basket",
            "lantern" to "Light a lantern to guard the plots during the night",
            "water" to "Pour water on a seedling so that it grows faster",
        )

    @Test
    fun `publication embeds each effective text once, and unchanged texts are never embedded again`() {
        val slug = newRuleset()
        publish(importCards(slug, *orchard)).andExpect { status { isOk() } }
        assertThat(model.embedded).hasSize(3)
        assertThat(missing(slug)).isZero()

        // The same texts in another ruleset reuse the stored vectors.
        val other = newRuleset()
        publish(importCards(other, *orchard)).andExpect { status { isOk() } }
        assertThat(model.embedded).hasSize(3)

        // A new edition embeds only the text that changed.
        val changed = arrayOf(orchard[0], orchard[1], "water" to "Pour water on a seedling twice so that it grows faster")
        publish(importCards(slug, *changed)).andExpect { status { isOk() } }
        assertThat(model.embedded).hasSize(4)
        assertThat(model.embedded.last()).contains("twice")
    }

    @Test
    fun `hybrid search finds rules worded differently from the query`() {
        val slug = newRuleset()
        publish(importCards(slug, *orchard)).andExpect { status { isOk() } }

        // "pome" appears in no rule: only the vectors relate it to "fruit".
        val response = search(slug, "pome")
        assertThat(response["degraded"].asBoolean()).isFalse()
        assertThat(vectorHits(response)).first().isEqualTo("card.harvest")
        assertThat(response["results"][0]["matchedBy"].items().map { it.asString() }).containsExactly("VECTOR")

        // A rule found by several methods ranks first.
        val both = search(slug, "lantern night")
        assertThat(both["results"][0]["key"].asString()).isEqualTo("card.lantern")
        assertThat(both["results"][0]["matchedBy"].items().map { it.asString() }).contains("FULL_TEXT", "VECTOR")
    }

    @Test
    fun `when the model is down, publication succeeds, search falls back and the backfill completes later`() {
        val slug = newRuleset()
        model.available = false
        publish(importCards(slug, *orchard)).andExpect { status { isOk() } }
        assertThat(missing(slug)).isEqualTo(3)

        val fallback = search(slug, "fruit")
        assertThat(fallback["degraded"].asBoolean()).isTrue()
        assertThat(fallback["results"].items().map { it["key"].asString() }).contains("card.harvest")
        assertThat(vectorHits(fallback)).isEmpty()

        model.available = true
        assertThat(embeddings.backfill()).isTrue()
        assertThat(missing(slug)).isZero()
        assertThat(vectorHits(search(slug, "pome"))).contains("card.harvest")
    }

    @Test
    fun `a slow model does not hold up the search`() {
        val slug = newRuleset()
        publish(importCards(slug, *orchard)).andExpect { status { isOk() } }
        model.delayMillis = 3_000
        val started = System.nanoTime()
        val response = search(slug, "fruit")
        assertThat((System.nanoTime() - started) / 1_000_000).isLessThan(2_500)
        assertThat(response["degraded"].asBoolean()).isTrue()
        assertThat(response["results"].size()).isPositive()
    }

    @Test
    fun `an override is embedded and searched by its meaning`() {
        val slug = newRuleset()
        publish(importCards(slug, *orchard)).andExpect { status { isOk() } }
        assertThat(vectorHits(search(slug, "beginning"))).doesNotContain("card.water")

        putOverride(slug, "card.water", "Prepare the seedling bed before you pour water $nonce").andExpect { status { isOk() } }
        assertThat(missing(slug)).isZero()
        assertThat(vectorHits(search(slug, "beginning"))).first().isEqualTo("card.water")
    }

    @Test
    fun `the startup check refuses a configured dimension that differs from the column`() {
        val wrong = properties.copy(embedding = properties.embedding.copy(dimensions = 768))
        assertThatThrownBy { EmbeddingDimensionValidator(model, repository, wrong).run(DefaultApplicationArguments()) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("column has 1024 dimensions")
    }
}
