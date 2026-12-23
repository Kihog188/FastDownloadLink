package com.fdv.videodownloader.feature.downloads.ui

import android.app.Activity
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fdv.videodownloader.core.designsystem.util.CollectEffects
import com.fdv.videodownloader.core.designsystem.util.FdvMessenger
import com.fdv.videodownloader.core.designsystem.util.copyToClipboard
import com.fdv.videodownloader.core.designsystem.util.openAppSettings
import com.fdv.videodownloader.core.designsystem.util.openContent
import com.fdv.videodownloader.core.designsystem.util.openNotificationSettings
import com.fdv.videodownloader.core.designsystem.util.shareContent
import com.fdv.videodownloader.feature.downloads.R
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Wires [DownloadsViewModel] to [DownloadsScreen]: state, effects (open / share / copy / system settings /
 * delete consent), ON_RESUME refresh and "tap the bottom-bar item again" = scroll the current tab to the top.
 */
@Composable
fun DownloadsRoute(
    messenger: FdvMessenger,
    modifier: Modifier = Modifier,
    scrollToTopRequests: Flow<Unit> = emptyFlow(),
    viewModel: DownloadsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val pagerState = rememberPagerState(initialPage = uiState.tab.ordinal) { DownloadsTab.entries.size }
    val activeListState = rememberLazyListState()
    val completedListState = rememberLazyListState()

    val deleteConsent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        viewModel.onEvent(DownloadsEvent.DeleteConsentResult(granted = result.resultCode == Activity.RESULT_OK))
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onEvent(DownloadsEvent.ScreenResumed)
    }

    LaunchedEffect(scrollToTopRequests) {
        scrollToTopRequests.collect {
            val list = if (pagerState.currentPage == DownloadsTab.ACTIVE.ordinal) activeListState else completedListState
            list.animateScrollToItem(0)
        }
    }

    CollectEffects(viewModel.effects) { effect ->
        when (effect) {
            is DownloadsEffect.OpenFile ->
                if (!context.openContent(effect.contentUri, effect.mimeType)) {
                    messenger.showDownloadsMessage(context, DownloadsMessage.NoAppToOpen)
                }
            is DownloadsEffect.ShareFile ->
                if (!context.shareContent(effect.contentUri, effect.mimeType)) {
                    messenger.showDownloadsMessage(context, DownloadsMessage.NoAppToOpen)
                }
            is DownloadsEffect.CopyToClipboard -> {
                context.copyToClipboard(effect.text)
                messenger.showDownloadsMessage(context, DownloadsMessage.Copied)
            }
            is DownloadsEffect.RequestDeleteConsent ->
                deleteConsent.launch(IntentSenderRequest.Builder(effect.intentSender).build())
            DownloadsEffect.OpenNotificationSettings -> context.openNotificationSettings()
            DownloadsEffect.OpenAppSettings -> context.openAppSettings()
            is DownloadsEffect.ShowMessage -> messenger.showDownloadsMessage(context, effect.message)
        }
    }

    DownloadsScreen(
        uiState = uiState,
        onEvent = viewModel::onEvent,
        modifier = modifier,
        pagerState = pagerState,
        activeListState = activeListState,
        completedListState = completedListState,
    )
}

private fun FdvMessenger.showDownloadsMessage(context: Context, message: DownloadsMessage) {
    val text = when (message) {
        DownloadsMessage.Added -> context.getString(R.string.downloads_snack_added)
        DownloadsMessage.Copied -> context.getString(R.string.downloads_snack_copied)
        DownloadsMessage.NoAppToOpen -> context.getString(R.string.downloads_snack_no_app)
        is DownloadsMessage.EngineUpdated -> context.getString(R.string.downloads_snack_engine_updated, message.version)
        DownloadsMessage.EngineUpToDate -> context.getString(R.string.downloads_snack_engine_latest)
        DownloadsMessage.EngineUpdateFailed -> context.getString(R.string.downloads_snack_engine_failed)
        DownloadsMessage.EngineBusy -> context.getString(R.string.downloads_snack_engine_busy)
    }
    // Already on Downloads: "Added" needs no "View" action here.
    show(text, null, null)
}
