package com.fdv.videodownloader.feature.home.navigation

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavOptions
import androidx.navigation.compose.composable
import com.fdv.videodownloader.core.designsystem.util.FdvMessenger
import com.fdv.videodownloader.feature.home.ui.HomeRoute
import kotlinx.serialization.Serializable

@Serializable
data object HomeDestination

fun NavController.navigateToHome(navOptions: NavOptions? = null) = navigate(HomeDestination, navOptions)

/** [onNavigateToDownloads]: snackbar "View" after adding a download -> Downloads, tab Active. */
fun NavGraphBuilder.homeScreen(
    onNavigateToDownloads: () -> Unit,
    messenger: FdvMessenger,
) {
    composable<HomeDestination> {
        HomeRoute(onNavigateToDownloads = onNavigateToDownloads, messenger = messenger)
    }
}
