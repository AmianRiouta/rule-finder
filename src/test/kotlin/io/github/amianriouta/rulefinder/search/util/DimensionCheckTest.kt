package io.github.amianriouta.rulefinder.search.util

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class DimensionCheckTest {
    @Test
    fun `passes when configuration, column and model agree`() {
        assertThat(DimensionCheck.verify("m", 1024, 1024) { 1024 }).isNull()
    }

    @Test
    fun `fails with a clear message when the column differs from the configuration`() {
        assertThatThrownBy { DimensionCheck.verify("m", 768, 1024) { 768 } }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("rulefinder.ai.embedding.dimensions is 768")
            .hasMessageContaining("column has 1024")
    }

    @Test
    fun `fails with a clear message when the model output differs`() {
        assertThatThrownBy { DimensionCheck.verify("small-model", 1024, 1024) { 384 } }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("'small-model' produces 384 dimensions")
    }

    @Test
    fun `only warns when the model cannot be reached`() {
        val warning = DimensionCheck.verify("m", 1024, 1024) { throw IllegalStateException("connection refused") }
        assertThat(warning).contains("could not be reached")
    }
}
