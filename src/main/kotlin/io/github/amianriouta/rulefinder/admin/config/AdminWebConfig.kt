package io.github.amianriouta.rulefinder.admin.config

import io.github.amianriouta.rulefinder.config.security.AdminSecurityConfig
import io.github.amianriouta.rulefinder.config.security.AdminUiProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.servlet.LocaleResolver
import org.springframework.web.servlet.i18n.AcceptHeaderLocaleResolver
import org.springframework.web.servlet.i18n.CookieLocaleResolver
import java.time.Duration
import java.util.Locale

/**
 * Languages of the admin interface: English (the default) and French. A choice made with the language switch
 * is kept in a cookie; otherwise the browser's preferred language is used when supported. This only changes
 * the interface: rule content is always shown as imported.
 */
@Configuration
class AdminWebConfig {
    @Bean
    fun localeResolver(properties: AdminUiProperties): LocaleResolver {
        val browser =
            AcceptHeaderLocaleResolver().apply {
                supportedLocales = SUPPORTED
                setDefaultLocale(DEFAULT)
            }
        return CookieLocaleResolver(COOKIE).apply {
            setDefaultLocaleFunction { browser.resolveLocale(it) }
            setCookiePath(AdminSecurityConfig.ROOT)
            setCookieMaxAge(Duration.ofDays(365))
            setCookieHttpOnly(true)
            setCookieSecure(properties.secureCookie)
            setCookieSameSite("Strict")
        }
    }

    companion object {
        const val COOKIE = "RULEFINDER_ADMIN_LANG"
        val DEFAULT: Locale = Locale.ENGLISH
        val SUPPORTED: List<Locale> = listOf(Locale.ENGLISH, Locale.FRENCH)

        /** A supported language from a tag such as `fr`, or null. */
        fun supported(tag: String?): Locale? = SUPPORTED.firstOrNull { it.language == tag }
    }
}
