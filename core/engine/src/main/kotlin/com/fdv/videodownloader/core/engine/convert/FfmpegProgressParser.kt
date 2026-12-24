package com.fdv.videodownloader.core.engine.convert

import kotlin.math.floor

/**
 * Reads the `key=value` lines of `ffmpeg -progress`. `out_time_us` (preferred) or `out_time_ms` (also
 * microseconds, despite the name) against the source duration gives the fraction:
 * floor(100 * out / duration) / 100, clamped to 0..0.99 and never decreasing. `progress=end` does not reach
 * 100%: only a validated output is "finished". Without a duration the fraction stays null (indeterminate).
 */
class FfmpegProgressParser(durationSeconds: Double?) {

    private val durationUs: Double? = durationSeconds?.takeIf { it > 0 && it.isFinite() }?.let { it * 1_000_000.0 }
    private var percent = -1
    private var sawOutTimeUs = false

    /** Current fraction, null while unknown. */
    val fraction: Float? get() = if (durationUs == null || percent < 0) null else percent / 100f

    /** @return true when [line] belongs to a progress block (not an error line). */
    fun accept(line: String): Boolean {
        val eq = line.indexOf('=')
        if (eq <= 0) return false
        val key = line.substring(0, eq).trim()
        if (key !in KEYS && !key.startsWith("stream_")) return false
        val value = line.substring(eq + 1).trim()
        when (key) {
            "out_time_us" -> {
                sawOutTimeUs = true
                update(value)
            }
            "out_time_ms" -> if (!sawOutTimeUs) update(value)
        }
        return true
    }

    private fun update(value: String) {
        val total = durationUs ?: return
        val outUs = value.toDoubleOrNull()?.takeIf { it >= 0 && it.isFinite() } ?: return
        val pct = floor(100.0 * outUs / total).toInt().coerceIn(0, MAX_PERCENT)
        if (pct > percent) percent = pct
    }

    private companion object {
        const val MAX_PERCENT = 99

        val KEYS = setOf(
            "frame", "fps", "bitrate", "total_size", "out_time_us", "out_time_ms", "out_time",
            "dup_frames", "drop_frames", "speed", "progress",
        )
    }
}
