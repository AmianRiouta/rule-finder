package io.github.amianriouta.rulefinder.ingestion.parser.csv

import io.github.amianriouta.rulefinder.ingestion.parser.WarningCode
import io.github.amianriouta.rulefinder.ingestion.profile.CsvColumns
import io.github.amianriouta.rulefinder.ingestion.profile.CsvConfig
import io.github.amianriouta.rulefinder.ingestion.profile.CsvJoin
import io.github.amianriouta.rulefinder.ingestion.profile.ReferenceConfig
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class CsvRuleParserTest {
    private val config =
        CsvConfig(
            delimiter = ';',
            columns = CsvColumns(key = "id", title = "name", body = "text", section = "kind"),
            attributes = mapOf("cost" to "cost"),
            html = true,
            joins = listOf(CsvJoin(part = "effects", on = "card_id", attribute = "effects", appendToBody = "{timing}: {effect}")),
        )

    private val cards =
        """
        id;name;kind;cost;text;related
        moth;Lantern Moth;Creature;2;"<p>Drawn to <b>light</b>.</p><p>Stays.</p>";pear
        pear;Glow Pear;Fruit;;"Ripens &amp; glows.<script>steal()</script><style>p{}</style>";
        """.trimIndent()

    private val effects =
        """
        card_id;timing;effect
        moth;When played;Move a lantern.
        ghost;Never;Matches no card.
        """.trimIndent()

    @Test
    fun `reads rows with column mapping, attributes, joins and references`() {
        val result =
            CsvRuleParser(config, ReferenceConfig(column = "related"))
                .parse(mapOf("file" to cards.toByteArray(), "effects" to effects.toByteArray()))
        val moth = result.rules.first()
        assertThat(moth.sourceKey).isEqualTo("moth")
        assertThat(moth.title).isEqualTo("Lantern Moth")
        assertThat(moth.section).isEqualTo("Creature")
        assertThat(moth.body).isEqualTo("Drawn to light.\nStays.\nWhen played: Move a lantern.")
        assertThat(moth.attributes).containsEntry("cost", "2")
        assertThat(moth.attributes["effects"]).isEqualTo(listOf(mapOf("timing" to "When played", "effect" to "Move a lantern.")))
        assertThat(moth.explicitReferences).containsExactly("pear")
        assertThat(result.rules[1].attributes).doesNotContainKey("cost")
        assertThat(result.warnings.single().code).isEqualTo(WarningCode.UNMATCHED_JOIN_ROW)
    }

    @Test
    fun `strips HTML safely, dropping scripts and decoding entities`() {
        val pear = CsvRuleParser(config).parse(mapOf("file" to cards.toByteArray(), "effects" to effects.toByteArray())).rules[1]
        assertThat(pear.body).isEqualTo("Ripens & glows.")
        assertThat(HtmlText.strip("<img src=x onerror=alert(1)>Plain <a href='javascript:x'>link</a>")).isEqualTo("Plain link")
        assertThat(HtmlText.strip("No markup here")).isEqualTo("No markup here")
    }

    @Test
    fun `honours the configured encoding and delimiter`() {
        val latin = CsvConfig(delimiter = '\t', encoding = "ISO-8859-1", columns = CsvColumns(title = "title", body = "body"))
        val bytes = "title\tbody\nCafé\tUn rôle très précis.\n".toByteArray(Charsets.ISO_8859_1)
        val rule = CsvRuleParser(latin).parse(mapOf("file" to bytes)).rules.single()
        assertThat(rule.title).isEqualTo("Café")
        assertThat(rule.body).isEqualTo("Un rôle très précis.")
    }

    @Test
    fun `rejects invalid encodings, missing columns and missing parts`() {
        val utf8 = CsvConfig(columns = CsvColumns(title = "title", body = "body"))
        assertThatThrownBy { CsvRuleParser(utf8).parse(mapOf("file" to byteArrayOf(0x74, 0x69, 0xFF.toByte(), 0x0A))) }
            .isInstanceOf(CsvParseException::class.java)
        assertThatThrownBy { CsvRuleParser(utf8).parse(mapOf("file" to "title,other\na,b\n".toByteArray())) }
            .isInstanceOf(CsvParseException::class.java)
            .hasMessageContaining("body")
        assertThatThrownBy { CsvRuleParser(config).parse(mapOf("file" to cards.toByteArray())) }
            .isInstanceOf(CsvParseException::class.java)
            .hasMessageContaining("effects")
    }
}
