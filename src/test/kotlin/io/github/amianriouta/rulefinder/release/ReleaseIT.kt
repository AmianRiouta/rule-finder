package io.github.amianriouta.rulefinder.release

import io.github.amianriouta.rulefinder.IntegrationTest
import io.github.amianriouta.rulefinder.config.db.generated.routines.references.releaseRule
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.BATCH_ACTIVITY
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.CURRENT_RULE
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.IMPORT_BATCH
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULESET
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULESET_RELEASE
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULE_OVERRIDE_REVISION
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.RULE_VERSION
import io.github.amianriouta.rulefinder.config.db.generated.tables.references.SOURCE_DOCUMENT
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

class ReleaseIT : IntegrationTest() {
    @Autowired
    private lateinit var dsl: DSLContext

    @Autowired
    private lateinit var dataSource: DataSource

    private data class Release(
        val number: Int,
        val cause: String,
        val batchId: Long?,
        val ruleKey: String?,
    )

    /** The effective content of a rule, as a client sees it. */
    private data class Effective(
        val key: String,
        val scope: String,
        val title: String,
        val body: String,
        val page: Int?,
        val sourceVersion: String?,
        val overridden: Boolean,
        val stale: Boolean,
        val hash: String,
    )

    private fun rulesetId(slug: String): Long =
        dsl
            .select(RULESET.ID)
            .from(RULESET)
            .where(RULESET.SLUG.eq(slug))
            .fetchSingle(RULESET.ID)!!

    private fun releases(slug: String): List<Release> =
        dsl
            .selectFrom(RULESET_RELEASE)
            .where(RULESET_RELEASE.RULESET_ID.eq(rulesetId(slug)))
            .orderBy(RULESET_RELEASE.NUMBER)
            .fetch { Release(it.number, it.cause, it.batchId, it.ruleKey) }

    private fun current(slug: String): Map<String, Effective> =
        dsl
            .selectFrom(CURRENT_RULE)
            .where(CURRENT_RULE.RULESET_ID.eq(rulesetId(slug)))
            .fetch {
                Effective(
                    it.ruleKey!!,
                    it.scope!!,
                    it.title!!,
                    it.body!!,
                    it.page,
                    it.sourceVersion,
                    it.overridden!!,
                    it.overrideStale!!,
                    it.effectiveHash!!,
                )
            }.associateBy { it.key }

    private fun rebuilt(
        slug: String,
        release: Int,
    ): Map<String, Effective> =
        dsl
            .selectFrom(releaseRule(rulesetId(slug), release))
            .fetch {
                Effective(
                    it.ruleKey!!,
                    it.scope!!,
                    it.title!!,
                    it.body!!,
                    it.page,
                    it.sourceVersion,
                    it.overridden!!,
                    it.overrideStale!!,
                    it.effectiveHash!!,
                )
            }.associateBy { it.key }

