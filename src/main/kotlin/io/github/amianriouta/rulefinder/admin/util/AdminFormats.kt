package io.github.amianriouta.rulefinder.admin.util

import org.springframework.context.i18n.LocaleContextHolder
import org.springframework.stereotype.Component
import java.text.NumberFormat
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Dates and numbers in the interface language, for templates (`${@formats.dateTime(value)}`). Times are
 * stored in UTC and shown in UTC, with the zone, so the same moment reads the same for everyone.
 */
@Component("formats")
class AdminFormats {
    fun dateTime(value: OffsetDateTime?): String =
        value
            ?.atZoneSameInstant(ZoneOffset.UTC)
            ?.format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale()))
            ?.let { "$it UTC" }
            .orEmpty()

    fun date(value: LocalDate?): String =
        value?.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale())).orEmpty()

    fun number(value: Number?): String = value?.let { NumberFormat.getIntegerInstance(locale()).format(it) }.orEmpty()

    fun percent(value: Double?): String = value?.let { NumberFormat.getPercentInstance(locale()).format(it) }.orEmpty()

    private fun locale() = LocaleContextHolder.getLocale()
}
