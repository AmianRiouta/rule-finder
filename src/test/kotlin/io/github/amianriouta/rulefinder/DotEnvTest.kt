package io.github.amianriouta.rulefinder

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class DotEnvTest {
    @Test
    fun `reads keys and values, skipping blank lines and comments`() {
        val values = DotEnv.parse(listOf("# Database", "", "RULEFINDER_DB_USER=rulefinder", "  RULEFINDER_DB_PASSWORD = s3cret  "))
        assertThat(values).containsExactlyInAnyOrderEntriesOf(
            mapOf("RULEFINDER_DB_USER" to "rulefinder", "RULEFINDER_DB_PASSWORD" to "s3cret"),
        )
    }

    @Test
    fun `takes quoted values literally, without the quotes`() {
        val hash = "\$2a\$10\$abcdefghijklmnopqrstuv"
        val values = DotEnv.parse(listOf("HASH='$hash'", "TEXT=\"a # b\" # comment"))
        assertThat(values).containsEntry("HASH", hash).containsEntry("TEXT", "a # b")
    }

    @Test
    fun `accepts export, drops comments after unquoted values, and ignores other lines`() {
        val values = DotEnv.parse(listOf("export KEYS=abc # reader", "EMPTY=", "not a setting", "1BAD=x"))
        assertThat(values).containsExactlyInAnyOrderEntriesOf(mapOf("KEYS" to "abc", "EMPTY" to ""))
    }

    @Test
    fun `a missing file gives no value`(
        @TempDir dir: Path,
    ) {
        assertThat(DotEnv.load(dir.resolve(".env"))).isEmpty()
        Files.writeString(dir.resolve(".env"), "A=1\n")
        assertThat(DotEnv.load(dir.resolve(".env"))).containsExactlyEntriesOf(mapOf("A" to "1"))
    }
}
