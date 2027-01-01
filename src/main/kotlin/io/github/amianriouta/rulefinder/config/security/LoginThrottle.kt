package io.github.amianriouta.rulefinder.config.security

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.web.filter.OncePerRequestFilter
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * Limits failed sign-ins, per client address and per username: after too many failures within the lockout
 * period, sign-in is refused, even with the right password, until older failures expire. Kept in memory:
 * a restart clears it.
 */
class LoginThrottle(
    private val maxFailures: Int,
    private val lockout: Duration,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val failures = ConcurrentHashMap<String, List<Instant>>()

    fun isBlocked(
        address: String,
        username: String?,
    ): Boolean = keys(address, username).any { recent(it).size >= maxFailures }

    fun recordFailure(
        address: String,
        username: String?,
    ) {
        val now = clock.instant()
        keys(address, username).forEach { key -> failures.compute(key) { _, times -> fresh(times.orEmpty(), now) + now } }
        if (failures.size > MAX_TRACKED) failures.entries.removeIf { fresh(it.value, now).isEmpty() }
    }

    fun recordSuccess(
        address: String,
        username: String?,
    ) = keys(address, username).forEach { failures.remove(it) }

    private fun recent(key: String) = fresh(failures[key].orEmpty(), clock.instant())

    private fun fresh(
        times: List<Instant>,
        now: Instant,
    ) = times.filter { it.isAfter(now - lockout) }

    private fun keys(
        address: String,
        username: String?,
    ) = listOfNotNull(
        "address:$address",
        username
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.isNotEmpty() }
            ?.let { "user:$it" },
    )

    /** Refuses a sign-in attempt that is over the limit, before the password is checked. */
    fun filter(
        loginUrl: String,
        lockedUrl: String,
    ) = object : OncePerRequestFilter() {
        override fun doFilterInternal(
            request: HttpServletRequest,
            response: HttpServletResponse,
            chain: FilterChain,
        ) {
            if (request.method == "POST" && request.requestURI.removePrefix(request.contextPath) == loginUrl &&
                isBlocked(request.remoteAddr, request.getParameter(USERNAME))
            ) {
                response.sendRedirect(request.contextPath + lockedUrl)
                return
            }
            chain.doFilter(request, response)
        }
    }

    companion object {
        const val USERNAME = "username"
        private const val MAX_TRACKED = 10_000
    }
}
