package com.fdv.videodownloader.core.download

import com.fdv.videodownloader.core.data.log.ErrorLogStore
import com.fdv.videodownloader.core.data.storage.TempFileStore
import com.fdv.videodownloader.core.engine.convert.ConversionPlan
import com.fdv.videodownloader.core.engine.convert.KeepReason
import com.fdv.videodownloader.core.model.AudioContainer
import com.fdv.videodownloader.core.model.FormatChoice
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class ConversionStepTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val converter = FakeConverter()
    private val storage = FakeStorage()
    private val preferences = FakePreferences()
    private lateinit var tempFiles: TempFileStore
    private val logFile get() = File(tmp.root, "errors.log")
    private val log: String get() = if (logFile.exists()) logFile.readText() else ""

    private var convertingCalls = 0
    private val progress = mutableListOf<Float?>()

    private fun TestScope.step(): ConversionStep {
        tempFiles = TempFileStore(tmp.newFolder("downloads"))
        val errorLog = ErrorLogStore(logFile, { "test" }, { null }, StandardTestDispatcher(testScheduler))
        return ConversionStep(converter, storage, tempFiles, errorLog, preferences)
    }

    /** A finished download of item [id] in its done/ dir. */
    private fun finished(id: Long, name: String): File =
        File(tempFiles.finishedDirFor(id).apply { mkdirs() }, name).apply { writeText("source") }

    private suspend fun ConversionStep.run(id: Long, file: File, choice: FormatChoice = FormatChoice.Original): File =
        prepare(item(id, choice = choice), file, onConverting = { convertingCalls++ }, onProgress = { progress += it })

    @Test
    fun `audio choices and original audio files are not probed`() = runTest {
        converter.plan = { convertPlan(it) }
        val step = step()
        val m4a = finished(1, "a.m4a")
        assertSame(m4a, step.run(1, m4a, FormatChoice.Audio(AudioContainer.M4A)))
        val mp3 = finished(2, "a.mp3")
        assertSame(mp3, step.run(2, mp3, FormatChoice.Audio(AudioContainer.MP3)))
        val original = finished(3, "song.M4A")
        assertSame(original, step.run(3, original, FormatChoice.Original))

        assertTrue(converter.planned.isEmpty())
        assertEquals(0, convertingCalls)
    }

    @Test
    fun `video choices are probed`() {
        assertTrue(ConversionStep.needsCheck(FormatChoice.Original, File("a.mkv")))
        assertTrue(ConversionStep.needsCheck(FormatChoice.Original, File("a.webm")))
        assertTrue(ConversionStep.needsCheck(FormatChoice.Video(1080), File("a.mp4")))
        assertFalse(ConversionStep.needsCheck(FormatChoice.Original, File("a.flac")))
        assertFalse(ConversionStep.needsCheck(FormatChoice.Audio(AudioContainer.M4A), File("a.mp4")))
    }

    @Test
    fun `archives are not probed`() = runTest {
        converter.plan = { convertPlan(it) }
        val step = step()
        val file = finished(1, "archive.bin")
        val archive = item(1, choice = FormatChoice.Original).copy(archiveType = "ZIP")
        assertSame(file, step.prepare(archive, file, onConverting = { convertingCalls++ }, onProgress = {}))
        assertTrue(converter.planned.isEmpty())
        assertEquals(0, convertingCalls)
    }

    @Test
    fun `nothing is probed while the setting is off`() = runTest {
        converter.plan = { convertPlan(it) }
        preferences.setAutoConvert(false)
        val step = step()
        listOf(FormatChoice.Original, FormatChoice.Video(1080), FormatChoice.Video(360)).forEach { choice ->
            val file = finished(1, "a.mkv")
            assertSame(file, step.run(1, file, choice))
        }
        assertTrue(converter.planned.isEmpty())
        assertEquals(0, convertingCalls)
        assertEquals("", log)
    }

    @Test
    fun `turning the setting off while waiting for the turn keeps the source`() = runTest {
        converter.plan = { convertPlan(it) }
        converter.gate = CompletableDeferred()
        val step = step()
        val a = finished(1, "a.mkv")
        val b = finished(2, "b.mkv")
        val first = async { step.run(1, a) }
        val second = async { step.run(2, b) }
        runCurrent()

        preferences.setAutoConvert(false)
        runCurrent()

        assertSame(a, first.await())
        assertSame(b, second.await())
        assertEquals(2, convertingCalls)
        assertEquals(listOf(a), converter.started)
    }

    @Test
    fun `turning the setting off while converting stops ffmpeg and keeps the source`() = runTest {
        converter.plan = { convertPlan(it) }
        converter.gate = CompletableDeferred()
        val step = step()
        val file = finished(1, "a.mkv")
        val result = async { step.run(1, file) }
        runCurrent()
        assertEquals(listOf(file), converter.started)

        preferences.setAutoConvert(false)
        runCurrent()

        assertTrue(result.isCompleted)
        assertSame(file, result.await())
        assertEquals("source", file.readText())
        assertEquals(listOf(file), converter.cancelled)
        assertFalse(tempFiles.conversionDirFor(1).exists())
        assertEquals("", log)

        // Turning it on again does not touch the finished item; the next one converts.
        preferences.setAutoConvert(true)
        converter.gate = null
        val next = finished(2, "b.mkv")
        assertEquals("converted.mp4", step.run(2, next).name)
    }

    @Test
    fun `turning the setting off as the conversion ends leaves one complete file`() = runTest {
        converter.plan = { convertPlan(it) }
        converter.gate = CompletableDeferred()
        val step = step()
        val file = finished(1, "a.mkv")
        val result = async { step.run(1, file) }
        runCurrent()

        converter.gate!!.complete(Result.success(Unit))
        preferences.setAutoConvert(false)
        runCurrent()

        val kept = result.await()
        assertEquals(listOf(kept), tempFiles.finishedDirFor(1).listFiles()!!.toList())
        assertEquals(if (kept == file) "source" else "converted", kept.readText())
        assertFalse(tempFiles.conversionDirFor(1).exists())
    }

    @Test
    fun `playable or no video keeps the file without logging`() = runTest {
        val step = step()
        val file = finished(1, "a.mp4")
        assertSame(file, step.run(1, file))
        converter.plan = { ConversionPlan.Keep(KeepReason.NO_VIDEO) }
        assertSame(file, step.run(1, file))
        assertEquals(0, convertingCalls)
        assertEquals("", log)
    }

    @Test
    fun `probe failure keeps the file and is logged`() = runTest {
        converter.plan = { ConversionPlan.Keep(KeepReason.PROBE_FAILED, "ffprobe exit=1") }
        val step = step()
        val file = finished(1, "a.mkv")
        assertSame(file, step.run(1, file))
        assertTrue(file.exists())
        assertEquals(0, convertingCalls)
        assertTrue(log.contains("POSTPROCESS_ERROR"))
        assertTrue(log.contains("PROBE_FAILED"))

        converter.plan = { ConversionPlan.Keep(KeepReason.DECODERS_UNKNOWN) }
        step.run(1, file)
        assertTrue(log.contains("DECODERS_UNKNOWN"))
    }

    @Test
    fun `not enough space skips the conversion after entering CONVERTING`() = runTest {
        converter.plan = { convertPlan(it, durationSeconds = 10.6) }
        // Needs 10 MiB + 50 MiB.
        storage.free = 60L * 1024 * 1024 - 1
        val step = step()
        val file = finished(1, "a.mkv")

        assertSame(file, step.run(1, file))

        assertEquals(1, convertingCalls)
        assertTrue(converter.started.isEmpty())
        assertTrue(file.exists())
        assertTrue(log.contains("no space"))
        assertTrue(log.contains("hevc Main 10 yuv420p10le 3840x2160 23.976fps"))
    }

    @Test
    fun `exactly enough space converts`() = runTest {
        converter.plan = { convertPlan(it, durationSeconds = 10.6) }
        storage.free = 60L * 1024 * 1024
        val step = step()
        val file = finished(1, "a.mkv")
        step.run(1, file)
        assertEquals(1, converter.started.size)
    }

    @Test
    fun `free space is checked when the turn comes, after the running conversion`() = runTest {
        converter.plan = { convertPlan(it, durationSeconds = 10.6) }
        converter.gate = CompletableDeferred()
        storage.free = 60L * 1024 * 1024
        val step = step()
        val a = finished(1, "a.mkv")
        val b = finished(2, "b.mkv")

        val first = async { step.run(1, a) }
        val second = async { step.run(2, b) }
        runCurrent()
        // Both are CONVERTING, only the first started; the second has not looked at the free space yet.
        assertEquals(2, convertingCalls)
        assertEquals(listOf(a), converter.started)
        assertEquals("", log)

        // The running conversion used the space the second item was counting on.
        storage.free = 60L * 1024 * 1024 - 1
        converter.gate!!.complete(Result.success(Unit))
        runCurrent()

        assertEquals("converted.mp4", first.await().name)
        assertSame(b, second.await())
        assertEquals(listOf(a), converter.started)
        assertTrue(b.exists())
        assertTrue(log.contains("no space"))
    }

    @Test
    fun `success replaces the source with the converted mp4 in done`() = runTest {
        converter.plan = { convertPlan(it) }
        val step = step()
        val file = finished(1, "clip.mkv")
        converter.onStart = { plan, output ->
            assertSame(file, plan.source)
            assertEquals(File(tempFiles.conversionDirFor(1), "converted.mp4"), output)
        }

        val result = step.run(1, file)

        assertFalse(file.exists())
        assertEquals(File(tempFiles.finishedDirFor(1), "converted.mp4"), result)
        assertEquals("converted", result.readText())
        assertEquals(listOf("converted.mp4"), tempFiles.finishedDirFor(1).list()!!.toList())
        assertFalse(tempFiles.conversionDirFor(1).exists())
        assertEquals(1, convertingCalls)
        assertEquals(listOf<Float?>(0.45f), progress)
        assertEquals("", log)
    }

    @Test
    fun `ffmpeg failure deletes the partial output, logs exit and tail and keeps the source`() = runTest {
        converter.plan = { convertPlan(it) }
        converter.gate = CompletableDeferred(Result.failure(FakeConverter.exitFailure(1)))
        val step = step()
        val file = finished(1, "a.mkv")

        assertSame(file, step.run(1, file))

        assertTrue(file.exists())
        assertFalse(tempFiles.conversionDirFor(1).exists())
        assertTrue(log.contains("convert failed: exit=1"))
        // Only the last 20 lines of the ffmpeg output.
        assertTrue(log.contains("line 30"))
        assertTrue(log.contains("line 11"))
        assertFalse(log.contains("line 10\\n"))
    }

    @Test
    fun `unexpected errors also fall back to the source`() = runTest {
        converter.plan = { convertPlan(it) }
        converter.gate = CompletableDeferred(Result.failure(java.io.IOException("EIO")))
        val step = step()
        val file = finished(1, "a.mkv")
        assertSame(file, step.run(1, file))
        assertTrue(log.contains("IOException"))
    }

    @Test
    fun `only one ffmpeg runs at a time`() = runTest {
        converter.plan = { convertPlan(it) }
        converter.gate = CompletableDeferred()
        val step = step()
        val a = finished(1, "a.mkv")
        val b = finished(2, "b.mkv")

        val first = async { step.run(1, a) }
        val second = async { step.run(2, b) }
        runCurrent()
        assertEquals(2, convertingCalls)
        assertEquals(listOf(a), converter.started)

        converter.gate!!.complete(Result.success(Unit))
        runCurrent()
        assertEquals(listOf(a, b), converter.started)
        assertEquals("converted.mp4", first.await().name)
        assertEquals("converted.mp4", second.await().name)
    }
}
