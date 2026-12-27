package com.fdv.videodownloader.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.fdv.videodownloader.R
import com.fdv.videodownloader.core.designsystem.component.FdvSnackbar
import com.fdv.videodownloader.core.designsystem.icon.FdvIcons
import com.fdv.videodownloader.core.designsystem.util.FdvMessenger
import com.fdv.videodownloader.feature.downloads.R as DownloadsR
import com.fdv.videodownloader.feature.downloads.navigation.DownloadsDestination
import com.fdv.videodownloader.feature.downloads.navigation.DownloadsStartTab
import com.fdv.videodownloader.feature.home.navigation.HomeDestination
import com.fdv.videodownloader.feature.settings.navigation.SettingsDestination
import com.fdv.videodownloader.navigation.AppNavRequest
import com.fdv.videodownloader.navigation.AppNavRequests
import com.fdv.videodownloader.navigation.FdvNavHost
import com.fdv.videodownloader.navigation.navigateToDownloadsFresh
import com.fdv.videodownloader.navigation.navigateTopLevel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

/** The three bottom-bar destinations. Labels always shown, no badge. */
private enum class TopLevel(
    val matches: (NavDestination) -> Boolean,
    @StringRes val label: Int,
    val selectedIcon: ImageVector,
    val icon: ImageVector,
    val testTag: String,
) {
    HOME({ it.hasRoute<HomeDestination>() }, R.string.nav_home, FdvIcons.Home, FdvIcons.HomeOutlined, "nav_home"),
    DOWNLOADS({ it.hasRoute<DownloadsDestination>() }, R.string.nav_downloads, FdvIcons.Download, FdvIcons.DownloadOutlined, "nav_downloads"),
    SETTINGS({ it.hasRoute<SettingsDestination>() }, R.string.nav_settings, FdvIcons.Settings, FdvIcons.SettingsOutlined, "nav_settings"),
}

private fun NavDestination?.topLevel(): TopLevel? =
    TopLevel.entries.firstOrNull { tl -> this?.hierarchy?.any(tl.matches) == true }

/**
 * App shell: Scaffold with the bottom bar (hidden on Licenses / License detail), one app-level SnackbarHost so
 * snackbars survive navigation, and the hand-off of intent navigation requests (Share, notifications).
 */
@OptIn(ExperimentalLayoutApi::class) // consumeWindowInsets(PaddingValues) was experimental in older foundation
@Composable
fun FdvApp(
    navRequests: AppNavRequests,
    modifier: Modifier = Modifier,
) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val messenger = remember(snackbarHostState, scope) {
        FdvMessenger { message, actionLabel, onAction ->
            scope.launch {
                // A new message replaces the current one instead of queueing behind it.
                snackbarHostState.currentSnackbarData?.dismiss()
                val result = snackbarHostState.showSnackbar(
                    message = message,
                    actionLabel = actionLabel,
                    withDismissAction = false,
                    duration = SnackbarDuration.Short,
                )
                if (result == SnackbarResult.ActionPerformed) onAction?.invoke()
            }
        }
    }
    val downloadsScrollToTop = remember { MutableSharedFlow<Unit>(extraBufferCapacity = 1) }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentTopLevel = backStackEntry?.destination.topLevel()

    // Intent navigation (MainActivity -> AppNavRequests). Wait until the graph has its first entry.
    val pendingRequest by navRequests.pending.collectAsStateWithLifecycle()
    val graphReady = backStackEntry != null
    LaunchedEffect(pendingRequest, graphReady) {
        val request = pendingRequest ?: return@LaunchedEffect
        if (!graphReady) return@LaunchedEffect
        when (request) {
            AppNavRequest.Home -> navController.navigateTopLevel(HomeDestination)
            is AppNavRequest.Downloads -> navController.navigateToDownloadsFresh(
                DownloadsDestination(
                    startTab = DownloadsStartTab.ACTIVE,
                    focusItemId = request.focusItemId ?: DownloadsDestination.NO_ITEM,
                ),
            )
            AppNavRequest.NoAppToOpen -> {
                navController.navigateToDownloadsFresh(DownloadsDestination(startTab = DownloadsStartTab.COMPLETED))
                messenger.show(context.getString(DownloadsR.string.downloads_snack_no_app), null, null)
            }
        }
        navRequests.consume(request)
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        bottomBar = {
            if (currentTopLevel != null) {
                FdvNavigationBar(
                    current = currentTopLevel,
                    onSelect = { target ->
                        when {
                            // Tapping "Downloads" again: keep the tab, scroll it to the top.
                            target == currentTopLevel && target == TopLevel.DOWNLOADS -> downloadsScrollToTop.tryEmit(Unit)
                            target == currentTopLevel -> Unit
                            target == TopLevel.DOWNLOADS -> navController.navigateToDownloadsFresh()
                            target == TopLevel.HOME -> navController.navigateTopLevel(HomeDestination)
                            target == TopLevel.SETTINGS -> navController.navigateTopLevel(SettingsDestination)
                        }
                    },
                )
            }
        },
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .testTag("app_snackbar_host")
                    // Without the bottom bar (sub-screens) keep the snackbar above the gesture area.
                    .then(
                        if (currentTopLevel == null) Modifier.windowInsetsPadding(WindowInsets.navigationBars) else Modifier,
                    ),
            ) { data -> FdvSnackbar(data) }
        },
        containerColor = MaterialTheme.colorScheme.background,
        // Each screen handles its own top inset (top app bar); the bottom bar handles the gesture inset.
        contentWindowInsets = WindowInsets(0.dp, 0.dp, 0.dp, 0.dp),
    ) { innerPadding ->
        FdvNavHost(
            navController = navController,
            messenger = messenger,
            downloadsScrollToTop = downloadsScrollToTop,
            modifier = Modifier
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding), // verify-api: stable in foundation-layout 1.7+
        )
    }
}

/** Bottom bar: `surfaceContainer`, flat, outlined / filled icons, no badge. */
@Composable
private fun FdvNavigationBar(
    current: TopLevel,
    onSelect: (TopLevel) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    NavigationBar(
        containerColor = colors.surfaceContainer,
        tonalElevation = 0.dp,
    ) {
        TopLevel.entries.forEach { item ->
            val selected = item == current
            NavigationBarItem(
                selected = selected,
                onClick = { onSelect(item) },
                icon = {
                    // The label already names the item.
                    Icon(imageVector = if (selected) item.selectedIcon else item.icon, contentDescription = null)
                },
                label = {
                    Text(text = stringResource(item.label), maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                alwaysShowLabel = true,
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = colors.onSecondaryContainer,
                    selectedTextColor = colors.onSurface,
                    indicatorColor = colors.secondaryContainer,
                    unselectedIconColor = colors.onSurfaceVariant,
                    unselectedTextColor = colors.onSurfaceVariant,
                ),
                modifier = Modifier.testTag(item.testTag),
            )
        }
    }
}
