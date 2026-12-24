package com.fdv.videodownloader.core.domain

import com.fdv.videodownloader.core.data.network.NetworkStatus
import com.fdv.videodownloader.core.data.repository.EngineRepository
import com.fdv.videodownloader.core.data.repository.EngineUpdateCheckRepository
import com.fdv.videodownloader.core.model.EngineState
import com.fdv.videodownloader.core.model.EngineUpdateState
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoUpdateEngineUseCaseTest {

    private val day = 24L * 60 * 60 * 1000
    private val now = 1_000L * day
    private val clock = Clock.fixed(Instant.ofEpochMilli(now), ZoneOffset.UTC)

    private val updateEngine = mockk<UpdateEngineUseCase>()
    private val engineRepository = mockk<EngineRepository> {
        every { engineState } returns MutableStateFlow(EngineState.READY)
    }
    private val checkRepository = mockk<EngineUpdateCheckRepository>(relaxed = true)
    private val network = mockk<NetworkStatus> { every { isOnline() } returns true }
    private val useCase = AutoUpdateEngineUseCase(updateEngine, engineRepository, checkRepository, network, clock)

    @Test
    fun `due when never checked`() = assertTrue(AutoUpdateEngineUseCase.isDue(null, now))

    @Test
    fun `not due within seven days`() = assertFalse(AutoUpdateEngineUseCase.isDue(now - 7 * day + 1, now))

    @Test
    fun `due at seven days or older`() {
        assertTrue(AutoUpdateEngineUseCase.isDue(now - 7 * day, now))
        assertTrue(AutoUpdateEngineUseCase.isDue(now - 30 * day, now))
    }

    @Test
    fun `due when the clock is behind the stored time`() = assertTrue(AutoUpdateEngineUseCase.isDue(now + day, now))

    @Test
    fun `records the time on UpToDate`() = runTest {
        coEvery { checkRepository.lastCheckAt() } returns null
        coEvery { updateEngine() } returns EngineUpdateOutcome.Done(EngineUpdateState.UpToDate)

        assertEquals(AutoUpdateOutcome.Done(EngineUpdateState.UpToDate), useCase())
        coVerify { checkRepository.setLastCheckAt(now) }
    }

    @Test
    fun `failure does not record the time`() = runTest {
        coEvery { checkRepository.lastCheckAt() } returns now - 8 * day
        coEvery { updateEngine() } returns EngineUpdateOutcome.Done(EngineUpdateState.Failed)

        useCase()

        coVerify(exactly = 0) { checkRepository.setLastCheckAt(any()) }
    }

    @Test
    fun `skips without updating when not due, offline or busy`() = runTest {
        coEvery { checkRepository.lastCheckAt() } returns now - day
        assertEquals(AutoUpdateOutcome.Skipped, useCase())

        coEvery { checkRepository.lastCheckAt() } returns null
        every { network.isOnline() } returns false
        assertEquals(AutoUpdateOutcome.Skipped, useCase())
        coVerify(exactly = 0) { updateEngine() }

        every { network.isOnline() } returns true
        coEvery { updateEngine() } returns EngineUpdateOutcome.Busy
        assertEquals(AutoUpdateOutcome.Skipped, useCase())
        coVerify(exactly = 0) { checkRepository.setLastCheckAt(any()) }
    }
}
