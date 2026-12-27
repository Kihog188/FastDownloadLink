package com.fdv.videodownloader.core.engine

import android.content.Context
import android.util.Log
import com.fdv.videodownloader.core.common.di.Dispatcher
import com.fdv.videodownloader.core.common.di.FdvDispatchers
import com.fdv.videodownloader.core.engine.dto.YtDlpInfoParser
import com.fdv.videodownloader.core.engine.dto.toMediaInfo
import com.fdv.videodownloader.core.model.DownloadProgress
import com.fdv.videodownloader.core.model.EngineState
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.MediaExtensions
import com.fdv.videodownloader.core.model.MediaInfo
import com.fdv.videodownloader.core.model.VideoContainer
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [DownloadEngine] backed by youtubedl-android. The only class in the app that touches
 * `com.yausername.*`.
 *
 * API calls were checked against the youtubedl-android source (YoutubeDL.kt / FFmpeg.kt, release 0.18.1):
 * - `YoutubeDL` and `FFmpeg` are Kotlin objects with `getInstance()`, `init(Context)` (blocking, throws
 *   YoutubeDLException).
 * - `execute(request, processId, callback: ((Float, Long, String) -> Unit)?)`; there is a second overload with
 *   `redirectErrorStream` before the callback, so the callback is always passed **by name**.
 * - non-zero exit -> `YoutubeDLException(stderr)`; process destroyed via `destroyProcessById` -> `CanceledException`.
 * - `execute` accepts an empty URL list: the command line is just options + URLs. The process id is unregistered
 *   before a failure is thrown, so the same id can be used for a second run.
 * - `updateYoutubeDL(ctx, UpdateChannel.STABLE)` returns `UpdateStatus?` (DONE / ALREADY_UP_TO_DATE).
 * - `version(ctx)` reads the tag saved after an in-app update; it is null for the version bundled in the APK,
 *   so [version] falls back to `yt-dlp --version`.
 * Anything still marked `// verify-api` must be confirmed on the first device build.
 */
