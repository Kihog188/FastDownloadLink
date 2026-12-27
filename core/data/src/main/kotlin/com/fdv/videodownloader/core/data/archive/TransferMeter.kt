package com.fdv.videodownloader.core.data.archive

import com.fdv.videodownloader.core.model.DownloadProgress
import java.time.Clock

/** Turns byte counts into progress: at most two reports a second, speed averaged over the last seconds. */
internal class TransferMeter(private val clock: Clock) {

    private data class Sample(val atMillis: Long, val bytes: Long)

    private val samples = ArrayDeque<Sample>()

    /** @return null when the previous report is too recent. The end of the file is always reported. */
    fun update(done: Long, total: Long?): DownloadProgress? {
        val now = clock.millis()
        val previous = samples.lastOrNull()
        // Fewer bytes: the download started over. Earlier time: the device clock was changed.
        if (previous != null && (done < previous.bytes || now < previous.atMillis)) {
            samples.clear()
        } else if (previous != null && now - previous.atMillis < REPORT_INTERVAL_MS && done != total) {
            return null
        }
        samples.addLast(Sample(now, done))
        while (samples.size > 2 && now - samples.first().atMillis > WINDOW_MS) samples.removeFirst()

        val first = samples.first()
        val elapsed = now - first.atMillis
        val speed = if (elapsed > 0) (done - first.bytes) * 1_000 / elapsed else null
        return DownloadProgress(
            fraction = total?.takeIf { it > 0 }?.let { (done.toFloat() / it).coerceIn(0f, 1f) },
            bytesPerSecond = speed,
            etaSeconds = if (total != null && speed != null && speed > 0) ((total - done) / speed).coerceAtLeast(0) else null,
            downloadedBytes = done,
            totalBytes = total,
        )
    }

    companion object {
        const val REPORT_INTERVAL_MS = 500L
        const val WINDOW_MS = 5_000L
    }
}