    @Test
    fun `each change to the published content creates the next release, and nothing else does`() {
        val slug = newRuleset()
        val rejected = importRulebook(slug, 1)
        reject(rejected).andExpect { status { isOk() } }
        val draft = importRulebook(slug, 2)
        assertThat(releases(slug)).isEmpty()

        publish(draft).andExpect { status { isOk() } }
        putOverride(slug, "core.1.2", "First text.").andExpect { status { isOk() } }
        // The same override again changes nothing.
        putOverride(slug, "core.1.2", "First text.").andExpect { status { isOk() } }
        putOverride(slug, "core.1.2", "Second text.").andExpect { status { isOk() } }
        deleteOverride(slug, "core.1.2").andExpect { status { isNoContent() } }
        // Failures create no release.
        deleteOverride(slug, "core.1.2").andExpect { status { isNotFound() } }
        putOverride(slug, "core.9.9", "No such rule.").andExpect { status { isNotFound() } }
        publish(draft).andExpect { status { isConflict() } }
        publish(rejected).andExpect { status { isConflict() } }

        assertThat(releases(slug)).containsExactly(
            Release(1, "PUBLICATION", draft, null),
            Release(2, "OVERRIDE_CREATED", null, "core.1.2"),
            Release(3, "OVERRIDE_UPDATED", null, "core.1.2"),
            Release(4, "OVERRIDE_DELETED", null, "core.1.2"),
        )
        val revisions =
            dsl
                .selectFrom(RULE_OVERRIDE_REVISION)
                .where(RULE_OVERRIDE_REVISION.RULESET_ID.eq(rulesetId(slug)))
                .orderBy(RULE_OVERRIDE_REVISION.RELEASE_NUMBER)
                .fetch { it.releaseNumber to it.body }
        assertThat(revisions).containsExactly(2 to "First text.", 3 to "Second text.", 4 to null)

        // The import's publication date is the date of its release.
        val publishedAt =
            dsl
                .select(
                    IMPORT_BATCH.PUBLISHED_AT,
                ).from(IMPORT_BATCH)
                .where(IMPORT_BATCH.ID.eq(draft))
                .fetchSingle(IMPORT_BATCH.PUBLISHED_AT)
        val releasedAt =
            dsl
                .select(RULESET_RELEASE.CREATED_AT)
                .from(RULESET_RELEASE)
                .where(RULESET_RELEASE.BATCH_ID.eq(draft))
                .fetchSingle(RULESET_RELEASE.CREATED_AT)
        assertThat(publishedAt).isEqualTo(releasedAt)
    }

    @Test
    fun `a second change waits for the ruleset lock and takes the next number`() {
        val id = rulesetId(newRuleset())
        val pool = Executors.newSingleThreadExecutor()
        dataSource.connection.use { first ->
            first.autoCommit = false
            assertThat(DSL.using(first).fetchValue("SELECT create_release(?, 'OVERRIDE_CREATED', NULL, 'core.1.1')", id)).isEqualTo(1)

            val second =
                CompletableFuture.supplyAsync({
                    dataSource.connection.use {
                        DSL
                            .using(
                                it,
                            ).fetchValue("SELECT create_release(?, 'OVERRIDE_CREATED', NULL, 'core.1.2')", id)
                    }
                }, pool)
            Thread.sleep(300)
            assertThat(second).isNotDone()
            first.commit()
            assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(2)
        }
        pool.shutdown()
    }

    @Test
    fun `concurrent publications and override changes get consecutive numbers without gaps`() {
        val slug = newRuleset()
        publish(importRulebook(slug, 1)).andExpect { status { isOk() } }
        val next = importRulebook(slug, 2)
        val keys = listOf("core.1.1", "core.1.2", "core.2.1", "core.2.2", "core.2.3", "core.3.1", "core.3.2")

        val pool = Executors.newFixedThreadPool(8)
        val tasks =
            keys.map { key -> pool.submit<Int> { putOverride(slug, key, "Corrected $key.").andReturn().response.status } } +
                pool.submit<Int> { publish(next).andReturn().response.status }
        assertThat(tasks.map { it.get(60, TimeUnit.SECONDS) }).containsOnly(200)
        pool.shutdown()

        val releases = releases(slug)
        assertThat(releases.map { it.number }).containsExactlyElementsOf(1..keys.size + 2)
        assertThat(releases.mapNotNull { it.ruleKey }).containsExactlyInAnyOrderElementsOf(keys)
        assertThat(releases.mapNotNull { it.batchId }).hasSize(2)
    }

