package com.fdv.videodownloader.core.common.ui

import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class FormattersTest {

    private val vi = Locale.forLanguageTag("vi")
    private val en = Locale.US

    @Test
    fun duration_underOneHour_isMinutesSeconds() {
        assertEquals("0:00", Formatters.formatDuration(0))
        assertEquals("0:18", Formatters.formatDuration(18))
        assertEquals("12:48", Formatters.formatDuration(768))
    }

    @Test
    fun duration_fromOneHour_hasHours() {
        assertEquals("1:00:00", Formatters.formatDuration(3600))
        assertEquals("1:02:03", Formatters.formatDuration(3723))
    }

    @Test
    fun duration_negative_isZero() {
        assertEquals("0:00", Formatters.formatDuration(-5))
    }

    @Test
    fun bytes_useLocaleDecimalSeparator() {
        assertEquals("78,4 MB", Formatters.formatBytes(78_400_000, vi))
        assertEquals("78.4 MB", Formatters.formatBytes(78_400_000, en))
    }

    @Test
    fun bytes_noDecimalFrom100Units_andDropTrailingZero() {
        assertEquals("142 MB", Formatters.formatBytes(142_000_000, en))
        assertEquals("12 MB", Formatters.formatBytes(12_000_000, en))
        assertEquals("512 B", Formatters.formatBytes(512, en))
    }

    @Test
    fun bytes_roundingToThousand_movesToNextUnit() {
        assertEquals("1 GB", Formatters.formatBytes(999_700_000, en))
    }

    @Test
    fun speed_appendsPerSecond() {
        assertEquals("2,4 MB/s", Formatters.formatSpeed(2_400_000, vi))
    }

    @Test
    fun percent_isFloored() {
        assertEquals("62%", Formatters.formatPercent(0.629f))
        assertEquals("99%", Formatters.formatPercent(0.999f))
        assertEquals("100%", Formatters.formatPercent(1f))
    }

    @Test
    fun date_sameYear_usesShortSkeleton_otherYear_addsYear() {
        val now = LocalDate.of(2026, 12, 23).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val sameYear = LocalDate.of(2026, 12, 20).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val lastYear = LocalDate.of(2025, 12, 20).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val patterns = mapOf("MMMd" to "MMM d", "yMMMd" to "MMM d, y")
        val best: (Locale, String) -> String = { _, skeleton -> patterns.getValue(skeleton) }

        assertEquals("Dec 20", Formatters.formatDate(sameYear, en, ZoneOffset.UTC, now, best))
        assertEquals("Dec 20, 2025", Formatters.formatDate(lastYear, en, ZoneOffset.UTC, now, best))
    }
}
