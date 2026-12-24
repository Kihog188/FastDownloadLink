package com.fdv.videodownloader.feature.home.navigation

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs the real Navigation back stack: the picker's "rows added" result written by [finishFilePicker]
 * must reach the Home destination through its back-stack entry, exactly once.
 */
@RunWith(AndroidJUnit4::class)
class FilePickerResultNavTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var navController: NavHostController
    private var results = 0

    private fun setUp() {
        compose.setContent {
            val controller = rememberNavController()
            navController = controller
            NavHost(navController = controller, startDestination = HomeDestination) {
                composable<HomeDestination> { entry ->
                    val listEnqueued = remember(entry) { entry.savedStateHandle.listEnqueuedResults() }
                    LaunchedEffect(listEnqueued) { listEnqueued.collect { results++ } }
                    Column {
                        Text("home")
                        Button(
                            onClick = { controller.navigateToFilePicker(LIST_ID) },
                            modifier = Modifier.testTag(OPEN),
                        ) { Text("open") }
                    }
                }
                composable<FilePickerDestination> { entry ->
                    val route = entry.toRoute<FilePickerDestination>()
                    Button(
                        onClick = { controller.finishFilePicker() },
                        modifier = Modifier.testTag(ADD),
                    ) { Text(route.listId) }
                }
            }
        }
    }

    private fun isOn(route: kotlin.reflect.KClass<*>): Boolean =
        navController.currentDestination?.hasRoute(route) == true

    @Test
    fun finishFilePicker_deliversOneResultToHome_andClearsTheFlag() {
        setUp()
        compose.onNodeWithTag(OPEN).performClick()
        compose.waitForIdle()
        assertTrue(isOn(FilePickerDestination::class))

        compose.onNodeWithTag(ADD).performClick()
        compose.waitForIdle()

        assertTrue(isOn(HomeDestination::class))
        assertEquals(1, results)
        val homeEntry = navController.currentBackStackEntry!!
        assertEquals(false, homeEntry.savedStateHandle.get<Boolean>(HomeNavKeys.LIST_ENQUEUED))
    }

    @Test
    fun twoRoundTrips_deliverTwoResults() {
        setUp()
        repeat(2) {
            compose.onNodeWithTag(OPEN).performClick()
            compose.waitForIdle()
            compose.onNodeWithTag(ADD).performClick()
            compose.waitForIdle()
        }
        assertEquals(2, results)
    }

    @Test
    fun openingThePickerTwice_keepsOnePickerOnTheStack() {
        setUp()
        compose.runOnUiThread {
            navController.navigateToFilePicker(LIST_ID)
            navController.navigateToFilePicker(LIST_ID)
        }
        compose.waitForIdle()
        val pickers = navController.currentBackStack.value.count {
            it.destination.hasRoute(FilePickerDestination::class)
        }
        assertEquals(1, pickers)
    }

    @Test
    fun backWithoutAdding_deliversNothing() {
        setUp()
        compose.onNodeWithTag(OPEN).performClick()
        compose.waitForIdle()
        compose.runOnUiThread { navController.popBackStack() }
        compose.waitForIdle()
        assertTrue(isOn(HomeDestination::class))
        assertEquals(0, results)
    }

    private companion object {
        const val LIST_ID = "ListId01"
        const val OPEN = "open"
        const val ADD = "add"
    }
}
