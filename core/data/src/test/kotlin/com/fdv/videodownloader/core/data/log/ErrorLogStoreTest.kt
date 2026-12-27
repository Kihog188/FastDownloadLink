package com.fdv.videodownloader.core.data.log

import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.Platform
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Technical details are kept locally (time, platform, code, engine/app version, short log), rotated at 1 MB. */
@OptIn(ExperimentalCoroutinesApi::class)
class ErrorLogStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val file get() = File(tmp.root, "logs/errors.log")

    private fun store(engineVersion: suspend () -> String? = { "2026.12.10" }, dispatcher: TestDispatcher) =
        ErrorLogStore(file, { "1.0.0" }, engineVersion, dispatcher) { 1_700_000_000_000L }

    @Test
    fun `one json line with every field`() = runTest {
        val log = store(dispatcher = UnconfinedTestDispatcher(testScheduler))
        log.append(ErrorCode.LOGIN_REQUIRED, "ERROR: [Instagram] login required", Platform.INSTAGRAM)
        assertEquals(
            "{\"time\":1700000000000,\"code\":\"LOGIN_REQUIRED\",\"platform\":\"INSTAGRAM\",\"engine\":\"2026.12.10\"," +
                "\"app\":\"1.0.0\",\"detail\":\"ERROR: [Instagram] login required\"}",
            file.readLines().single(),
        )
    }

    @Test
    fun `quotes and newlines in the detail are escaped so each entry stays on one line`() = runTest {
        val log = store(dispatcher = UnconfinedTestDispatcher(testScheduler))
        log.append(ErrorCode.UNKNOWN, "Traceback:\n  File \"x.py\"\n\tboom")
        val lines = file.readLines()
        assertEquals(1, lines.size)
        assertTrue(lines[0], lines[0].contains("Traceback:\\n  File \\\"x.py\\\"\\n\\tboom"))
    }

    @Test
    fun `long detail is shortened keeping the tail`() = runTest {
        val log = store(dispatcher = UnconfinedTestDispatcher(testScheduler))
        log.append(ErrorCode.UNKNOWN, "a".repeat(10_000) + "END")
        val line = file.readText()
        assertTrue(line.contains("END"))
        assertTrue(line.length < ErrorLogStore.MAX_DETAIL_CHARS + 300)
    }

    @Test
    fun `only the host of urls is kept, and before the detail is shortened`() = runTest {
        val log = store(dispatcher = UnconfinedTestDispatcher(testScheduler))
        log.append(
            ErrorCode.NETWORK,
            "GET https://user:SECRET0@media.example.com/sig/SECRET1/v.mp4?exp=1 failed, 'HTTP://example.com/a?token=SECRET2' <https://example.com/b?k=SECRET3> why? " +
                "https://media.example.com/sig/" + "S".repeat(5_000) + " END",
        )
        val line = file.readText()
        assertTrue(line, line.contains("GET https://media.example.com failed, 'HTTP://example.com' <https://example.com> why? "))
        assertTrue(line, line.contains("https://media.example.com END"))
        assertFalse(line, line.contains("SECRET") || line.contains("SSSS"))
    }

    @Test
    fun `engine version failure does not prevent logging`() = runTest {
        val log = store(engineVersion = { throw IllegalStateException("not ready") }, dispatcher = UnconfinedTestDispatcher(testScheduler))
        log.append(ErrorCode.NETWORK, null)
        assertTrue(file.readText().contains("\"engine\":null"))
    }

    @Test
    fun `rotates at 1 MB keeping one previous file`() = runTest {
        file.parentFile!!.mkdirs()
        file.writeText("x".repeat(ErrorLogStore.MAX_BYTES.toInt() + 10))
        val log = store(dispatcher = UnconfinedTestDispatcher(testScheduler))
        log.append(ErrorCode.TIMEOUT, null)
        val previous = File(file.parentFile, "errors.log.1")
        assertTrue(previous.exists())
        assertEquals(ErrorLogStore.MAX_BYTES + 10, previous.length())
        assertEquals(1, file.readLines().size)
    }
}
