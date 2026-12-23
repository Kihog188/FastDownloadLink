package com.fdv.videodownloader.core.common.ui

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/**
 * Pure formatting helpers shared by screens and notifications.
 * No Context: pass the locale (and time zone / "now" for dates) so they are unit-testable.
 */
object Formatters {

    private const val UNIT = 1000.0 // SI units, same as Formatter.formatShortFileSize on Android 8+
    private val SIZE_UNITS = arrayOf("B", "kB", "MB", "GB", "TB")

    /** "m:ss" under one hour, "h:mm:ss" from one hour. Negative values are treated as 0. */
    fun formatDuration(totalSeconds: Long): String {
        val s = totalSeconds.coerceAtLeast(0)
        val hours = s / 3600
        val minutes = (s % 3600) / 60
        val seconds = s % 60
        return if (hours > 0) {
            "%d:%02d:%02d".format(Locale.ROOT, hours, minutes, seconds)
        } else {
            "%d:%02d".format(Locale.ROOT, minutes, seconds)
        }
    }

    /**
     * Short file size with the locale decimal separator: vi "78,4 MB", en "78.4 MB", "142 MB".
     * One decimal below 100 units, none from 100 up; trailing ",0" is dropped.
     */
    fun formatBytes(bytes: Long, locale: Locale): String {
        if (abs(bytes) < UNIT) return "$bytes B"
        var value = bytes.toDouble()
        var unit = 0
        while (abs(value) >= UNIT && unit < SIZE_UNITS.lastIndex) {
            value /= UNIT
            unit++
        }
        // Rounding may push 999.96 to "1000"; move to the next unit instead.
        if (abs(value) >= 999.5 && unit < SIZE_UNITS.lastIndex) {
            value /= UNIT
            unit++
        }
        val pattern = if (abs(value) < 100) "0.#" else "0"
        val format = DecimalFormat(pattern, DecimalFormatSymbols.getInstance(locale))
        return "${format.format(value)} ${SIZE_UNITS[unit]}"
    }

    /** "2,4 MB/s" / "2.4 MB/s". */
    fun formatSpeed(bytesPerSecond: Long, locale: Locale): String = "${formatBytes(bytesPerSecond, locale)}/s"

    /** Remaining time, same shape as a duration ("0:18", "1:02:03"). */
    fun formatEta(seconds: Long): String = formatDuration(seconds)

    /** Whole percent, floored so a nearly finished download never shows 100% early. Input 0f..1f. */
    fun formatPercent(fraction: Float): String = "${(fraction.coerceIn(0f, 1f) * 100).toInt()}%"

    /**
     * Day label for a history group that is neither today nor yesterday: "20 thg 12" / "Dec 20",
     * with the year when it is not the current year.
     *
     * [bestPattern] turns a skeleton ("MMMd", "yMMMd") into a locale pattern; the default uses Android's
     * `DateFormat.getBestDateTimePattern`. Unit tests pass their own.
     */
    fun formatDate(
        epochMillis: Long,
        locale: Locale,
        zone: ZoneId = ZoneId.systemDefault(),
        nowMillis: Long = System.currentTimeMillis(),
        bestPattern: (Locale, String) -> String = ::androidBestPattern,
    ): String {
        val date = Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val skeleton = if (date.year == today.year) "MMMd" else "yMMMd"
        return DateTimeFormatter.ofPattern(bestPattern(locale, skeleton), locale).format(date)
    }

    private fun androidBestPattern(locale: Locale, skeleton: String): String =
        android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton)
}
