package com.fdv.videodownloader.feature.settings.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fdv.videodownloader.core.designsystem.util.CollectEffects
import com.fdv.videodownloader.core.designsystem.util.FdvMessenger
import com.fdv.videodownloader.core.designsystem.util.openUrl
import com.fdv.videodownloader.feature.settings.R

@Composable
fun SettingsRoute(
    onNavigateToLicenses: () -> Unit,
    messenger: FdvMessenger,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val navigateToLicenses by rememberUpdatedState(onNavigateToLicenses)

    CollectEffects(viewModel.effects) { effect ->
        when (effect) {
            is SettingsEffect.OpenUrl -> context.openUrl(effect.url)
            SettingsEffect.NavigateToLicenses -> navigateToLicenses()
            is SettingsEffect.ShowMessage -> messenger.show(effect.message.text(context), null, null)
        }
    }

    SettingsScreen(uiState = uiState, onEvent = viewModel::onEvent, modifier = modifier)
}

/** The contract has no effect for [LicensesEvent.Open]: the UI navigates directly. */
@Composable
fun LicensesRoute(
    onOpen: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LicensesViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LicensesScreen(
        uiState = uiState,
        onEvent = { event ->
            viewModel.onEvent(event)
            when (event) {
                is LicensesEvent.Open -> onOpen(event.id)
            }
        },
        onBack = onBack,
        modifier = modifier,
    )
}

@Composable
fun LicenseDetailRoute(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LicenseDetailViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LicenseDetailScreen(uiState = uiState, onBack = onBack, modifier = modifier)
}

private fun SettingsMessage.text(context: Context): String = when (this) {
    is SettingsMessage.EngineUpdated -> context.getString(R.string.settings_snack_engine_updated, version)
    SettingsMessage.EngineUpToDate -> context.getString(R.string.settings_snack_engine_latest)
    SettingsMessage.EngineUpdateFailed -> context.getString(R.string.settings_snack_engine_failed)
    SettingsMessage.EngineBusy -> context.getString(R.string.settings_snack_engine_busy)
}
