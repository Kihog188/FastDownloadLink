package com.fdv.videodownloader.feature.home.navigation

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ListEnqueuedResultsTest {

    @Test
    fun `each result is delivered once and the flag is reset`() = runTest {
        val handle = SavedStateHandle()
        handle.listEnqueuedResults().test {
            expectNoEvents()
            handle[HomeNavKeys.LIST_ENQUEUED] = true
            awaitItem()
            assertEquals(false, handle.get<Boolean>(HomeNavKeys.LIST_ENQUEUED))
            expectNoEvents()

            handle[HomeNavKeys.LIST_ENQUEUED] = true
            awaitItem()
            expectNoEvents()
        }
    }

    @Test
    fun `a flag already set before collecting is delivered`() = runTest {
        val handle = SavedStateHandle(mapOf(HomeNavKeys.LIST_ENQUEUED to true))
        handle.listEnqueuedResults().test {
            awaitItem()
            assertEquals(false, handle.get<Boolean>(HomeNavKeys.LIST_ENQUEUED))
            expectNoEvents()
        }
    }
}
