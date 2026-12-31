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

@ConfigurationProperties("rulefinder.security")
data class ApiKeyProperties(
    val readerKeys: List<String> = emptyList(),
    val adminKeys: List<String> = emptyList(),
)

/** Before authentication the credentials hold the raw key; afterwards they are erased. */
class ApiKeyAuthenticationToken private constructor(
    private var key: String?,
    private val identity: ApiKeyIdentity?,
) : AbstractAuthenticationToken(identity?.let { listOf(SimpleGrantedAuthority("ROLE_${it.role.name}")) } ?: emptyList()) {
    init {
        isAuthenticated = identity != null
    }

    override fun getCredentials(): Any? = key

    /** `api-key:reader-2`: identifies the key for rate limiting without revealing it. */
    override fun getPrincipal(): Any = identity?.let { "api-key:${it.name}" } ?: "api-key"

    override fun eraseCredentials() {
        key = null
        super.eraseCredentials()
    }

    override fun toString(): String = "ApiKeyAuthenticationToken(identity=${identity?.name})"

    companion object {
        fun unauthenticated(key: String) = ApiKeyAuthenticationToken(key, null)

        fun authenticated(identity: ApiKeyIdentity) = ApiKeyAuthenticationToken(null, identity)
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
        val identity = registry.identify(key) ?: throw BadCredentialsException("Invalid API key")
        return ApiKeyAuthenticationToken.authenticated(identity)
    }

    override fun supports(authentication: Class<*>): Boolean = ApiKeyAuthenticationToken::class.java.isAssignableFrom(authentication)
}
