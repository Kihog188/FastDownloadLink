package com.fdv.videodownloader.core.engine.convert

import com.fdv.videodownloader.core.engine.DownloadEngine
import com.fdv.videodownloader.core.engine.EngineDownloadEvent
import com.fdv.videodownloader.core.engine.EngineDownloadRequest
import com.fdv.videodownloader.core.engine.EngineUpdateResult
import com.fdv.videodownloader.core.model.EngineState
import com.fdv.videodownloader.core.model.MediaInfo
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Process handling with fake ffprobe / ffmpeg processes (no real binaries). Runs on real threads. */
class FfmpegVideoConverterTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val tools = FakeTools()
    private val engine = FakeEngine()
    private var decoders: List<DecoderInfo>? = ConvertFixtures.A22

    private fun converter() = FfmpegVideoConverter(
        engine = engine,
        catalog = object : DecoderCatalog {
            override fun videoDecoders() = decoders
        },
        tools = tools,
        ioDispatcher = Dispatchers.IO,
    )

    private fun source(): File = tmp.newFile("clip.mkv").apply { writeText("x".repeat(1000)) }

    // ---- plan --------------------------------------------------------------------------------------

    @Test
    fun `unplayable 4k hevc gives a 720p plan`() = runBlocking {
        tools.probes += FakeProcess(ConvertFixtures.json("probe-4k-hevc-main10.json"))
        val file = source()

        val plan = converter().plan(file) as ConversionPlan.Convert

        assertEquals(file, plan.source)
        assertEquals(VideoSize(1280, 720), plan.target)
        assertEquals(SourceAudio(1, "aac"), plan.audio)
        assertEquals(10.6, plan.durationSeconds!!, 1e-9)
        val (tool, args) = tools.started.single()
        assertEquals(MediaTool.FFPROBE, tool)
        assertEquals(listOf("-v", "error", "-print_format", "json", "-show_streams", "-show_format", file.absolutePath), args)
    }

    @Test
    fun `playable and no-video files are kept`() = runBlocking {
        tools.probes += FakeProcess(ConvertFixtures.json("probe-1080p-h264-high.json"))
        assertEquals(KeepReason.PLAYABLE, (converter().plan(source()) as ConversionPlan.Keep).reason)
        tools.probes += FakeProcess(ConvertFixtures.json("probe-cover-art-only.json"))
        assertEquals(KeepReason.NO_VIDEO, (converter().plan(tmp.newFile("a.mp3")) as ConversionPlan.Keep).reason)
    }

    @Test
    fun `probe problems keep the file`() = runBlocking {
        tools.probes += FakeProcess(ConvertFixtures.json("probe-broken.json"))
        assertEquals(KeepReason.PROBE_FAILED, (converter().plan(source()) as ConversionPlan.Keep).reason)

        tools.probes += FakeProcess("clip.mkv: Invalid data found when processing input\n", exit = 1)
        val failed = converter().plan(tmp.newFile("b.mkv")) as ConversionPlan.Keep
        assertEquals(KeepReason.PROBE_FAILED, failed.reason)
        assertTrue(failed.detail!!.contains("exit=1"))

        tools.available = setOf(MediaTool.FFMPEG)
        assertEquals(KeepReason.PROBE_FAILED, (converter().plan(tmp.newFile("c.mkv")) as ConversionPlan.Keep).reason)
    }

    @Test
    fun `ffprobe stderr is read apart from the json and only its tail is reported`() = runBlocking {
        val warnings = (1..50).joinToString("\n") { "[hevc @ 0x7b] warning $it" } + "\n"
        tools.probes += FakeProcess(ConvertFixtures.json("probe-4k-hevc-main10.json"), errors = warnings)
        assertTrue(converter().plan(source()) is ConversionPlan.Convert)

        tools.probes += FakeProcess("", exit = 1, errors = warnings + "clip.mkv: Invalid data found\n")
        val failed = converter().plan(tmp.newFile("b.mkv")) as ConversionPlan.Keep
        assertEquals(KeepReason.PROBE_FAILED, failed.reason)
        assertTrue(failed.detail!!.contains("exit=1"))
        assertTrue(failed.detail!!.endsWith("clip.mkv: Invalid data found"))
        assertTrue(failed.detail!!.contains("warning 47"))
        assertFalse(failed.detail!!.contains("warning 46"))
    }

    @Test
    fun `missing ffmpeg keeps an unplayable file`() = runBlocking {
        tools.available = setOf(MediaTool.FFPROBE)
        tools.probes += FakeProcess(ConvertFixtures.json("probe-4k-hevc-main10.json"))
        assertEquals(KeepReason.PROBE_FAILED, (converter().plan(source()) as ConversionPlan.Keep).reason)
    }

    @Test
    fun `ffprobe timeout kills the process`() = runBlocking {
        val hanging = FakeProcess("", hang = true)
        tools.probes += hanging
        val c = converter().apply { probeTimeoutMs = 200 }

        val plan = c.plan(source()) as ConversionPlan.Keep

        assertEquals(KeepReason.PROBE_FAILED, plan.reason)
        assertTrue(plan.detail!!.contains("timed out"))
        assertTrue(hanging.destroyed)
    }

    @Test
    fun `unreadable decoder list keeps the file`() = runBlocking {
        decoders = null
        tools.probes += FakeProcess(ConvertFixtures.json("probe-4k-hevc-main10.json"))
        assertEquals(KeepReason.DECODERS_UNKNOWN, (converter().plan(source()) as ConversionPlan.Keep).reason)
    }

    @Test
    fun `engine that cannot initialise keeps the file without probing`() = runBlocking {
        engine.state.value = EngineState.FAILED
        assertEquals(KeepReason.ENGINE_NOT_READY, (converter().plan(source()) as ConversionPlan.Keep).reason)
        assertEquals(1, engine.initializeCalls)
        assertTrue(tools.started.isEmpty())
    }

    // ---- convert -----------------------------------------------------------------------------------

    private fun plan(file: File, duration: Double? = 10.0) = ConversionPlan.Convert(
        source = file,
        video = ConvertFixtures.video("probe-4k-hevc-main10.json"),
        audio = SourceAudio(1, "aac"),
        target = VideoSize(1280, 720),
        durationSeconds = duration,
    )

    private fun progressOutput(vararg seconds: Double, end: Boolean = true) = buildString {
        seconds.forEach { s -> append("frame=1\nout_time_us=${(s * 1_000_000).toLong()}\nprogress=continue\n") }
        if (end) append("progress=end\n")
    }

    @Test
    fun `successful conversion emits progress then the validated file`() = runBlocking {
        tools.ffmpeg = { FakeProcess(progressOutput(1.0, 4.5, 9.99, 12.0)) }
        tools.probes += FakeProcess(ConvertFixtures.json("probe-no-audio.json")) // output check: h264
        val output = File(tmp.root, "conv/converted.mp4")
        val c = converter().apply { progressIntervalMs = 0 }

        val events = c.convert(plan(source()), output).toList()

        val fractions = events.filterIsInstance<ConversionEvent.Progress>().map { it.fraction!! }
        assertEquals(listOf(0.1f, 0.45f, 0.99f), fractions)
        assertEquals(ConversionEvent.Finished(output), events.last())
        assertTrue(output.length() > 0)
        val (tool, args) = tools.started.first()
        assertEquals(MediaTool.FFMPEG, tool)
        assertEquals(output.absolutePath, args.last())
    }

    @Test
    fun `progress is throttled`() = runBlocking {
        tools.ffmpeg = { FakeProcess(progressOutput(1.0, 2.0, 3.0)) }
        tools.probes += FakeProcess(ConvertFixtures.json("probe-no-audio.json"))
        val events = converter().convert(plan(source()), File(tmp.root, "o.mp4")).toList()
        // All lines arrive at once: only the first report passes the 500 ms interval.
        assertEquals(listOf(ConversionEvent.Progress(0.1f)), events.filterIsInstance<ConversionEvent.Progress>())
    }

    @Test
    fun `unknown duration reports indeterminate progress once`() = runBlocking {
        tools.ffmpeg = { FakeProcess(progressOutput(1.0, 2.0)) }
        tools.probes += FakeProcess(ConvertFixtures.json("probe-no-audio.json"))
        val events = converter().convert(plan(source(), duration = null), File(tmp.root, "o.mp4")).toList()
        assertEquals(listOf(ConversionEvent.Progress(null)), events.filterIsInstance<ConversionEvent.Progress>())
        assertTrue(events.last() is ConversionEvent.Finished)
    }

    @Test
    fun `non-zero exit fails with the exit code and the last 20 lines, output deleted`() = runBlocking {
        val errors = (1..25).joinToString("\n") { "error line $it" } + "\n"
        tools.ffmpeg = { FakeProcess(progressOutput(1.0, end = false) + errors, exit = 1) }
        val output = File(tmp.root, "o.mp4")

        val e = expectFailure { converter().convert(plan(source()), output).toList() }

        assertEquals(1, e.exitCode)
        assertEquals(20, e.tail.size)
        assertEquals("error line 25", e.tail.last())
        assertEquals("error line 6", e.tail.first())
        assertFalse(output.exists())
    }

    @Test
    fun `output without h264 fails`() = runBlocking {
        tools.ffmpeg = { FakeProcess(progressOutput(1.0)) }
        tools.probes += FakeProcess(ConvertFixtures.json("probe-4k-hevc-main10.json"))
        val output = File(tmp.root, "o.mp4")
        val e = expectFailure { converter().convert(plan(source()), output).toList() }
        assertTrue(e.message!!.contains("hevc"))
        assertFalse(output.exists())
    }

    @Test
    fun `empty output fails`() = runBlocking {
        tools.ffmpeg = { FakeProcess(progressOutput(1.0)) }
        tools.writeOutput = false
        val e = expectFailure { converter().convert(plan(source()), File(tmp.root, "o.mp4")).toList() }
        assertTrue(e.message!!.contains("empty"))
    }

    @Test
    fun `cancelling the collector kills ffmpeg and deletes the output`() = runBlocking {
        val process = FakeProcess(progressOutput(1.0, end = false), hang = true)
        tools.ffmpeg = { process }
        val output = File(tmp.root, "o.mp4")
        val firstProgress = CountDownLatch(1)

        val job = launch(Dispatchers.IO) {
            converter().convert(plan(source()), output).collect { firstProgress.countDown() }
        }
        assertTrue(firstProgress.await(5, TimeUnit.SECONDS))
        assertTrue(output.exists())
        val started = System.nanoTime()
        withTimeout(3_000) { job.cancel(); job.join() }

        assertTrue(process.destroyed)
        assertFalse(output.exists())
        assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(3))
    }

    @Test
    fun `cancelling a busy collector is not reported as an ffmpeg failure`() = runBlocking {
        val process = FakeProcess(progressOutput(1.0, end = false), hang = true)
        tools.ffmpeg = { process }
        val firstProgress = CountDownLatch(1)
        var failure: Throwable? = null

        val job = launch(Dispatchers.IO) {
            try {
                converter().convert(plan(source()), File(tmp.root, "o.mp4")).collect {
                    firstProgress.countDown()
                    // Still busy when ffmpeg has been killed and its exit code has been read.
                    process.waitFor(2, TimeUnit.SECONDS)
                    Thread.sleep(300)
                }
            } catch (e: ConversionFailedException) {
                failure = e
            }
        }
        assertTrue(firstProgress.await(5, TimeUnit.SECONDS))
        withTimeout(5_000) { job.cancel(); job.join() }

        assertTrue(process.destroyed)
        assertEquals(null, failure)
    }

    @Test
    fun `a silent ffmpeg is killed as stalled`() = runBlocking {
        val process = FakeProcess("", hang = true)
        tools.ffmpeg = { process }
        val c = converter().apply { stallTimeoutMs = 200 }

        val e = expectFailure { withTimeout(5_000) { c.convert(plan(source()), File(tmp.root, "o.mp4")).toList() } }

        assertTrue(e.message!!.contains("stalled"))
        assertTrue(process.destroyed)
    }

    @Test
    fun `silence after the encode reached its end is allowed while the output is finalised`() = runBlocking {
        // 9.95 s of 10 s = 99%, then nothing while the index is moved; the 3-byte output at 1 B/s allows 3 s.
        val process = FakeProcess(progressOutput(5.0, 9.95, end = false), hang = true)
        tools.ffmpeg = { process }
        tools.probes += FakeProcess(ConvertFixtures.json("probe-no-audio.json"))
        val c = converter().apply {
            stallTimeoutMs = 200
            finalizeBytesPerSecond = 1
        }

        val events = async(Dispatchers.IO) {
            withTimeout(10_000) { c.convert(plan(source()), File(tmp.root, "o.mp4")).toList() }
        }
        delay(1_000)
        assertFalse(process.destroyed)
        process.finish()

        assertTrue(events.await().last() is ConversionEvent.Finished)
        assertFalse(process.destroyed)
    }

    @Test
    fun `finalising is still bounded by the output size`() = runBlocking {
        // 3 bytes at 10 B/s = 300 ms.
        val process = FakeProcess(progressOutput(9.95, end = false), hang = true)
        tools.ffmpeg = { process }
        val c = converter().apply {
            stallTimeoutMs = 200
            finalizeBytesPerSecond = 10
        }

        val e = expectFailure { withTimeout(5_000) { c.convert(plan(source()), File(tmp.root, "o.mp4")).toList() } }

        assertTrue(e.message!!.contains("stalled"))
        assertTrue(process.destroyed)
    }

    @Test
    fun `silence before the end uses the base stall limit`() = runBlocking {
        // 50%: the output size does not extend the limit even with a very slow finalise rate.
        val process = FakeProcess(progressOutput(5.0, end = false), hang = true)
        tools.ffmpeg = { process }
        val c = converter().apply {
            stallTimeoutMs = 200
            finalizeBytesPerSecond = 1
        }

        val started = System.nanoTime()
        val e = expectFailure { withTimeout(5_000) { c.convert(plan(source()), File(tmp.root, "o.mp4")).toList() } }

        assertTrue(e.message!!.contains("stalled"))
        assertTrue(System.nanoTime() - started < TimeUnit.MILLISECONDS.toNanos(2_500))
    }

    private inline fun expectFailure(block: () -> Unit): ConversionFailedException {
        try {
            block()
        } catch (e: ConversionFailedException) {
            return e
        }
        fail("expected ConversionFailedException")
        error("unreachable")
    }

    // ---- fakes -------------------------------------------------------------------------------------

    private inner class FakeTools : MediaToolLauncher {
        var available: Set<MediaTool> = MediaTool.entries.toSet()
        val probes = ArrayDeque<FakeProcess>()
        var ffmpeg: () -> FakeProcess = { FakeProcess("") }

        /** ffmpeg "writes" its output file when started. */
        var writeOutput = true
        val started = CopyOnWriteArrayList<Pair<MediaTool, List<String>>>()

        override fun isAvailable(tool: MediaTool) = tool in available

        override fun start(tool: MediaTool, args: List<String>): Process {
            started += tool to args
            return when (tool) {
                MediaTool.FFPROBE -> probes.removeFirstOrNull() ?: FakeProcess("", exit = 1)
                MediaTool.FFMPEG -> {
                    if (writeOutput) File(args.last()).apply { parentFile?.mkdirs() }.writeText("mp4")
                    ffmpeg()
                }
            }
        }
    }

    private class FakeEngine : DownloadEngine {
        override val state = MutableStateFlow(EngineState.READY)
        var initializeCalls = 0
        override suspend fun initialize() {
            initializeCalls++
        }
        override suspend fun fetchInfo(url: String): MediaInfo = error("not used")
        override fun download(request: EngineDownloadRequest): Flow<EngineDownloadEvent> = emptyFlow()
        override suspend fun version(): String? = null
        override suspend fun update(): EngineUpdateResult = EngineUpdateResult.UpToDate
    }
}

