package com.fdv.videodownloader.core.engine

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Short-lived copies of `yt-dlp -J` output, so a download started from a preview can skip the extraction
 * (`--load-info-json`). One file per URL, named after a hash of the URL.
 *
 * The files hold signed media URLs and possibly request headers and cookies: they stay in the private cache
 * directory (never backed up) and their contents must not be logged.
 *
 * The modification time of a file is its creation time according to [clock].
 */
@Singleton
class InfoJsonCache internal constructor(
    private val dir: File,
    private val clock: Clock,
) {

    @Inject
    constructor(@ApplicationContext context: Context, clock: Clock) : this(File(context.cacheDir, DIR_NAME), clock)

    /**
     * Stores [json] for [url], replacing an older entry, then applies the limits.
     * @return false when the file could not be written; the cache is optional, so callers only log it.
     */
    @Synchronized
    fun put(url: String, json: String): Boolean {
        val target = fileFor(url)
        val temp = File(dir, target.name + TEMP_SUFFIX)
        return try {
            Files.createDirectories(dir.toPath())
            temp.writeText(json)
            temp.setLastModified(clock.millis())
            // Atomic, so a yt-dlp process opening the entry never sees a half-written file.
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            sweep()
            true
        } catch (e: IOException) {
            temp.delete()
            false
        }
    }

    /** The entry for exactly this [url], or null when there is none or it is too old. */
    @Synchronized
    fun findFresh(url: String): File? {
        val file = fileFor(url)
        if (!file.isFile) return null
        if (isFresh(file)) return file
        file.delete()
        return null
    }

    @Synchronized
    fun remove(url: String) {
        fileFor(url).delete()
    }

    @Synchronized
    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }

    /** Deletes expired entries, leftovers of interrupted writes, and the oldest entries above [MAX_ENTRIES]. */
    @Synchronized
    fun sweep() {
        val (keep, drop) = dir.listFiles().orEmpty().partition { it.name.endsWith(SUFFIX) && isFresh(it) }
        drop.forEach { it.delete() }
        keep.sortedByDescending { it.lastModified() }.drop(MAX_ENTRIES).forEach { it.delete() }
    }

    /** A negative age means the device clock was moved back: the real age is unknown, so the entry is not used. */
    private fun isFresh(file: File): Boolean = clock.millis() - file.lastModified() in 0..MAX_AGE_MS

    private fun fileFor(url: String) = File(dir, keyFor(url) + SUFFIX)

    companion object {
        private const val DIR_NAME = "ytdlp-info"
        private const val SUFFIX = ".json"
        private const val TEMP_SUFFIX = ".tmp"

        /**
         * 30 minutes covers the usual "preview, pick a format, wait for a queue slot". Signed media URLs commonly
         * live for hours (about 6 h on YouTube), so a download started from the oldest accepted entry still has
         * most of that time left to finish. Sites with shorter-lived URLs are covered by [CachedInfoFallback].
         */
        const val MAX_AGE_MS = 30 * 60_000L

        /** A YouTube entry is in the order of 1 MB. An evicted entry only costs a normal extraction. */
        const val MAX_ENTRIES = 20

        /**
         * SHA-256 of the exact URL. No normalisation here: the preview and the queue row both use the link after
         * tracking parameters were removed, and treating two different URLs as equal could download the wrong video.
         */
        internal fun keyFor(url: String): String =
            MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