    @Test
    fun `rulesets are numbered and rebuilt independently`() {
        val first = newRuleset()
        val second = newRuleset()
        publish(importRulebook(first, 1)).andExpect { status { isOk() } }
        publish(importRulebook(second, 2)).andExpect { status { isOk() } }
        putOverride(first, "core.1.2", "Only in the first ruleset.").andExpect { status { isOk() } }
        publish(importRulebook(second, 3)).andExpect { status { isOk() } }

        assertThat(releases(first).map { it.number to it.cause }).containsExactly(1 to "PUBLICATION", 2 to "OVERRIDE_CREATED")
        assertThat(releases(second).map { it.number to it.cause }).containsExactly(1 to "PUBLICATION", 2 to "PUBLICATION")
        assertThat(rebuilt(second, 2)).isEqualTo(current(second))
        assertThat(rebuilt(second, 2).values.map { it.overridden }).containsOnly(false)
        assertThat(rebuilt(first, 1).keys).contains("core.3.3").doesNotContain("core.3.4")
        assertThat(rebuilt(second, 1).keys).contains("core.3.4").doesNotContain("core.3.3")
    }

    @Test
    fun `any past release is rebuilt exactly, overrides included`() {
        val slug = newRuleset()
        val states = mutableListOf<Map<String, Effective>>()

        fun record() {
            states += current(slug)
        }
        publish(importRulebook(slug, 1)).andExpect { status { isOk() } }
        record()
        putOverride(slug, "core.1.2", "Corrected first player.").andExpect { status { isOk() } }
        record()
        putOverride(slug, "core.2.2", "Corrected planting.").andExpect { status { isOk() } }
        record()
        publish(importRulebook(slug, 2)).andExpect { status { isOk() } } // core.1.2 changes: its override is now stale
        record()
        putOverride(slug, "core.1.2", "Corrected first player again.").andExpect { status { isOk() } }
        record()
        deleteOverride(slug, "core.2.2").andExpect { status { isNoContent() } }
        record()
        val cards =
            upload(slug, "lumen-orchard-cards", "Cards", csv("file", "cards-v1.csv"), csv("effects", "effects-v1.csv"), scope = "cards")
                .andExpect { status { isCreated() } }
                .body()["id"]
                .asLong()
        publish(cards).andExpect { status { isOk() } }
        record()

        assertThat(releases(slug)).hasSize(states.size)
        states.forEachIndexed { index, state -> assertThat(rebuilt(slug, index + 1)).describedAs("release ${index + 1}").isEqualTo(state) }

        assertThat(states[3]["core.1.2"]!!.stale).isTrue()
        assertThat(states[4]["core.1.2"]!!.stale).isFalse()
        assertThat(rebuilt(slug, 2)["core.1.2"]!!.body).isEqualTo("Corrected first player.")
        assertThat(rebuilt(slug, 6)["core.2.2"]!!.overridden).isFalse()
    }

    @Test
    fun `a rule unchanged, changed, removed then restored`() {
        val slug = newRuleset()
        val imports = (1..3).map { importRulebook(slug, it).also { id -> publish(id).andExpect { status { isOk() } } } }
        val byRelease = (1..3).map { rebuilt(slug, it) }

        // Unchanged: the same text in every release.
        assertThat(byRelease.map { it["core.2.2"]!!.hash }.distinct()).hasSize(1)
        // Changed in release 2, then kept.
        assertThat(byRelease.map { it["core.1.2"]!!.hash }.distinct()).hasSize(2)
        assertThat(byRelease[1]["core.1.2"]).isEqualTo(byRelease[2]["core.1.2"]!!.copy(sourceVersion = "v2"))
        // Removed in release 2, restored in release 3 with the same text.
        assertThat(byRelease.map { it.containsKey("core.3.3") }).containsExactly(true, false, true)
        assertThat(byRelease[2]["core.3.3"]!!.hash).isEqualTo(byRelease[0]["core.3.3"]!!.hash)
        assertThat(byRelease[2]["core.3.3"]!!.sourceVersion).isEqualTo("v3")

        val activity =
            dsl
                .select(BATCH_ACTIVITY.BATCH_ID, BATCH_ACTIVITY.FIRST_RELEASE, BATCH_ACTIVITY.LAST_RELEASE)
                .from(BATCH_ACTIVITY)
                .where(BATCH_ACTIVITY.RULESET_ID.eq(rulesetId(slug)))
                .orderBy(BATCH_ACTIVITY.FIRST_RELEASE)
                .fetch { Triple(it.value1(), it.value2(), it.value3()) }
        assertThat(activity).containsExactly(Triple(imports[0], 1, 1), Triple(imports[1], 2, 2), Triple(imports[2], 3, null))
    }

