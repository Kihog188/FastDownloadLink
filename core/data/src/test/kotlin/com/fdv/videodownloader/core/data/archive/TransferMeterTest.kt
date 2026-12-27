package com.fdv.videodownloader.core.data.archive

import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TransferMeterTest {

    private var now = 10_000L
    private val clock = object : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = Instant.ofEpochMilli(now)
    }
    private val meter = TransferMeter(clock)

    @Test
    fun `reports at most twice a second but always the end`() {
        assertNotNull(meter.update(0, 1_000))
        now += 499
        assertNull(meter.update(100, 1_000))
        now += 1
        assertNotNull(meter.update(200, 1_000))
        now += 1
        assertEquals(1f, meter.update(1_000, 1_000)?.fraction)
    }

    @Test
    fun `speed is the average of the last seconds`() {
        meter.update(0, 100_000)
        repeat(10) { step ->
            now += 500
            meter.update((step + 1) * 500L, 100_000)
        }
        now += 5_000
        val progress = meter.update(55_000, 100_000)!!
        assertEquals(10_000L, progress.bytesPerSecond)
        assertEquals(4L, progress.etaSeconds)
        assertEquals(0.55f, progress.fraction!!, 0.001f)
    }

    @Test
    fun `a resumed download does not count the bytes it already had`() {
        val first = meter.update(50_000, 100_000)!!
        assertNull(first.bytesPerSecond)
        now += 1_000
        assertEquals(1_000L, meter.update(51_000, 100_000)!!.bytesPerSecond)
    }

    @Test
    fun `starting over or moving the clock back resets the speed`() {
        meter.update(50_000, 100_000)
        now += 1_000
        assertNull(meter.update(10, 100_000)!!.bytesPerSecond)
        now -= 60_000
        assertNull(meter.update(20, 100_000)!!.bytesPerSecond)
    }

    @Test
    fun `unknown size has no fraction and no remaining time`() {
        meter.update(0, null)
        now += 1_000
        val progress = meter.update(500, null)!!
        assertNull(progress.fraction)
        assertNull(progress.etaSeconds)
        assertEquals(500L, progress.bytesPerSecond)
    }
}
