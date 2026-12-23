package com.fdv.videodownloader.feature.settings.navigation

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavOptions
import androidx.navigation.compose.composable
import com.fdv.videodownloader.core.designsystem.util.FdvMessenger
import com.fdv.videodownloader.feature.settings.ui.LicenseDetailRoute
import com.fdv.videodownloader.feature.settings.ui.LicensesRoute
import com.fdv.videodownloader.feature.settings.ui.SettingsRoute
import kotlinx.serialization.Serializable

@Serializable
data object SettingsDestination

/** Sub-screen without the bottom bar. */
@Serializable
data object LicensesDestination

/** Sub-screen without the bottom bar. */
@Serializable
data class LicenseDetailDestination(val licenseId: String)

fun NavController.navigateToSettings(navOptions: NavOptions? = null) = navigate(SettingsDestination, navOptions)

fun NavController.navigateToLicenses() = navigate(LicensesDestination)

fun NavController.navigateToLicenseDetail(licenseId: String) = navigate(LicenseDetailDestination(licenseId))

fun NavGraphBuilder.settingsScreens(
    onNavigateToLicenses: () -> Unit,
    onNavigateToLicenseDetail: (String) -> Unit,
    onBack: () -> Unit,
    messenger: FdvMessenger,
) {
    composable<SettingsDestination> {
        SettingsRoute(onNavigateToLicenses = onNavigateToLicenses, messenger = messenger)
    }
    composable<LicensesDestination> {
        LicensesRoute(onOpen = onNavigateToLicenseDetail, onBack = onBack)
    }
    composable<LicenseDetailDestination> {
        LicenseDetailRoute(onBack = onBack)
    }
}
