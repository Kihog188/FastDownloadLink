package com.fdv.videodownloader.core.download

import com.fdv.videodownloader.core.data.log.ErrorLogStore
import com.fdv.videodownloader.core.data.storage.StorageInfo
import com.fdv.videodownloader.core.data.storage.TempFileStore
import com.fdv.videodownloader.core.engine.convert.ConversionArgs
import com.fdv.videodownloader.core.engine.convert.ConversionEvent
import com.fdv.videodownloader.core.engine.convert.ConversionFailedException
import com.fdv.videodownloader.core.engine.convert.ConversionPlan
import com.fdv.videodownloader.core.engine.convert.KeepReason
import com.fdv.videodownloader.core.engine.convert.VideoConverter
import com.fdv.videodownloader.core.model.DownloadItem
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.MediaExtensions
import java.io.File
import java.io.IOException
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Between "engine finished" and "save to MediaStore": converts a video the device cannot decode in hardware.
 *
 * - Audio choices (and Original files with an audio extension) are never probed.
 * - At most one ffmpeg runs app-wide; a second item waits in CONVERTING (indeterminate) for its turn. Free
 *   space is checked when the turn comes, right before ffmpeg starts.
 * - Every problem falls back to the downloaded file and is written to the local error log only: the item
 *   still completes.
 */
@Singleton
class ConversionStep @Inject constructor(
    private val converter: VideoConverter,
    private val storage: StorageInfo,
    private val tempFiles: TempFileStore,
    private val errorLog: ErrorLogStore,
) {

    private val gate = Mutex()

    /**
     * Returns the file to publish for [item]: [finished] untouched, or the converted MP4 that replaced it in
     * `done/` ([finished] is deleted first). Only CancellationException escapes.
     *
     * @param onConverting called once the file is known to need a conversion (status CONVERTING).
     * @param onProgress conversion progress, null = indeterminate.
     */
    suspend fun prepare(
        item: DownloadItem,
        finished: File,
        onConverting: suspend () -> Unit,
        onProgress: (Float?) -> Unit,
    ): File {
        if (!needsCheck(item.choice, finished)) return finished
        val plan = converter.plan(finished)
        if (plan is ConversionPlan.Keep) {
            if (plan.reason in LOGGED_KEEP_REASONS) log(item, "convert skipped: ${plan.reason}, ${plan.detail.orEmpty()}")
            return finished
        }
        plan as ConversionPlan.Convert
        onConverting()

        return gate.withLock {
            // Checked once this item's turn comes: a conversion that ran meanwhile may have used the space.
            val need = plan.estimatedOutputBytes + ConversionArgs.FREE_SPACE_MARGIN_BYTES
            val free = storage.freeBytes()
            if (free < need) {
                log(item, "convert skipped: no space, need=$need, free=$free, ${plan.summary}")
                finished
            } else {
                convert(item, finished, plan, onProgress)
            }
        }
    }

    private suspend fun convert(
        item: DownloadItem,
        finished: File,
        plan: ConversionPlan.Convert,
        onProgress: (Float?) -> Unit,
    ): File {
        val id = item.id
        var keepConversionDir = false
        tempFiles.clearConversion(id)
        try {
            val output = File(tempFiles.conversionDirFor(id), OUTPUT_NAME)
            var converted: File? = null
            converter.convert(plan, output).collect { event ->
                when (event) {
                    is ConversionEvent.Progress -> onProgress(event.fraction)
                    is ConversionEvent.Finished -> converted = event.file
                }
            }
            val result = converted ?: throw ConversionFailedException(null, emptyList(), "no output")
            // The source goes first so the peak usage is source + output, never source + output + gallery copy.
            finished.delete()
            return try {
                tempFiles.keepFinished(id, result)
            } catch (e: IOException) {
                // The source is gone already: publish from conv/ rather than lose the item.
                keepConversionDir = true
                log(item, "converted file not moved: ${e.message}")
                result
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ConversionFailedException) {
            val tail = e.tail.takeLast(TAIL_LINES).joinToString("\n")
            log(item, "convert failed: exit=${e.exitCode}, ${e.message}, ${plan.summary}\n$tail")
            return finished
        } catch (e: Exception) {
            log(item, "convert failed: ${e.javaClass.simpleName}: ${e.message}, ${plan.summary}")
            return finished
        } finally {
            if (!keepConversionDir) tempFiles.clearConversion(id)
        }
    }

    private suspend fun log(item: DownloadItem, detail: String) {
        errorLog.append(ErrorCode.POSTPROCESS_ERROR, detail, item.platform)
    }

    internal companion object {
        const val OUTPUT_NAME = "converted.mp4"
        private const val TAIL_LINES = 20
        private val LOGGED_KEEP_REASONS = setOf(
            KeepReason.PROBE_FAILED,
            KeepReason.DECODERS_UNKNOWN,
            KeepReason.ENGINE_NOT_READY,
        )

        /** Video choices are checked; audio choices and Original audio files are saved as they are. */
        fun needsCheck(choice: FormatChoice, finished: File): Boolean = when (choice) {
            is FormatChoice.Audio -> false
            is FormatChoice.Video -> true
            FormatChoice.Original -> finished.extension.lowercase(Locale.ROOT) !in MediaExtensions.AUDIO
        }
    }
}
