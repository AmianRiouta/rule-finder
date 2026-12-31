package io.github.amianriouta.rulefinder.ruleset.controller

import io.github.amianriouta.rulefinder.IntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class RulesetIsolationIT : IntegrationTest() {
    @Test
    fun `rulesets do not share imports, publications or overrides`() {
        val first = newRuleset("first")
        val second = newRuleset("second")

        publish(importRulebook(first, 1)).andExpect { status { isOk() } }
        // The same file may be imported into another ruleset.
        val draft = importRulebook(second, 1)
        rule(second, "core.1.1").andExpect { status { isNotFound() } }
        assertThat(diff(draft).items().map { it["change"].asString() }.distinct()).containsExactly("ADDED")

        publish(draft).andExpect { status { isOk() } }
        putOverride(first, "core.1.1", "Only in the first ruleset.").andExpect { status { isOk() } }
        assertThat(rule(first, "core.1.1").body()["body"].asString()).isEqualTo("Only in the first ruleset.")
        assertThat(rule(second, "core.1.1").body()["overridden"].asBoolean()).isFalse()

        // A new edition in one ruleset leaves the other untouched.
        publish(importRulebook(second, 2)).andExpect { status { isOk() } }
        rule(second, "core.3.3").andExpect { status { isNotFound() } }
        rule(first, "core.3.3").andExpect { status { isOk() } }
    }
}
