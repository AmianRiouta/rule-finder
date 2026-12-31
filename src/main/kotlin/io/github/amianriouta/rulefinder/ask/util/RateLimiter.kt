package io.github.amianriouta.rulefinder.ask.util

import java.time.Clock
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

/** Allows a number of requests per client and fixed window; the result tells how long to wait otherwise. */
class RateLimiter(
    private val limit: Int,
    private val window: Duration = Duration.ofMinutes(1),
    private val clock: Clock = Clock.systemUTC(),
) {
    private data class Window(
        val start: Long,
        val count: Int,
    )

    private val windows = ConcurrentHashMap<String, Window>()

    /** @return null when allowed, otherwise the seconds to wait. */
    fun acquire(client: String): Long? {
        val now = clock.millis()
        val windowMillis = window.toMillis()
        val updated =
            windows.compute(client) { _, current ->
                when {
                    current == null || now - current.start >= windowMillis -> Window(now, 1)
                    else -> current.copy(count = current.count + 1)
                }
            }!!
        if (updated.count <= limit) return null
        return ((updated.start + windowMillis - now + 999) / 1000).coerceAtLeast(1)
    }
}
