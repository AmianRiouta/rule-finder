package io.github.amianriouta.rulefinder.ingestion.profile

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class ImportProfileLoaderTest {
    @Test
    fun `loads the committed example profiles`() {
        val loader = ImportProfileLoader(listOf(Path.of("examples/profiles")))
        assertThat(loader.names()).contains("lumen-orchard-rulebook", "lumen-orchard-cards")
        val cards = loader.load("lumen-orchard-cards")!!
        assertThat(cards.format).isEqualTo(ImportProfile.Format.CSV)
        assertThat(
            cards.csv!!
                .joins
                .single()
                .part,
        ).isEqualTo("effects")
        assertThat(loader.load("lumen-orchard-rulebook")!!.key.strategy).isEqualTo(KeyStrategy.NUMBER)
    }

    @Test
    fun `rejects unknown properties, invalid patterns and unsafe names`(
        @TempDir dir: Path,
    ) {
        val loader = ImportProfileLoader(listOf(dir))
        Files.writeString(dir.resolve("typo.yml"), "format: pdf\npdf:\n  headings: []\n  colums: 2\n")
        assertThatThrownBy { loader.load("typo") }.isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("colums")

        Files.writeString(
            dir.resolve("no-title.yml"),
            "format: pdf\npdf:\n  headings:\n    - pattern: '^(?<number>\\d+)$'\n      role: rule\n",
        )
        assertThatThrownBy { loader.load("no-title") }.isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("title")

        Files.writeString(
            dir.resolve("wrong-key.yml"),
            "format: pdf\nkey:\n  strategy: column\npdf:\n  headings:\n    - pattern: '^(?<title>.+)$'\n      role: rule\n",
        )
        assertThatThrownBy { loader.load("wrong-key") }.isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("csv")

        assertThat(loader.load("../etc/passwd")).isNull()
        assertThat(loader.load("missing")).isNull()
    }
}
