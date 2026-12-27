package com.fdv.videodownloader.core.engine.convert

import com.fdv.videodownloader.core.common.di.Dispatcher
import com.fdv.videodownloader.core.common.di.FdvDispatchers
import com.fdv.videodownloader.core.engine.DownloadEngine
import com.fdv.videodownloader.core.model.EngineState
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [VideoConverter] running the bundled ffprobe / ffmpeg as child processes. The process belongs to the flow
 * that started it: cancelling the collector kills it with SIGKILL (SIGTERM would let ffmpeg finish the MP4
 * index first, which can take longer than a cancel may).
 */
@Singleton
class FfmpegVideoConverter @Inject constructor(
    private val engine: DownloadEngine,
    private val catalog: DecoderCatalog,
    private val tools: MediaToolLauncher,
    @Dispatcher(FdvDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : VideoConverter {

    internal var probeTimeoutMs = PROBE_TIMEOUT_MS
    internal var stallTimeoutMs = STALL_TIMEOUT_MS
    internal var finalizeBytesPerSecond = FINALIZE_BYTES_PER_SECOND
    internal var progressIntervalMs = PROGRESS_INTERVAL_MS

    override suspend fun plan(file: File): ConversionPlan {
        if (!awaitEngineReady()) return ConversionPlan.Keep(KeepReason.ENGINE_NOT_READY)
        val media = try {
            probe(file)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return ConversionPlan.Keep(KeepReason.PROBE_FAILED, e.message ?: e.javaClass.simpleName)
        }
        val video = media.video ?: return ConversionPlan.Keep(KeepReason.NO_VIDEO)
        val decoders = withContext(ioDispatcher) { runCatching { catalog.videoDecoders() }.getOrNull() }
            ?: return ConversionPlan.Keep(KeepReason.DECODERS_UNKNOWN, video.summary())
        if (PlayabilityChecker.isPlayable(video, decoders)) return ConversionPlan.Keep(KeepReason.PLAYABLE, video.summary())
        if (!tools.isAvailable(MediaTool.FFMPEG)) return ConversionPlan.Keep(KeepReason.PROBE_FAILED, "ffmpeg missing")
        return ConversionPlan.Convert(
            source = file,
            video = video,
            audio = media.audio,
            target = ConversionArgs.targetSize(video.displaySize),
            durationSeconds = media.durationSeconds,
        )
    }

    /** Same rule as the download engine: a FAILED init is retried once by the next action. */
    private suspend fun awaitEngineReady(): Boolean {
        if (engine.state.first { it != EngineState.INITIALIZING } == EngineState.FAILED) {
            runCatching { engine.initialize() }
        }
        return engine.state.value == EngineState.READY
    }

    /** @throws ProbeException when ffprobe is missing, fails, times out or prints unusable output. */
    private suspend fun probe(file: File): SourceMedia = withContext(ioDispatcher) {
        if (!tools.isAvailable(MediaTool.FFPROBE)) throw ProbeException("ffprobe missing")
        val process = tools.start(
            MediaTool.FFPROBE,
            listOf("-v", "error", "-print_format", "json", "-show_streams", "-show_format", file.absolutePath),
        )
        try {
            val (output, errors) = coroutineScope {
                // Blocking reads; destroying the process ends both with EOF. stderr has its own reader so a full
                // stderr pipe never blocks ffprobe, and warnings never mix into the JSON on stdout.
                val reader = async(ioDispatcher) { process.inputStream.bufferedReader().use { it.readText() } }
                val errorReader = async(ioDispatcher) { readTail(process.errorStream, PROBE_ERROR_LINES) }
                val result = try {
                    withTimeoutOrNull(probeTimeoutMs) { reader.await() to errorReader.await() }
                } catch (e: CancellationException) {
                    process.destroyForcibly()
                    throw e
                }
                if (result == null) {
                    process.destroyForcibly()
                    throw ProbeException("ffprobe timed out")
                }
                result
            }
            if (!process.waitFor(EXIT_WAIT_SECONDS, TimeUnit.SECONDS)) throw ProbeException("ffprobe did not exit")
            val exit = process.exitValue()
            if (exit != 0) {
                val tail = errors.ifEmpty { output.lines().filter { it.isNotBlank() }.takeLast(PROBE_ERROR_LINES) }
                throw ProbeException("ffprobe exit=$exit: ${tail.joinToString(" | ")}")
            }
            FfprobeParser.parse(output)
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }

    /** Reads [stream] to EOF and returns its last [maxLines] non-blank lines. */
    private fun readTail(stream: InputStream, maxLines: Int): List<String> {
        val tail = ArrayDeque<String>(maxLines)
        stream.bufferedReader().useLines { lines ->
            for (line in lines) {
                if (line.isBlank()) continue
                if (tail.size == maxLines) tail.removeFirst()
                tail.addLast(line)
            }
        }
        return tail.toList()
    }

    /**
     * Silence allowed before ffmpeg counts as stalled. Once the encode reached its end (or the end cannot be
     * known), ffmpeg prints nothing while `+faststart` rewrites the whole output to move the index to the
     * front, so the limit grows with the output size.
     */
    private fun stallLimitMs(finalizing: Boolean, output: File): Long {
        if (!finalizing) return stallTimeoutMs
        val rewriteMs = output.length() * 1_000L / finalizeBytesPerSecond.coerceAtLeast(1L)
        return maxOf(stallTimeoutMs, rewriteMs)
    }

    override fun convert(plan: ConversionPlan.Convert, output: File): Flow<ConversionEvent> = callbackFlow {
        output.delete()
        output.parentFile?.mkdirs()
        val process = try {
            tools.start(MediaTool.FFMPEG, ConversionArgs.ffmpegArgs(plan, output))
        } catch (e: Exception) {
            throw ConversionFailedException(null, emptyList(), "ffmpeg did not start: ${e.javaClass.simpleName}", e)
        }
        val finishedOk = AtomicBoolean(false)
        val stalled = AtomicBoolean(false)
        val lastLineAt = AtomicLong(System.nanoTime())
        // Without a duration the end of the encode cannot be detected: the size-based limit applies throughout.
        val finalizing = AtomicBoolean(plan.durationSeconds == null)

        val watchdog = launch(ioDispatcher) {
            while (true) {
                delay(minOf(WATCHDOG_TICK_MS, stallTimeoutMs))
                val limitNanos = TimeUnit.MILLISECONDS.toNanos(stallLimitMs(finalizing.get(), output))
                if (System.nanoTime() - lastLineAt.get() > limitNanos) {
                    stalled.set(true)
                    process.destroyForcibly()
                    return@launch
                }
            }
        }

        launch(ioDispatcher) {
            val tail = ArrayDeque<String>(TAIL_LINES)
            try {
                val parser = FfmpegProgressParser(plan.durationSeconds)
                if (plan.durationSeconds == null) trySend(ConversionEvent.Progress(null))
                var lastSent: Float? = null
                var lastSentAt = 0L
                process.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        lastLineAt.set(System.nanoTime())
                        if (parser.accept(line)) {
                            val fraction = parser.fraction ?: continue
                            if (fraction >= FINALIZING_FRACTION) finalizing.set(true)
                            val now = System.nanoTime()
                            if (fraction != lastSent &&
                                (lastSent == null || now - lastSentAt >= TimeUnit.MILLISECONDS.toNanos(progressIntervalMs))
                            ) {
                                lastSent = fraction
                                lastSentAt = now
                                trySend(ConversionEvent.Progress(fraction))
                            }
                        } else if (line.isNotBlank()) {
                            if (tail.size == TAIL_LINES) tail.removeFirst()
                            tail.addLast(line)
                        }
                    }
                }
                val exit = process.waitFor()
                watchdog.cancel()
                if (stalled.get()) throw ConversionFailedException(null, tail.toList(), "ffmpeg stalled")
                if (exit != 0) throw ConversionFailedException(exit, tail.toList(), "ffmpeg exit=$exit")
                if (output.length() <= 0) throw ConversionFailedException(exit, tail.toList(), "empty output")
                val outputCodec = try {
                    probe(output).video?.codec
                } catch (e: ProbeException) {
                    throw ConversionFailedException(exit, tail.toList(), "output unreadable: ${e.message}", e)
                }
                if (outputCodec != "h264") {
                    throw ConversionFailedException(exit, tail.toList(), "output video codec=$outputCodec")
                }
                finishedOk.set(true)
                send(ConversionEvent.Finished(output))
                close()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ConversionFailedException) {
                // Cancelling kills ffmpeg, and its exit code must not replace the cancellation.
                this@callbackFlow.ensureActive()
                close(e)
            } catch (e: Exception) {
                this@callbackFlow.ensureActive()
                close(ConversionFailedException(null, tail.toList(), "${e.javaClass.simpleName}: ${e.message}", e))
            } finally {
                watchdog.cancel()
            }
        }

        awaitClose {
            if (process.isAlive) {
                process.destroyForcibly()
                runCatching { process.waitFor(KILL_WAIT_SECONDS, TimeUnit.SECONDS) }
            }
            if (!finishedOk.get()) output.delete()
        }
    }.flowOn(ioDispatcher)

    internal companion object {
        const val PROBE_TIMEOUT_MS = 15_000L
        const val STALL_TIMEOUT_MS = 120_000L

        /** Conservative speed of the `+faststart` rewrite (read + write of the output on device storage). */
        const val FINALIZE_BYTES_PER_SECOND = 20L * 1024L * 1024L

        /** Progress from which the encode counts as done and only the MP4 finalisation remains. */
        private const val FINALIZING_FRACTION = 0.99f
        private const val PROBE_ERROR_LINES = 5

        /** ffmpeg writes a progress block every 0.5 s; the UI gets at most one update per interval. */
        const val PROGRESS_INTERVAL_MS = 500L
        const val TAIL_LINES = 20
        private const val WATCHDOG_TICK_MS = 1_000L
        private const val EXIT_WAIT_SECONDS = 2L
        private const val KILL_WAIT_SECONDS = 2L
    }
}
