package io.github.amianriouta.rulefinder.config.security

import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.http.HttpHeaders
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.authentication.AuthenticationProvider
import org.springframework.security.authentication.BadCredentialsException
import org.springframework.security.core.Authentication
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.web.authentication.AuthenticationConverter

// Authentication only: turns a key into a principal with a role. What each role may do is decided
// in SecurityConfig, so another authentication mechanism (such as OpenID Connect) can replace this one.

@ConfigurationProperties("rulefinder.config.security")
data class ApiKeyProperties(
    val readerKeys: List<String> = emptyList(),
    val adminKeys: List<String> = emptyList(),
)

/** Before authentication the credentials hold the raw key; afterwards they are erased. */
class ApiKeyAuthenticationToken private constructor(
    private var key: String?,
    private val role: Role?,
) : AbstractAuthenticationToken(role?.let { listOf(SimpleGrantedAuthority("ROLE_${it.name}")) } ?: emptyList()) {
    init {
        isAuthenticated = role != null
    }

    override fun getCredentials(): Any? = key

    override fun getPrincipal(): Any = role?.let { "api-key:${it.name.lowercase()}" } ?: "api-key"

    override fun eraseCredentials() {
        key = null
        super.eraseCredentials()
    }

    override fun toString(): String = "ApiKeyAuthenticationToken(role=$role)"

    companion object {
        fun unauthenticated(key: String) = ApiKeyAuthenticationToken(key, null)

        fun authenticated(role: Role) = ApiKeyAuthenticationToken(null, role)
    }
}

/** Reads `Authorization: Bearer <key>`. Returns null when the header is absent, so the request stays anonymous. */
class ApiKeyAuthenticationConverter : AuthenticationConverter {
    override fun convert(request: HttpServletRequest): Authentication? {
        val header = request.getHeader(HttpHeaders.AUTHORIZATION) ?: return null
        if (!header.startsWith(BEARER, ignoreCase = true)) return null
        val key = header.substring(BEARER.length).trim()
        if (key.isEmpty()) throw BadCredentialsException("Empty API key")
        return ApiKeyAuthenticationToken.unauthenticated(key)
    }

    private companion object {
        const val BEARER = "Bearer "
    }
}

class ApiKeyAuthenticationProvider(
    private val registry: ApiKeyRegistry,
) : AuthenticationProvider {
    override fun authenticate(authentication: Authentication): Authentication {
        val key = authentication.credentials as? String ?: throw BadCredentialsException("Missing API key")
        val role = registry.roleOf(key) ?: throw BadCredentialsException("Invalid API key")
        return ApiKeyAuthenticationToken.authenticated(role)
    }

    override fun supports(authentication: Class<*>): Boolean = ApiKeyAuthenticationToken::class.java.isAssignableFrom(authentication)
}
