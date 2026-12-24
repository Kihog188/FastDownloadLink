package com.fdv.videodownloader.feature.home.ui

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fdv.videodownloader.core.common.ui.messageRes
import com.fdv.videodownloader.core.designsystem.util.CollectEffects
import com.fdv.videodownloader.core.designsystem.util.FdvMessenger
import com.fdv.videodownloader.core.designsystem.util.openContent
import com.fdv.videodownloader.feature.home.R
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Wires [HomeViewModel] to [HomeScreen]: state, one-off effects, runtime permissions, snackbars.
 *
 * [listEnqueued]: one emission per "rows added" result of the file picker, read from Home's back-stack entry.
 */
@Composable
fun HomeRoute(
    onNavigateToDownloads: () -> Unit,
    onOpenFilePicker: (listId: String) -> Unit,
    messenger: FdvMessenger,
    modifier: Modifier = Modifier,
    listEnqueued: Flow<Unit> = emptyFlow(),
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val navigateToDownloads by rememberUpdatedState(onNavigateToDownloads)
    val openFilePicker by rememberUpdatedState(onOpenFilePicker)

    val storagePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        viewModel.onEvent(HomeEvent.StoragePermissionResult(granted))
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        viewModel.onEvent(HomeEvent.NotificationPermissionResult(granted))
    }

    LaunchedEffect(listEnqueued, viewModel) {
        listEnqueued.collect { viewModel.onEvent(HomeEvent.ListEnqueued) }
    }

    CollectEffects(viewModel.effects) { effect ->
        when (effect) {
            is HomeEffect.ShowMessage -> messenger.showHomeMessage(context, effect.message) { navigateToDownloads() }
            HomeEffect.RequestStoragePermission ->
                storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            HomeEffect.RequestNotificationPermission ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    viewModel.onEvent(HomeEvent.NotificationPermissionResult(granted = true))
                }
            HomeEffect.NavigateToDownloads -> navigateToDownloads()
            is HomeEffect.OpenFile ->
                if (!context.openContent(effect.contentUri, effect.mimeType)) {
                    messenger.showHomeMessage(context, HomeMessage.NoAppToOpen) {}
                }
            // A second tap during the enter transition must not stack another picker.
            is HomeEffect.OpenFilePicker ->
                if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    openFilePicker(effect.listId)
                }
        }
    }

    HomeScreen(uiState = uiState, onEvent = viewModel::onEvent, modifier = modifier)
}

private fun FdvMessenger.showHomeMessage(context: Context, message: HomeMessage, onView: () -> Unit) {
    val text = when (message) {
        HomeMessage.Added -> context.getString(R.string.home_snack_added)
        HomeMessage.NoLinkFound -> context.getString(R.string.home_snack_no_link)
        is HomeMessage.EngineUpdated -> context.getString(R.string.home_snack_engine_updated, message.version)
        HomeMessage.EngineUpToDate -> context.getString(R.string.home_snack_engine_latest)
        HomeMessage.EngineUpdateFailed -> context.getString(R.string.home_snack_engine_failed)
        HomeMessage.EngineBusy -> context.getString(R.string.home_snack_engine_busy)
        HomeMessage.NoAppToOpen -> context.getString(R.string.home_snack_no_app)
        HomeMessage.FileMissing -> context.getString(R.string.home_snack_file_missing)
        is HomeMessage.Error -> context.getString(message.code.messageRes())
    }
    if (message == HomeMessage.Added) {
        show(text, context.getString(R.string.home_snack_view), onView)
    } else {
        show(text, null, null)
    }
}
