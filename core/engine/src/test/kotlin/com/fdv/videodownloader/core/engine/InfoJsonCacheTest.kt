package com.fdv.videodownloader.core.engine

import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class InfoJsonCacheTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private class TestClock(var now: Long) : Clock() {
        override fun millis() = now
        override fun instant(): Instant = Instant.ofEpochMilli(now)
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
    }

    private val clock = TestClock(1_700_000_000_000)
    private lateinit var dir: File
    private lateinit var cache: InfoJsonCache

    @Before
    fun setUp() {
        dir = File(tmp.root, "info")
        cache = InfoJsonCache(dir, clock)
    }

    private fun url(n: Int) = "https://example.com/watch?v=$n"

    @Test
    fun `stored info is found again for the same url`() {
        assertTrue(cache.put(url(1), """{"id":"1"}"""))
        assertEquals("""{"id":"1"}""", cache.findFresh(url(1))!!.readText())
    }

    @Test
    fun `a different url does not match`() {
        cache.put(url(1), "{}")
        assertNull(cache.findFresh(url(2)))
        assertNull(cache.findFresh(url(1) + "&t=30"))
    }

    @Test
    fun `file name is a hash and does not reveal the url`() {
        val key = InfoJsonCache.keyFor(url(1))
        assertTrue(key.matches(Regex("[0-9a-f]{64}")))
        assertEquals(key, InfoJsonCache.keyFor(url(1)))
        assertNotEquals(key, InfoJsonCache.keyFor(url(2)))
        cache.put(url(1), "{}")
        assertEquals(listOf("$key.json"), dir.list()!!.toList())
    }

    @Test
    fun `entry is usable up to the max age and deleted after it`() {
        cache.put(url(1), "{}")
        clock.now += InfoJsonCache.MAX_AGE_MS
        val file = cache.findFresh(url(1))
        assertNotNull(file)
        clock.now += 1_000
        assertNull(cache.findFresh(url(1)))
        assertFalse(file!!.exists())
    }

    @Test
    fun `entry from the future is not used`() {
        cache.put(url(1), "{}")
        clock.now -= 60_000
        assertNull(cache.findFresh(url(1)))
    }

    @Test
    fun `a new preview replaces the entry and restarts its age`() {
        cache.put(url(1), "old")
        clock.now += InfoJsonCache.MAX_AGE_MS - 1_000
        assertTrue(cache.put(url(1), "new"))
        clock.now += InfoJsonCache.MAX_AGE_MS - 1_000
        assertEquals("new", cache.findFresh(url(1))!!.readText())
    }

    @Test
    fun `oldest entries are evicted above the limit`() {
        repeat(InfoJsonCache.MAX_ENTRIES + 2) { n ->
            cache.put(url(n), "{}")
            clock.now += 1_000
        }
        assertEquals(InfoJsonCache.MAX_ENTRIES, dir.list()!!.size)
        assertNull(cache.findFresh(url(0)))
        assertNull(cache.findFresh(url(1)))
        assertNotNull(cache.findFresh(url(2)))
        assertNotNull(cache.findFresh(url(InfoJsonCache.MAX_ENTRIES + 1)))
    }

    @Test
    fun `sweep removes expired entries and interrupted writes only`() {
        cache.put(url(1), "{}")
        clock.now += InfoJsonCache.MAX_AGE_MS
        cache.put(url(2), "{}")
        File(dir, "half.json.tmp").writeText("{")
        clock.now += 1_000
        cache.sweep()
        assertEquals(listOf(InfoJsonCache.keyFor(url(2)) + ".json"), dir.list()!!.toList())
    }

    @Test
    fun `remove deletes one entry and clear deletes all`() {
        repeat(3) { cache.put(url(it), "{}") }
        cache.remove(url(0))
        assertNull(cache.findFresh(url(0)))
        assertNotNull(cache.findFresh(url(1)))
        cache.clear()
        assertEquals(0, dir.list()!!.size)
    }

    @Test
    fun `missing directory is an empty cache`() {
        assertNull(cache.findFresh(url(1)))
        cache.sweep()
        cache.remove(url(1))
        cache.clear()
    }

    @Test
    fun `a write failure is reported and not thrown`() {
        val blocked = tmp.newFile("not-a-directory")
        assertFalse(InfoJsonCache(blocked, clock).put(url(1), "{}"))
    }
}
