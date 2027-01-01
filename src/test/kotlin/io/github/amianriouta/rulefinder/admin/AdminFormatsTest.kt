package io.github.amianriouta.rulefinder.admin

import io.github.amianriouta.rulefinder.admin.util.AdminFormats
import io.github.amianriouta.rulefinder.admin.util.ContentLanguage
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.context.i18n.LocaleContextHolder
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Locale

class AdminFormatsTest {
    private val formats = AdminFormats()

    @AfterEach
    fun reset() = LocaleContextHolder.resetLocaleContext()

    @Test
    fun `dates and numbers follow the interface language, times are shown in UTC`() {
        val moment = OffsetDateTime.of(2026, 6, 1, 23, 30, 0, 0, ZoneOffset.ofHours(-2))
        LocaleContextHolder.setLocale(Locale.ENGLISH)
        assertThat(formats.dateTime(moment)).contains("Jun 2, 2026").contains("1:30").endsWith("UTC")
        assertThat(formats.date(LocalDate.of(2026, 6, 1))).isEqualTo("Jun 1, 2026")
        assertThat(formats.number(1234567)).isEqualTo("1,234,567")

        LocaleContextHolder.setLocale(Locale.FRENCH)
        assertThat(formats.dateTime(moment)).contains("2 juin 2026").contains("01:30").endsWith("UTC")
        assertThat(formats.date(LocalDate.of(2026, 6, 1))).isEqualTo("1 juin 2026")
        assertThat(formats.number(1234567)).isEqualTo("1 234 567")
        assertThat(formats.dateTime(null)).isEmpty()
    }

    @Test
    fun `rule text is marked with the language of its ruleset`() {
        val language = ContentLanguage()
        assertThat(language.tag("english")).isEqualTo("en")
        assertThat(language.tag("french")).isEqualTo("fr")
        assertThat(language.tag("simple")).isEmpty()
        assertThat(language.tag(null)).isEmpty()
    }
}
