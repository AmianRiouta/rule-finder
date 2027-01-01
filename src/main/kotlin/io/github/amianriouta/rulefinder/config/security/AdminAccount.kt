package io.github.amianriouta.rulefinder.config.security

import org.springframework.security.core.userdetails.User
import org.springframework.security.core.userdetails.UserDetailsService
import org.springframework.security.provisioning.InMemoryUserDetailsManager

/**
 * The single account of the admin interface, from the environment. Only a BCrypt hash of its password is
 * known to the application. Without a username and a hash there is no account, and nobody can sign in.
 */
object AdminAccount {
    private val BCRYPT = Regex("^\\$2[aby]?\\$\\d{2}\\$[./A-Za-z0-9]{53}$")

    fun users(properties: AdminUiProperties): UserDetailsService {
        val username = properties.username.trim()
        val hash = properties.passwordHash.trim()
        if (username.isEmpty() && hash.isEmpty()) return InMemoryUserDetailsManager()
        require(username.isNotEmpty() && hash.isNotEmpty()) {
            "Set both RULEFINDER_ADMIN_UI_USERNAME and RULEFINDER_ADMIN_UI_PASSWORD_HASH, or neither"
        }
        require(BCRYPT.matches(hash)) { "RULEFINDER_ADMIN_UI_PASSWORD_HASH must be a BCrypt hash (see the README), not a password" }
        return InMemoryUserDetailsManager(
            User
                .withUsername(username)
                .password(hash)
                .roles(Role.ADMIN.name)
                .build(),
        )
    }

    fun isConfigured(properties: AdminUiProperties) = properties.username.isNotBlank()
}
