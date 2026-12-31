package io.github.amianriouta.rulefinder.ingestion.parser

import io.github.amianriouta.rulefinder.ingestion.profile.CheckConfig
import io.github.amianriouta.rulefinder.ingestion.profile.KeyConfig
import io.github.amianriouta.rulefinder.ingestion.profile.KeyStrategy
import io.github.amianriouta.rulefinder.ingestion.profile.ReferenceConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class RuleKeysTest {
    @Test
    fun `normalization ignores case, accents, spacing and trailing dots`() {
        assertThat(RuleKeys.normalize(" 4.2. ")).isEqualTo("4.2")
        assertThat(RuleKeys.normalize("Night Card")).isEqualTo("night-card")
        assertThat(RuleKeys.normalize("Épée  Rouge!")).isEqualTo("epee-rouge")
        assertThat(RuleKeys.slug("Turn Sequence (Advanced)")).isEqualTo("turn-sequence-advanced")
    }

    @Test
    fun `keys stay the same when a new edition only reformats the document`() {
        val keys = RuleKeys(KeyConfig(KeyStrategy.TITLE, "core."))
        val first = RawRule(section = "Setup", title = "The Orchard Board", body = "Old text.")
        val second = RawRule(section = " setup ", title = "The  orchard board", body = "Completely new text.", page = 7)
        assertThat(keys.keyFor(first)).isEqualTo("core.setup.the-orchard-board").isEqualTo(keys.keyFor(second))

        val numbered = RuleKeys(KeyConfig(KeyStrategy.NUMBER, "core."))
        assertThat(numbered.keyFor(RawRule("A", "Renamed", "x", sourceKey = "2.1")))
            .isEqualTo(numbered.keyFor(RawRule("B", "Title", "y", sourceKey = "2.1.")))
            .isEqualTo("core.2.1")
    }
}