/**
 * Prints [output] (stdout) and [errors] (stderr) then exits with [exit]; with [hang] it keeps stdout open (like a
 * busy process) until destroyed (exit 137, SIGKILL) or [finish]ed.
 */
internal class FakeProcess(
    output: String,
    private val exit: Int = 0,
    private val hang: Boolean = false,
    errors: String = "",
) : Process() {
    private val released = CountDownLatch(if (hang) 1 else 0)

    @Volatile
    var destroyed = false
        private set

    private val stream = object : InputStream() {
        private val data = ByteArrayInputStream(output.toByteArray())

        override fun read(): Int {
            val b = data.read()
            if (b >= 0) return b
            released.await()
            return -1
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = data.read(b, off, len)
            if (n > 0) return n
            released.await()
            return -1
        }
    }

    override fun getOutputStream(): OutputStream = OutputStream.nullOutputStream()
    override fun getInputStream(): InputStream = stream
    private val errorStream = ByteArrayInputStream(errors.toByteArray())

    override fun getErrorStream(): InputStream = errorStream

    override fun waitFor(): Int {
        released.await()
        return exitValue()
    }

    override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = released.await(timeout, unit)

    override fun exitValue(): Int {
        if (released.count > 0) throw IllegalThreadStateException("running")
        return if (destroyed) 137 else exit
    }

    override fun isAlive(): Boolean = released.count > 0

    /** Lets a hanging process exit normally with its exit code. */
    fun finish() {
        released.countDown()
    }

    override fun destroy() {
        destroyForcibly()
    }

    override fun destroyForcibly(): Process {
        if (released.count > 0) destroyed = true
        released.countDown()
        return this
    }
}
