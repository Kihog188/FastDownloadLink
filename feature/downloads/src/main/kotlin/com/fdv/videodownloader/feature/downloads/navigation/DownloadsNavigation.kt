package com.fdv.videodownloader.feature.downloads.navigation

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavOptions
import androidx.navigation.compose.composable
import com.fdv.videodownloader.core.designsystem.util.FdvMessenger
import com.fdv.videodownloader.feature.downloads.ui.DownloadsRoute
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/**
 * The screen always opens on the Active tab. AUTO and ACTIVE both resolve to Active;
 * COMPLETED is only for an explicit request.
 */
enum class DownloadsStartTab { AUTO, ACTIVE, COMPLETED }

@Serializable
data class DownloadsDestination(
    val startTab: DownloadsStartTab = DownloadsStartTab.AUTO,
    /** Item to scroll to (failure notification); NO_ITEM = none. */
    val focusItemId: Long = NO_ITEM,
) {
    companion object {
        const val NO_ITEM = -1L
    }
}

fun NavController.navigateToDownloads(
    destination: DownloadsDestination = DownloadsDestination(),
    navOptions: NavOptions? = null,
) = navigate(destination, navOptions)

/** [scrollToTopRequests]: emits when the bottom-bar item is tapped while Downloads is showing. */
fun NavGraphBuilder.downloadsScreen(
    messenger: FdvMessenger,
    scrollToTopRequests: Flow<Unit>,
) {
    composable<DownloadsDestination> {
        DownloadsRoute(messenger = messenger, scrollToTopRequests = scrollToTopRequests)
    }
}
