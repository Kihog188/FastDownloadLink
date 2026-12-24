package com.fdv.videodownloader.feature.home.navigation

import androidx.compose.runtime.remember
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavOptions
import androidx.navigation.compose.composable
import com.fdv.videodownloader.core.designsystem.util.FdvMessenger
import com.fdv.videodownloader.feature.home.ui.HomeRoute
import com.fdv.videodownloader.feature.home.ui.picker.FilePickerRoute
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable

@Serializable
data object HomeDestination

/** File picker of a multi-file list. Only the id travels in the route; the list itself is cached in memory. */
@Serializable
data class FilePickerDestination(val listId: String)

/**
 * Keys written into the SavedStateHandle of Home's NavBackStackEntry by its child screens.
 * This handle belongs to the back-stack entry, not to HomeViewModel's own SavedStateHandle,
 * so the Home destination reads it and forwards each result to the ViewModel as an event.
 */
object HomeNavKeys {
    /** true once the file picker has added rows to the queue. */
    const val LIST_ENQUEUED = "home_list_enqueued"
}

fun NavController.navigateToHome(navOptions: NavOptions? = null) = navigate(HomeDestination, navOptions)

/** Single top: a second tap on "Download" while the picker is opening does not push a second picker. */
fun NavController.navigateToFilePicker(listId: String) = navigate(FilePickerDestination(listId)) {
    launchSingleTop = true
}

/** Pops the picker and tells the Home entry that rows were added. */
fun NavController.finishFilePicker() {
    previousBackStackEntry?.savedStateHandle?.set(HomeNavKeys.LIST_ENQUEUED, true)
    popBackStack()
}

/**
 * Emits once per "rows added" result written by [finishFilePicker] and resets the flag, so the
 * result is consumed exactly once even across recomposition and configuration changes.
 * A flag still set after process death is delivered when Home is composed again.
 */
fun SavedStateHandle.listEnqueuedResults(): Flow<Unit> =
    getStateFlow(HomeNavKeys.LIST_ENQUEUED, false)
        .filter { it }
        .map { set(HomeNavKeys.LIST_ENQUEUED, false) }

/**
 * Registers Home and its file picker.
 *
 * [onNavigateToDownloads]: snackbar "View" after adding a download -> Downloads, tab Active.
 * [onOpenFilePicker]: "Download" under a list preview.
 * [onFilePickerAdded]: rows were added from the picker; expected to call [finishFilePicker].
 * [onBack]: back arrow of the picker, or the picker closing itself.
 */
fun NavGraphBuilder.homeScreen(
    onNavigateToDownloads: () -> Unit,
    onOpenFilePicker: (listId: String) -> Unit,
    onFilePickerAdded: () -> Unit,
    onBack: () -> Unit,
    messenger: FdvMessenger,
) {
    composable<HomeDestination> { entry ->
        val listEnqueued = remember(entry) { entry.savedStateHandle.listEnqueuedResults() }
        HomeRoute(
            onNavigateToDownloads = onNavigateToDownloads,
            onOpenFilePicker = onOpenFilePicker,
            listEnqueued = listEnqueued,
            messenger = messenger,
        )
    }
    composable<FilePickerDestination> {
        FilePickerRoute(
            onBack = onBack,
            onAdded = onFilePickerAdded,
            messenger = messenger,
        )
    }
}
