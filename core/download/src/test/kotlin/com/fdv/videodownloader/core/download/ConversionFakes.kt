package com.fdv.videodownloader.core.download

import com.fdv.videodownloader.core.data.repository.UserPreferences
import com.fdv.videodownloader.core.data.repository.UserPreferencesRepository
import com.fdv.videodownloader.core.data.storage.SpaceNeed
import com.fdv.videodownloader.core.data.storage.StorageInfo
import com.fdv.videodownloader.core.engine.convert.ChromaFormat
import com.fdv.videodownloader.core.engine.convert.ConversionEvent
import com.fdv.videodownloader.core.engine.convert.ConversionFailedException
import com.fdv.videodownloader.core.engine.convert.ConversionPlan
import com.fdv.videodownloader.core.engine.convert.KeepReason
import com.fdv.videodownloader.core.engine.convert.SourceAudio
import com.fdv.videodownloader.core.engine.convert.SourceVideo
import com.fdv.videodownloader.core.engine.convert.VideoConverter
import com.fdv.videodownloader.core.engine.convert.VideoSize
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.VideoContainer
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update

internal class FakeStorage(var free: Long = Long.MAX_VALUE) : StorageInfo {
    override fun freeBytes(): Long = free
    override fun fits(need: SpaceNeed): Boolean = need.fitsIn(free, free, sameVolume = true)
}

internal class FakePreferences : UserPreferencesRepository {
    override val preferences = MutableStateFlow(UserPreferences(null, false, false, maxConcurrentDownloads = 2))
    override suspend fun setLastChoice(choice: FormatChoice) = Unit
    override suspend fun setNotificationPermissionAsked() = Unit
    override suspend fun setStoragePermissionAsked() = Unit
    override suspend fun setVideoContainer(container: VideoContainer) = Unit
    override suspend fun setAutoConvert(enabled: Boolean) = preferences.update { it.copy(autoConvert = enabled) }
}

/** 4K HEVC Main10, 10.6 s: what the A22 cannot decode in hardware. */
internal fun convertPlan(source: File, durationSeconds: Double? = 10.6) = ConversionPlan.Convert(
    source = source,
    video = SourceVideo(
        streamIndex = 0,
        codec = "hevc",
        profile = "Main 10",
        pixFmt = "yuv420p10le",
        bitDepth = 10,
        chroma = ChromaFormat.YUV420,
        codedSize = VideoSize(3840, 2160),
        rotationDegrees = 0,
        fps = 23.976,
    ),
    audio = SourceAudio(1, "aac"),
    target = VideoSize(1280, 720),
    durationSeconds = durationSeconds,
)

/**
 * Stands in for ffprobe + ffmpeg. [plan] decides per file (default: playable). Each conversion emits 45% and
 * then either finishes at once ([gate] null) or waits for [gate]; a failed gate result is thrown.
 */
internal class FakeConverter : VideoConverter {
    var plan: (File) -> ConversionPlan = { ConversionPlan.Keep(KeepReason.PLAYABLE) }
    var gate: CompletableDeferred<Result<Unit>>? = null

    val planned = mutableListOf<File>()
    val started = mutableListOf<File>()
    val finished = mutableListOf<File>()
    val cancelled = mutableListOf<File>()

    /** Checked when the conversion starts, e.g. "source still exists". */
    var onStart: (ConversionPlan.Convert, File) -> Unit = { _, _ -> }

    override suspend fun plan(file: File): ConversionPlan {
        planned += file
        return plan.invoke(file)
    }

    override fun convert(plan: ConversionPlan.Convert, output: File): Flow<ConversionEvent> = flow {
        started += plan.source
        onStart(plan, output)
        output.parentFile?.mkdirs()
        output.writeText("partial")
        emit(ConversionEvent.Progress(0.45f))
        val result = try {
            gate?.await() ?: Result.success(Unit)
        } catch (e: CancellationException) {
            cancelled += plan.source
            output.delete()
            throw e
        }
        result.onFailure {
            output.delete()
            throw it
        }
        output.writeText("converted")
        finished += plan.source
        emit(ConversionEvent.Finished(output))
    }

    companion object {
        fun exitFailure(exit: Int = 1) = ConversionFailedException(
            exitCode = exit,
            tail = (1..30).map { "line $it" },
            message = "ffmpeg exit=$exit",
        )
    }
}
