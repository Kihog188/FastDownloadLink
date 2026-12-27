package com.fdv.videodownloader.core.data.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpaceNeedsTest {

    private val gb = 1_000_000_000L

    @Test
    fun `one file needs its size twice`() {
        val need = SpaceNeeds.single(gb)
        assertTrue(need.fitsIn(2 * gb, 2 * gb, sameVolume = true))
        assertFalse(need.fitsIn(2 * gb - 1, 2 * gb - 1, sameVolume = true))
    }

    @Test
    fun `a list needs its total plus the largest files that run together`() {
        assertEquals(SpaceNeed(temp = 2 * gb, shared = 4 * gb), SpaceNeeds.list(List(4) { gb }, parallel = 2))
        assertEquals(SpaceNeed(temp = 12, shared = 15), SpaceNeeds.list(listOf(1, 7, 2, 5), parallel = 2))
        assertEquals(SpaceNeed(temp = 3, shared = 3), SpaceNeeds.list(listOf(3), parallel = 2))
        assertEquals(SpaceNeed(0, 0), SpaceNeeds.list(emptyList(), parallel = 2))
    }

    @Test
    fun `separate volumes are checked one by one`() {
        val need = SpaceNeed(temp = 2, shared = 4)
        assertTrue(need.fitsIn(tempFree = 2, sharedFree = 4, sameVolume = false))
        assertFalse(need.fitsIn(tempFree = 1, sharedFree = 100, sameVolume = false))
        assertFalse(need.fitsIn(tempFree = 100, sharedFree = 3, sameVolume = false))
    }

    @Test
    fun `an unreadable volume never blocks`() {
        assertTrue(SpaceNeeds.single(gb).fitsIn(Long.MAX_VALUE, Long.MAX_VALUE, sameVolume = true))
    }
}
