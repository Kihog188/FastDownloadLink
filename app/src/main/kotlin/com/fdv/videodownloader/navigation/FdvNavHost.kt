package com.fdv.videodownloader.navigation

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import com.fdv.videodownloader.core.designsystem.util.FdvMessenger
import com.fdv.videodownloader.feature.downloads.navigation.DownloadsDestination
import com.fdv.videodownloader.feature.downloads.navigation.DownloadsStartTab
import com.fdv.videodownloader.feature.downloads.navigation.downloadsScreen
import com.fdv.videodownloader.feature.home.navigation.HomeDestination
import com.fdv.videodownloader.feature.home.navigation.finishFilePicker
import com.fdv.videodownloader.feature.home.navigation.homeScreen
import com.fdv.videodownloader.feature.home.navigation.navigateToFilePicker
import com.fdv.videodownloader.feature.settings.navigation.navigateToLicenseDetail
import com.fdv.videodownloader.feature.settings.navigation.navigateToLicenses
import com.fdv.videodownloader.feature.settings.navigation.settingsScreens
import kotlinx.coroutines.flow.Flow

/** Crossfade only, 150ms; no slide, no shared element. */
private const val FADE_MILLIS = 150

@Composable
fun FdvNavHost(
    navController: NavHostController,
    messenger: FdvMessenger,
    downloadsScrollToTop: Flow<Unit>,
    modifier: Modifier = Modifier,
) {
    NavHost(
        navController = navController,
        startDestination = HomeDestination,
        modifier = modifier,
        enterTransition = { fadeIn(tween(FADE_MILLIS)) },
        exitTransition = { fadeOut(tween(FADE_MILLIS)) },
        popEnterTransition = { fadeIn(tween(FADE_MILLIS)) },
        popExitTransition = { fadeOut(tween(FADE_MILLIS)) },
    ) {
        homeScreen(
            onNavigateToDownloads = { navController.navigateToDownloadsFresh() },
            onOpenFilePicker = navController::navigateToFilePicker,
            onFilePickerAdded = navController::finishFilePicker,
            onBack = { navController.popBackStack() },
            messenger = messenger,
        )
        downloadsScreen(
            messenger = messenger,
            scrollToTopRequests = downloadsScrollToTop,
        )
        settingsScreens(
            onNavigateToLicenses = navController::navigateToLicenses,
            onNavigateToLicenseDetail = navController::navigateToLicenseDetail,
            onBack = { navController.popBackStack() },
            messenger = messenger,
        )
    }
}

/** Bottom-bar navigation: keep one copy of each top-level destination and restore its state. */
internal fun NavController.navigateTopLevel(route: Any) = navigate(route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

/**
 * Downloads always opens on "Downloading": every entry from elsewhere (bottom bar,
 * snackbar "View", notification) creates a fresh back-stack entry instead of restoring the previous tab.
 */
internal fun NavController.navigateToDownloadsFresh(
    destination: DownloadsDestination = DownloadsDestination(startTab = DownloadsStartTab.ACTIVE),
) = navigate(destination) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    restoreState = false
}