@Singleton
class YoutubeDlEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val infoCache: InfoJsonCache,
    @Dispatcher(FdvDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : DownloadEngine {

    private val _state = MutableStateFlow(EngineState.INITIALIZING)
    override val state: StateFlow<EngineState> = _state.asStateFlow()

    private val initMutex = Mutex()

    @Volatile
    private var cachedVersion: String? = null

    override suspend fun initialize() {
        initMutex.withLock {
            if (_state.value == EngineState.READY) return
            _state.value = EngineState.INITIALIZING
            val ok = withContext(ioDispatcher) {
                infoCache.sweep()
                tryInit() || tryInit() // retry once
            }
            _state.value = if (ok) EngineState.READY else EngineState.FAILED
        }
    }

    private fun tryInit(): Boolean = try {
        YoutubeDL.getInstance().init(context)
        FFmpeg.getInstance().init(context)
        true
    } catch (e: Exception) {
        Log.w(TAG, "engine init failed: ${e.javaClass.simpleName}")
        false
    }

    /**
     * Waits for the startup init. FAILED is not final: every user action (submit, retry, update, download)
     * tries to initialise again, so the user does not have to kill the app.
     */
    private suspend fun awaitReady() {
        if (state.first { it != EngineState.INITIALIZING } == EngineState.FAILED) initialize()
        if (state.value != EngineState.READY) throw FdvException(ErrorCode.UNKNOWN, "engine init failed")
    }

    override suspend fun fetchInfo(url: String): MediaInfo {
        awaitReady()
        val attempts = ExtractionAttempts.forUrl(url)
        return ExtractionAttempts.run(attempts, isCancelled = { !currentCoroutineContext().isActive }) { attempt ->
            val info = withTimeoutOrNull(attempt.infoTimeoutMs) { fetchInfo(url, attempt.options) }
                ?: throw FdvException(ErrorCode.TIMEOUT, "info timeout after ${attempt.infoTimeoutMs / 1000}s")
            if (attempt === attempts.last()) info else ExtractionAttempts.requireFormats(info)
        }
    }

    override fun infoTimeoutMs(url: String): Long = ExtractionAttempts.forUrl(url).sumOf { it.infoTimeoutMs }

    private suspend fun fetchInfo(url: String, options: List<YtDlpOption>): MediaInfo {
        val processId = "info-${UUID.randomUUID()}"
        val request = YoutubeDLRequest(url).applyOptions(YtDlpArgs.infoOptions(options))
        val output = runProcess(processId) {
            YoutubeDL.getInstance().execute(request = request, processId = processId, callback = null).out
        }
        return withContext(ioDispatcher) {
            val json = YtDlpInfoParser.jsonDocument(output)
            // Playlists and live streams throw here, so only downloadable media is saved.
            val info = YtDlpInfoParser.parse(json).toMediaInfo(url)
            if (!infoCache.put(url, json)) Log.w(TAG, "saving media info failed")
            info
        }
    }

    /**
     * Runs a blocking engine call on IO. `execute` ignores coroutine cancellation, so on cancellation the
     * process is destroyed explicitly; `execute` then returns with
     * CanceledException and the scope can complete.
     */
    private suspend fun <T> runProcess(processId: String, block: () -> T): T = coroutineScope {
        val destroyed = AtomicBoolean(false)
        val work = async(ioDispatcher) {
            try {
                block()
            } catch (e: Exception) {
                if (destroyed.get()) throw CancellationException("process $processId destroyed")
                throw e.toFdvException()
            }
        }
        try {
            work.await()
        } catch (e: CancellationException) {
            destroyed.set(true)
            YoutubeDL.getInstance().destroyProcessById(processId)
            throw e
        }
    }

    override fun download(request: EngineDownloadRequest): Flow<EngineDownloadEvent> = callbackFlow {
        awaitReady()
        val outputDir = request.outputDir.apply { mkdirs() }
        val destroyed = AtomicBoolean(false)
        var processingSent = false
        var lastEmitNanos = 0L

        val onLine: (Float, Long, String) -> Unit = { progress, etaInSeconds, line ->
            // Cancelled just before this process was registered: awaitClose could not destroy it.
            if (destroyed.get()) YoutubeDL.getInstance().destroyProcessById(request.processId)
            when (val parsed = ProgressLineParser.parse(line)) {
                is ProgressLineParser.ParsedLine.Progress -> {
                    val now = System.nanoTime()
                    // UI <= 2 updates/s per item; always let 100% through.
                    if (now - lastEmitNanos >= PROGRESS_INTERVAL_NANOS || parsed.percent >= 100f) {
                        lastEmitNanos = now
                        trySend(EngineDownloadEvent.Progress(parsed.toProgress(progress, etaInSeconds)))
                    }
                }
                ProgressLineParser.ParsedLine.Processing -> if (!processingSent) {
                    processingSent = true
                    trySendBlocking(EngineDownloadEvent.Processing)
                }
                ProgressLineParser.ParsedLine.Other -> Unit
            }
        }

        launch(ioDispatcher) {
            val isCancelled = { destroyed.get() || !isActive }
            val attempts = ExtractionAttempts.forUrl(request.url)
            try {
                val file = CachedInfoFallback.run(
                    cachedInfo = if (request.canUseSavedInfo) infoCache.findFresh(request.url) else null,
                    isCancelled = isCancelled,
                    discard = { error ->
                        // The code only: the detail may contain signed URLs.
                        Log.i(TAG, "download from saved info failed: ${error.code}")
                        infoCache.remove(request.url)
                    },
                    attempt = { infoJson ->
                        if (infoJson != null) {
                            runDownload(request, outputDir, infoJson, attempts.first().options, onLine)
                        } else {
                            ExtractionAttempts.run(attempts, isCancelled) { attempt ->
                                runDownload(request, outputDir, null, attempt.options, onLine)
                            }
                        }
                    },
                )
                send(EngineDownloadEvent.Finished(file))
                close()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (destroyed.get()) {
                    close(CancellationException("process ${request.processId} destroyed"))
                } else {
                    close(e.toFdvException())
                }
            }
        }

        awaitClose {
            destroyed.set(true)
            // No-op when the process already finished (id no longer registered).
            YoutubeDL.getInstance().destroyProcessById(request.processId)
        }
    }

    /**
     * One blocking yt-dlp run, from [infoJson] or from the URL when null.
     * @return the finished file.
     */
    private fun runDownload(
        request: EngineDownloadRequest,
        outputDir: File,
        infoJson: File?,
        options: List<YtDlpOption>,
        onLine: (Float, Long, String) -> Unit,
    ): File {
        val command = YtDlpArgs.downloadCommand(
            url = request.url,
            choice = request.choice,
            outputDir = outputDir.absolutePath,
            directFile = request.directFile,
            infoJsonPath = infoJson?.absolutePath,
            container = request.container,
            extra = options,
        )
        if (request.choice is FormatChoice.Video && request.container == VideoContainer.MKV) {
            leftoverRemux(outputDir)?.delete()
        }
        try {
            YoutubeDL.getInstance().execute(
                request = YoutubeDLRequest(command.urls).applyOptions(command.options),
                processId = request.processId,
                callback = onLine,
            )
        } catch (e: Exception) {
            throw e.toFdvException(request.rateLimitSignals)
        }
        val file = findOutputFile(outputDir)
            ?.let(::withKnownExtension)
            ?: throw FdvException(ErrorCode.UNKNOWN, "yt-dlp finished but no output file in temp dir")
        if (request.rateLimitSignals && isNonMediaOutput(file)) {
            throw FdvException(ErrorCode.RATE_LIMITED, "non-media response: ${file.name}")
        }
        return file
    }

    override suspend fun discardInfo(url: String) = withContext(ioDispatcher) { infoCache.remove(url) }

    override suspend fun version(): String? {
        cachedVersion?.let { return it }
        if (state.value != EngineState.READY) return null
        return withContext(ioDispatcher) {
            val fromPrefs = runCatching { YoutubeDL.getInstance().version(context) }.getOrNull()
            val resolved = fromPrefs?.takeIf { it.isNotBlank() } ?: runCatching {
                // Bundled yt-dlp has no saved tag: ask the binary.
                YoutubeDL.getInstance()
                    .execute(request = YoutubeDLRequest(emptyList()).addOption("--version"), processId = null, callback = null)
                    .out.trim().lineSequence().firstOrNull()?.trim()
            }.getOrNull()
            resolved?.takeIf { it.isNotBlank() }?.also { cachedVersion = it }
        }
    }

    /**
     * Self-update through the library (GitHub Releases latest, HTTPS).
     *
     * No SHA2-256SUMS check: in 0.18.1 `YoutubeDLUpdater.update` downloads the `yt-dlp` asset and
     * overwrites the binary in one internal step (`download`, `getYoutubeDLDir` and the prefs keys are private),
     * so there is no point where the file can be verified before it is used. Doing it would mean reimplementing
     * the updater against the library's private file layout. Revisit if the library exposes a hook.
     */
    override suspend fun update(): EngineUpdateResult {
        awaitReady()
        val status = withContext(ioDispatcher) {
            try {
                YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel.STABLE)
            } catch (e: Exception) {
                throw FdvException(ErrorCode.NETWORK, YtDlpErrorMapper.shorten(e.message ?: e.javaClass.name), e)
            }
        }
        cachedVersion = null
        return when (status) {
            YoutubeDL.UpdateStatus.DONE -> {
                // Updates usually fix extraction: do not reuse what the previous version extracted.
                withContext(ioDispatcher) { infoCache.clear() }
                EngineUpdateResult.Updated(version() ?: "")
            }
            YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE, null -> EngineUpdateResult.UpToDate
        }
    }

    private fun YoutubeDLRequest.applyOptions(options: List<YtDlpOption>): YoutubeDLRequest = apply {
        options.forEach { option ->
            val value = option.value
            if (value == null) addOption(option.name) else addOption(option.name, value)
        }
    }

    private fun Exception.toFdvException(rateLimitSignals: Boolean = false): FdvException = when (this) {
        is FdvException -> this
        is YoutubeDLException -> FdvException(
            YtDlpErrorMapper.map(message, rateLimitSignals),
            YtDlpErrorMapper.shorten(message),
            this,
        )
        else -> FdvException(ErrorCode.UNKNOWN, YtDlpErrorMapper.shorten("${javaClass.name}: $message"), this)
    }

    private fun ProgressLineParser.ParsedLine.Progress.toProgress(callbackPercent: Float, callbackEta: Long): DownloadProgress {
        val pct = percent.takeIf { it >= 0f } ?: callbackPercent.takeIf { it >= 0f }
        return DownloadProgress(
            fraction = pct?.let { (it / 100f).coerceIn(0f, 1f) },
            bytesPerSecond = bytesPerSecond,
            etaSeconds = etaSeconds ?: callbackEta.takeIf { it >= 0 },
            downloadedBytes = downloadedBytes,
            totalBytes = totalBytes,
        )
    }

    companion object {
        private const val TAG = "YoutubeDlEngine"
        private const val PROGRESS_INTERVAL_NANOS = 500_000_000L

        private val PARTIAL_SUFFIXES = listOf(".part", ".ytdl", ".temp", ".tmp")

        /**
         * The finished file is the newest regular file in the item's temp dir that is not a partial /
         * intermediate file (do not use --print: it implies --quiet and kills progress lines).
         */
        internal fun findOutputFile(dir: File): File? =
            dir.listFiles()
                ?.filter(::isComplete)
                ?.maxByOrNull { it.lastModified() }

        private fun isComplete(file: File): Boolean =
            file.isFile && file.length() > 0 &&
                PARTIAL_SUFFIXES.none { file.name.endsWith(it) } &&
                !file.name.contains(".part-Frag") &&
                !INTERMEDIATE_FORMAT.matches(file.name)

        /**
         * The `<id>.mkv` left by a remux that was killed, or null. A remux writes straight to that name and its
         * source is deleted only afterwards, so a finished `<id>.<other extension>` beside it means the MKV is
         * incomplete. yt-dlp would take it for an already finished download. A merge uses a temporary name and
         * does not have this problem; its sources are the `<id>.f<format>.<ext>` files, which do not count here.
         */
        internal fun leftoverRemux(dir: File): File? {
            val files = dir.listFiles().orEmpty()
            return files.firstOrNull { mkv ->
                mkv.isFile && mkv.extension == "mkv" && files.any { source ->
                    source != mkv && source.nameWithoutExtension == mkv.nameWithoutExtension && isComplete(source)
                }
            }
        }

        /**
         * yt-dlp names a container it cannot identify `unknown_video` (or leaves no extension). Such a file is
         * renamed after its first bytes, so the saved file gets a real extension and MIME type. Known media
         * extensions are kept as they are; an unrecognised file is returned unchanged.
         */
        internal fun withKnownExtension(file: File): File {
            val ext = file.extension.lowercase()
            if (ext in MediaExtensions.VIDEO || ext in MediaExtensions.AUDIO || ext in MediaExtensions.NON_MEDIA) return file
            val sniffed = runCatching { ContainerSniffer.sniff(file) }.getOrNull() ?: return file
            val target = File(file.parentFile, "${file.nameWithoutExtension.ifEmpty { file.name }}.$sniffed")
            return if (!target.exists() && file.renameTo(target)) target else file
        }

        /** An error / captcha page saved instead of the file: extension is a text type, or there is none. */
        internal fun isNonMediaOutput(file: File): Boolean {
            val ext = file.extension.lowercase()
            return ext.isEmpty() || ext in MediaExtensions.NON_MEDIA
        }

        /** `<id>.f137.mp4`: per-format stream kept only until the merge finishes. */
        private val INTERMEDIATE_FORMAT = Regex(""".+\.f[\w-]+\.\w+$""")
    }
}
