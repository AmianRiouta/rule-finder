package io.github.amianriouta.rulefinder.config.security

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties("rulefinder.admin-ui")
data class AdminUiProperties(
    val username: String = "",
    /** A BCrypt hash of the password, never the password itself. */
    val passwordHash: String = "",
    /** Secure cookies (HTTPS only). False only for local development over plain HTTP. */
    val secureCookie: Boolean = true,
    /** Failed sign-ins allowed per client address and per username within [loginLockout]. */
    val maxLoginFailures: Int = 5,
    val loginLockout: Duration = Duration.ofMinutes(15),
)
