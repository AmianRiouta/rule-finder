package io.github.amianriouta.rulefinder.config.security

import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.annotation.Order
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ProblemDetail
import org.springframework.security.access.hierarchicalroles.RoleHierarchy
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl
import org.springframework.security.authentication.ProviderManager
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.invoke
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.AuthenticationEntryPoint
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.access.AccessDeniedHandler
import org.springframework.security.web.authentication.AuthenticationEntryPointFailureHandler
import org.springframework.security.web.authentication.AuthenticationFilter
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter
import org.springframework.security.web.savedrequest.NullRequestCache
import tools.jackson.databind.json.JsonMapper

@Configuration
class SecurityConfig {
    private val log = LoggerFactory.getLogger(javaClass)

    @Bean
    fun apiKeyRegistry(properties: ApiKeyProperties): ApiKeyRegistry =
        ApiKeyRegistry(mapOf(Role.READER to properties.readerKeys, Role.ADMIN to properties.adminKeys)).also {
            if (it.isEmpty) log.warn("No API key configured: every endpoint except the health check will refuse access")
        }

    /** ADMIN can do everything READER can. */
    @Bean
    fun roleHierarchy(): RoleHierarchy =
        RoleHierarchyImpl
            .withDefaultRolePrefix()
            .role("ADMIN")
            .implies("READER")
            .build()

    /** The REST API: every request that the admin interface's chain does not match. */
    @Bean
    @Order(2)
    fun securityFilterChain(
        http: HttpSecurity,
        registry: ApiKeyRegistry,
        jsonMapper: JsonMapper,
    ): SecurityFilterChain {
        val entryPoint = problemEntryPoint(jsonMapper)
        val apiKeyFilter =
            AuthenticationFilter(ProviderManager(ApiKeyAuthenticationProvider(registry)), ApiKeyAuthenticationConverter())
                .apply {
                    setSuccessHandler { _, _, _ -> }
                    setFailureHandler(AuthenticationEntryPointFailureHandler(entryPoint))
                }
        http {
            csrf { disable() }
            httpBasic { disable() }
            formLogin { disable() }
            logout { disable() }
            requestCache { requestCache = NullRequestCache() }
            sessionManagement { sessionCreationPolicy = SessionCreationPolicy.STATELESS }
            addFilterBefore<BasicAuthenticationFilter>(apiKeyFilter)
            exceptionHandling {
                authenticationEntryPoint = entryPoint
                accessDeniedHandler = problemAccessDeniedHandler(jsonMapper)
            }
            authorizeHttpRequests {
                authorize("/actuator/health", permitAll)
                authorize("/actuator/health/**", permitAll)
                authorize("/error", permitAll)
                authorize("/api/v1/admin/**", hasRole(Role.ADMIN.name))
                authorize("/api/v1/**", hasRole(Role.READER.name))
                authorize("/v3/api-docs/**", hasRole(Role.READER.name))
                authorize("/swagger-ui/**", hasRole(Role.READER.name))
                authorize("/swagger-ui.html", hasRole(Role.READER.name))
                authorize(anyRequest, denyAll)
            }
        }
        return http.build()
    }

    private fun problemEntryPoint(jsonMapper: JsonMapper) =
        AuthenticationEntryPoint { _, response, _ ->
            response.setHeader("WWW-Authenticate", "Bearer")
            writeProblem(jsonMapper, response, HttpStatus.UNAUTHORIZED, "A valid API key is required")
        }

    private fun problemAccessDeniedHandler(jsonMapper: JsonMapper) =
        AccessDeniedHandler { _, response, _ ->
            writeProblem(jsonMapper, response, HttpStatus.FORBIDDEN, "This API key does not grant access to this resource")
        }

    private fun writeProblem(
        jsonMapper: JsonMapper,
        response: HttpServletResponse,
        status: HttpStatus,
        detail: String,
    ) {
        response.status = status.value()
        response.contentType = MediaType.APPLICATION_PROBLEM_JSON_VALUE
        jsonMapper.writeValue(response.outputStream, ProblemDetail.forStatusAndDetail(status, detail))
    }
}
