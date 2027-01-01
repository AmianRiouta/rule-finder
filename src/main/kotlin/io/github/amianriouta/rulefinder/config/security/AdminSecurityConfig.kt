package io.github.amianriouta.rulefinder.config.security

import jakarta.servlet.http.HttpServletRequest
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.annotation.Order
import org.springframework.http.HttpStatus
import org.springframework.security.authentication.ProviderManager
import org.springframework.security.authentication.dao.DaoAuthenticationProvider
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.invoke
import org.springframework.security.core.userdetails.UserDetailsService
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.security.web.AuthenticationEntryPoint
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.AuthenticationFailureHandler
import org.springframework.security.web.authentication.AuthenticationSuccessHandler
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter

/**
 * The admin web interface has its own filter chain, separate from the REST API: form login, a session cookie
 * and CSRF protection, for the ADMIN role only. API keys are not read here, and the API chain never reads the
 * session, so neither credential opens the other side.
 */
@Configuration
class AdminSecurityConfig {
    private val log = LoggerFactory.getLogger(javaClass)

    /** Also keeps Spring Boot from creating a default user with a generated password. */
    @Bean
    fun adminUsers(properties: AdminUiProperties): UserDetailsService =
        AdminAccount.users(properties).also {
            if (!AdminAccount.isConfigured(properties)) log.warn("No admin account configured: nobody can sign in to /admin")
        }

    @Bean
    fun loginThrottle(properties: AdminUiProperties) = LoginThrottle(properties.maxLoginFailures, properties.loginLockout)

    @Bean
    @Order(1)
    fun adminFilterChain(
        http: HttpSecurity,
        adminUsers: UserDetailsService,
        loginThrottle: LoginThrottle,
    ): SecurityFilterChain {
        val provider = DaoAuthenticationProvider(adminUsers).apply { setPasswordEncoder(BCryptPasswordEncoder()) }
        http {
            securityMatcher("$ROOT/**")
            authenticationManager = ProviderManager(provider)
            authorizeHttpRequests {
                authorize(LOGIN, permitAll)
                authorize(LANGUAGE, permitAll)
                // The sign-in page's assets: the application's own files and htmx. Other WebJars on the
                // classpath (such as the API documentation's) are not served from here at all.
                authorize("$ROOT/assets/webjars/htmx.org/**", permitAll)
                authorize("$ROOT/assets/webjars/**", denyAll)
                authorize("$ROOT/assets/*", permitAll)
                authorize(anyRequest, hasRole(Role.ADMIN.name))
            }
            formLogin {
                loginPage = LOGIN
                loginProcessingUrl = LOGIN
                authenticationSuccessHandler =
                    SavedRequestAwareAuthenticationSuccessHandler().let { redirect ->
                        redirect.setDefaultTargetUrl(ROOT)
                        redirect.setAlwaysUseDefaultTargetUrl(false)
                        AuthenticationSuccessHandler { request, response, authentication ->
                            loginThrottle.recordSuccess(request.remoteAddr, authentication.name)
                            redirect.onAuthenticationSuccess(request, response, authentication)
                        }
                    }
                authenticationFailureHandler =
                    SimpleUrlAuthenticationFailureHandler("$LOGIN?error").let { redirect ->
                        AuthenticationFailureHandler { request, response, exception ->
                            loginThrottle.recordFailure(request.remoteAddr, request.getParameter(LoginThrottle.USERNAME))
                            redirect.onAuthenticationFailure(request, response, exception)
                        }
                    }
            }
            logout {
                logoutUrl = "$ROOT/logout"
                logoutSuccessUrl = "$LOGIN?logout"
                deleteCookies(SESSION_COOKIE)
            }
            exceptionHandling { authenticationEntryPoint = htmxAwareEntryPoint() }
            headers {
                contentSecurityPolicy { policyDirectives = CONTENT_SECURITY_POLICY }
                frameOptions { deny = true }
                referrerPolicy { policy = ReferrerPolicyHeaderWriter.ReferrerPolicy.SAME_ORIGIN }
            }
            addFilterBefore<UsernamePasswordAuthenticationFilter>(loginThrottle.filter(LOGIN, "$LOGIN?locked"))
        }
        return http.build()
    }

    /** A page gets redirected to the login page; an htmx request gets 401 and tells htmx to go there. */
    private fun htmxAwareEntryPoint(): AuthenticationEntryPoint {
        val page = LoginUrlAuthenticationEntryPoint(LOGIN)
        return AuthenticationEntryPoint { request, response, exception ->
            if (isHtmx(request)) {
                response.status = HttpStatus.UNAUTHORIZED.value()
                response.setHeader("HX-Redirect", request.contextPath + LOGIN)
            } else {
                page.commence(request, response, exception)
            }
        }
    }

    private fun isHtmx(request: HttpServletRequest) = request.getHeader("HX-Request") == "true"

    companion object {
        const val ROOT = "/admin"
        const val LOGIN = "$ROOT/login"
        const val LANGUAGE = "$ROOT/language"
        const val SESSION_COOKIE = "RULEFINDER_ADMIN_SESSION"

        /** Only the application's own scripts and styles: imported text can never run as code. */
        const val CONTENT_SECURITY_POLICY =
            "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; " +
                "form-action 'self'; frame-ancestors 'none'; base-uri 'none'; object-src 'none'"
    }
}
