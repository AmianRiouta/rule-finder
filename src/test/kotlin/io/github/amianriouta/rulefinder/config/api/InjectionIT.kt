package io.github.amianriouta.rulefinder.config.api

import io.github.amianriouta.rulefinder.IntegrationTest
import io.github.amianriouta.rulefinder.TEST_ADMIN_KEY
import io.github.amianriouta.rulefinder.TEST_READER_KEY
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import javax.sql.DataSource

/** Hostile input through every entry point: path variables, parameters, JSON bodies and uploaded files. */
class InjectionIT : IntegrationTest() {
    @Autowired
    private lateinit var dataSource: DataSource

    private val sql = "x'; DROP TABLE ruleset; --"
    private val script = "<script>alert(1)</script>"

    private fun tables(): Set<String> =
        dataSource.connection.use { c ->
            c.createStatement().use { s ->
                s.executeQuery("SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'").use { rs ->
                    buildSet { while (rs.next()) add(rs.getString(1)) }
                }
            }
        }

    private fun cardsCsv(vararg rows: String) =
        MockMultipartFile(
            "file",
            "cards.csv",
            "text/csv",
            ("id;name;kind;cost;season;text;related\n" + rows.joinToString("\n")).toByteArray(),
        )

    private val noEffects = MockMultipartFile("effects", "effects.csv", "text/csv", "card_id;timing;effect\n".toByteArray())

    @Test
    fun `SQL in path variables and parameters is treated as data`() {
        val before = tables()
        val slug = newRuleset()
        publish(importRulebook(slug, 1)).andExpect { status { isOk() } }

        // Rejected by the request firewall (semicolon) or not found: a client error either way, never a 5xx.
        rule(slug, sql).andExpect { status { is4xxClientError() } }
        rule(sql, "core.1.1").andExpect { status { is4xxClientError() } }
        rule(slug, "core.1.1' OR '1'='1").andExpect { status { isNotFound() } }
        rule(slug, "core.%25").andExpect { status { isBadRequest() } } // encoded percent: refused by the firewall
        mvc.get("/api/v1/admin/imports/1 OR 1=1") { asAdmin() }.andExpect { status { isBadRequest() } }
        upload(slug, "lumen-orchard-rulebook", "t", rulebook(2), scope = sql).andExpect { status { isBadRequest() } }
        upload(slug, sql, "t", rulebook(2)).andExpect { status { isBadRequest() } }
        mvc
            .post("/api/v1/admin/rulesets") {
                asAdmin()
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("slug" to "ok-slug-$sql", "name" to "n"))
            }.andExpect { status { isBadRequest() } }
        mvc
            .post("/api/v1/admin/rulesets") {
                asAdmin()
                contentType = MediaType.APPLICATION_JSON
                content =
                    json.writeValueAsString(
                        mapOf(
                            "slug" to "lang-${System.nanoTime() % 100000}",
                            "name" to "n",
                            "defaultLang" to "english'); DROP TABLE ruleset; --",
                        ),
                    )
            }.andExpect { status { isBadRequest() } }

        assertThat(tables()).containsAll(before)
        rule(slug, "core.1.1").andExpect { status { isOk() } }
    }

    @Test
    fun `hostile text in uploads and overrides is stored verbatim and returned as JSON data`() {
        val slug = newRuleset()
        val title = "Edition $sql $script"
        val id =
            importDetails(
                upload(
                    slug,
                    "lumen-orchard-cards",
                    title,
                    cardsCsv("evil;\"$sql\";Kind;1;x;\"Body $sql\";"),
                    noEffects,
                    version = sql,
                ).parsed(),
            )
        assertThat(id["document"]["title"].asString()).isEqualTo(title)
        assertThat(id["document"]["version"].asString()).isEqualTo(sql)
        publish(id["id"].asLong()).andExpect { status { isOk() } }

        val evil = rule(slug, "card.evil").body()
        assertThat(evil["title"].asString()).isEqualTo(sql)
        assertThat(evil["body"].asString()).isEqualTo("Body $sql")

        val override = "Corrected $script $sql"
        putOverride(slug, "card.evil", override).andExpect {
            status { isOk() }
            content { contentTypeCompatibleWith(MediaType.APPLICATION_JSON) }
            header { string("X-Content-Type-Options", "nosniff") }
        }
        assertThat(rule(slug, "card.evil").body()["body"].asString()).isEqualTo(override)
    }

    @Test
    fun `HTML in CSV cells is reduced to text when the profile asks for it`() {
        val slug = newRuleset()
        val row = "xss;\"<img src=x onerror=alert(1)>Name\";Kind;1;x;\"<b>Bold</b><script>steal()</script><iframe src=//x></iframe> text\";"
        val id =
            upload(
                slug,
                "lumen-orchard-cards",
                "t",
                cardsCsv(row),
                noEffects,
            ).parsed()
        publish(id).andExpect { status { isOk() } }
        val rule = rule(slug, "card.xss").body()
        assertThat(rule["title"].asString()).isEqualTo("Name")
        assertThat(rule["body"].asString()).isEqualTo("Bold text")
    }

    @Test
    fun `control characters are removed from documents and refused in API input`() {
        val slug = newRuleset()
        val controls =
            cardsCsv(
                "ok;Fine;Kind;1;x;\"A long enough body\";",
                "ctl;Bad\u0007Name;Kind;1;x;\"Body\u001Bwith\u0008controls\r\nand a line\";",
            )
        val id = upload(slug, "lumen-orchard-cards", "t", controls, noEffects).parsed()
        publish(id).andExpect { status { isOk() } }
        val rule = rule(slug, "card.ctl").body()
        assertThat(rule["title"].asString()).isEqualTo("BadName")
        assertThat(rule["body"].asString()).isEqualTo("Bodywithcontrols\nand a line")

        // A NUL byte anywhere, even far into the file, marks it as binary.
        val padding = (1..300).joinToString("\n") { "pad$it;Padding;Kind;1;x;\"Padding row number $it\";" }
        upload(slug, "lumen-orchard-cards", "t2", cardsCsv(padding, "nul;N\u0000;Kind;1;x;\"Body\";"), noEffects)
            .andExpect { status { isBadRequest() } }

        putOverride(slug, "card.ok", "Has a \u0000 NUL").andExpect { status { isBadRequest() } }
        putOverride(slug, "card.ok", "Two lines\nare fine").andExpect { status { isOk() } }
        upload(slug, "lumen-orchard-cards", "Title\u0000", cardsCsv("a;b;c;1;x;\"enough text here\";"), noEffects)
            .andExpect { status { isBadRequest() } }
        rule(slug, "card.ok\u0000").andExpect { status { is4xxClientError() } }
    }

    @Test
    fun `line breaks in input cannot forge response headers`() {
        val slug = newRuleset()
        upload(slug, "lumen-orchard-rulebook", "Title\r\nX-Injected: yes", rulebook(1)).andExpect {
            status { isBadRequest() }
            header { doesNotExist("X-Injected") }
        }
    }

    @Test
    fun `reflected input in errors stays inside a JSON problem detail`() {
        mvc
            .get("/api/v1/rulesets/$script/rules/x") { header(HttpHeaders.AUTHORIZATION, bearer(TEST_READER_KEY)) }
            .andExpect {
                content { contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON) }
                header { string("X-Content-Type-Options", "nosniff") }
            }
        mvc
            .get("/api/v1/rulesets") { header(HttpHeaders.AUTHORIZATION, "Bearer $TEST_ADMIN_KEY\r\nX-Injected: yes") }
            .andExpect { status { is4xxClientError() } }
    }
}