    @Test
    fun `published history cannot be updated or deleted`() {
        val slug = newRuleset()
        val superseded = importRulebook(slug, 1)
        publish(superseded).andExpect { status { isOk() } }
        putOverride(slug, "core.1.2", "Corrected.").andExpect { status { isOk() } }
        publish(importRulebook(slug, 2)).andExpect { status { isOk() } }
        val id = rulesetId(slug)
        val document =
            dsl
                .select(
                    IMPORT_BATCH.DOCUMENT_ID,
                ).from(IMPORT_BATCH)
                .where(IMPORT_BATCH.ID.eq(superseded))
                .fetchSingle(IMPORT_BATCH.DOCUMENT_ID)!!

        val forbidden =
            listOf(
                "update release" to
                    {
                        dsl
                            .update(
                                RULESET_RELEASE,
                            ).set(RULESET_RELEASE.CAUSE, "PUBLICATION")
                            .where(RULESET_RELEASE.RULESET_ID.eq(id))
                            .execute()
                    },
                "delete release" to { dsl.deleteFrom(RULESET_RELEASE).where(RULESET_RELEASE.RULESET_ID.eq(id)).execute() },
                "truncate releases" to { dsl.execute("TRUNCATE ruleset_release CASCADE") },
                "update revision" to {
                    dsl
                        .update(
                            RULE_OVERRIDE_REVISION,
                        ).set(RULE_OVERRIDE_REVISION.BODY, "x")
                        .where(RULE_OVERRIDE_REVISION.RULESET_ID.eq(id))
                        .execute()
                },
                "delete revision" to { dsl.deleteFrom(RULE_OVERRIDE_REVISION).where(RULE_OVERRIDE_REVISION.RULESET_ID.eq(id)).execute() },
                "republish superseded import" to {
                    dsl
                        .update(IMPORT_BATCH)
                        .set(IMPORT_BATCH.STATUS, "PUBLISHED")
                        .where(IMPORT_BATCH.ID.eq(superseded))
                        .execute()
                },
                "delete superseded import" to { dsl.deleteFrom(IMPORT_BATCH).where(IMPORT_BATCH.ID.eq(superseded)).execute() },
                "edit superseded rule" to
                    {
                        dsl
                            .update(RULE_VERSION)
                            .set(RULE_VERSION.BODY, "x")
                            .where(RULE_VERSION.BATCH_ID.eq(superseded))
                            .execute()
                    },
                "delete superseded rule" to { dsl.deleteFrom(RULE_VERSION).where(RULE_VERSION.BATCH_ID.eq(superseded)).execute() },
                "edit published document" to
                    {
                        dsl
                            .update(SOURCE_DOCUMENT)
                            .set(SOURCE_DOCUMENT.TITLE, "x")
                            .where(SOURCE_DOCUMENT.ID.eq(document))
                            .execute()
                    },
            )
        forbidden.forEach { (name, change) ->
            assertThatThrownBy { change() }.describedAs(name).hasMessageContaining("append-only")
        }

        // Drafts stay editable until they are published.
        val draft = importRulebook(slug, 3)
        assertThat(dsl.deleteFrom(RULE_VERSION).where(RULE_VERSION.BATCH_ID.eq(draft)).execute()).isPositive()
        assertThat(dsl.deleteFrom(IMPORT_BATCH).where(IMPORT_BATCH.ID.eq(draft)).execute()).isEqualTo(1)
    }
}
