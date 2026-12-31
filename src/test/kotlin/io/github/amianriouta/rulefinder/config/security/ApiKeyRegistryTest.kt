package io.github.amianriouta.rulefinder.config.security

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class ApiKeyRegistryTest {
    private val reader = "r".repeat(32)
    private val admin = "a".repeat(40)
    private val registry = ApiKeyRegistry(mapOf(Role.READER to listOf(reader), Role.ADMIN to listOf(admin, "")))

    @Test
    fun `resolves each key to its role`() {
        assertThat(registry.roleOf(reader)).isEqualTo(Role.READER)
        assertThat(registry.roleOf(admin)).isEqualTo(Role.ADMIN)
    }

    @Test
    fun `rejects unknown keys and prefixes of valid keys`() {
        assertThat(registry.roleOf("nope")).isNull()
        assertThat(registry.roleOf(admin.dropLast(1))).isNull()
        assertThat(registry.roleOf("")).isNull()
    }

    @Test
    fun `ignores blank entries and trims whitespace`() {
        val trimmed = ApiKeyRegistry(mapOf(Role.READER to listOf(" $reader ", " ")))
        assertThat(trimmed.roleOf(reader)).isEqualTo(Role.READER)
        assertThat(ApiKeyRegistry(emptyMap()).isEmpty).isTrue()
    }

    @Test
    fun `refuses short or duplicated keys`() {
        assertThatThrownBy { ApiKeyRegistry(mapOf(Role.READER to listOf("short"))) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { ApiKeyRegistry(mapOf(Role.READER to listOf(reader), Role.ADMIN to listOf(reader))) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }
}
