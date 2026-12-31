package io.github.amianriouta.rulefinder.ask.util

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class RateLimiterTest {
    private class MutableClock(
        var now: Instant = Instant.parse("2026-01-01T00:00:00Z"),
    ) : Clock() {
        override fun getZone() = ZoneOffset.UTC

        override fun withZone(zone: java.time.ZoneId?) = this

        override fun instant() = now
    }

    @Test
    fun `allows the limit per window and client, then tells how long to wait`() {
        val clock = MutableClock()
        val limiter = RateLimiter(2, Duration.ofMinutes(1), clock)
        assertThat(limiter.acquire("a")).isNull()
        assertThat(limiter.acquire("a")).isNull()
        assertThat(limiter.acquire("b")).isNull()
        clock.now = clock.now.plusSeconds(20)
        assertThat(limiter.acquire("a")).isEqualTo(40)
        clock.now = clock.now.plusSeconds(40)
        assertThat(limiter.acquire("a")).isNull()
    }
}
