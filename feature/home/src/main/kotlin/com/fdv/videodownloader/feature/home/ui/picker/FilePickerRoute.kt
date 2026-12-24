package com.fdv.videodownloader.feature.home.ui.picker

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import com.fdv.videodownloader.core.common.ui.messageRes
import com.fdv.videodownloader.core.designsystem.util.CollectEffects
import com.fdv.videodownloader.core.designsystem.util.FdvMessenger

/**
 * Wires [FilePickerViewModel] to [FilePickerScreen]: state, one-off effects, the storage permission
 * (API 26-28) and error snackbars.
 *
 * [onAdded]: rows were inserted; the caller pops back and notifies Home.
 * [onBack]: back arrow, or the list is gone from memory and the picker closes itself.
 */
@Composable
fun FilePickerRoute(
    onBack: () -> Unit,
    onAdded: () -> Unit,
    messenger: FdvMessenger,
    modifier: Modifier = Modifier,
    viewModel: FilePickerViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val currentOnBack by rememberUpdatedState(onBack)
    val currentOnAdded by rememberUpdatedState(onAdded)

    val storagePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        viewModel.onEvent(FilePickerEvent.StoragePermissionResult(granted))
    }

    CollectEffects(viewModel.effects) { effect ->
        when (effect) {
            FilePickerEffect.Added -> currentOnAdded()
            FilePickerEffect.Close -> currentOnBack()
            FilePickerEffect.RequestStoragePermission ->
                storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            is FilePickerEffect.ShowError ->
                messenger.show(context.getString(effect.code.messageRes()), null, null)
        }
    }

    FilePickerScreen(
        uiState = uiState,
        onEvent = viewModel::onEvent,
        // A second tap during the exit transition must not pop Home as well.
        onBack = dropUnlessResumed { currentOnBack() },
        modifier = modifier,
    )
}
