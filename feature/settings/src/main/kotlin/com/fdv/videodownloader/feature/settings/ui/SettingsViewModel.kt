package com.fdv.videodownloader.feature.settings.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fdv.videodownloader.core.common.AppInfo
import com.fdv.videodownloader.core.data.repository.EngineRepository
import com.fdv.videodownloader.core.domain.EngineUpdateOutcome
import com.fdv.videodownloader.core.domain.UpdateEngineUseCase
import com.fdv.videodownloader.core.model.EngineUpdateState
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Settings. Rows: engine, version, source code, licenses. */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val engineRepository: EngineRepository,
    private val updateEngine: UpdateEngineUseCase,
    appInfo: AppInfo,
) : ViewModel() {

    private val engineVersion = MutableStateFlow<String?>(null)

    val uiState: StateFlow<SettingsUiState> = combine(engineVersion, engineRepository.updateState) { version, update ->
        SettingsUiState(engineVersion = version, engineUpdate = update, appVersion = appInfo.versionName)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        SettingsUiState(appVersion = appInfo.versionName),
    )

    private val _effects = Channel<SettingsEffect>(Channel.BUFFERED)
    val effects: Flow<SettingsEffect> = _effects.receiveAsFlow()

    init {
        // Re-read the version when the engine becomes ready and after each update.
        viewModelScope.launch {
            combine(engineRepository.engineState, engineRepository.updateState) { a, b -> a to b }
                .collectLatest { engineRepository.currentVersion()?.let { engineVersion.value = it } }
        }
    }

    fun onEvent(event: SettingsEvent) {
        when (event) {
            SettingsEvent.UpdateEngine -> viewModelScope.launch {
                val message = when (val outcome = updateEngine()) {
                    EngineUpdateOutcome.Busy -> SettingsMessage.EngineBusy
                    is EngineUpdateOutcome.Done -> when (val s = outcome.state) {
                        is EngineUpdateState.Updated -> SettingsMessage.EngineUpdated(s.version)
                        EngineUpdateState.UpToDate -> SettingsMessage.EngineUpToDate
                        else -> SettingsMessage.EngineUpdateFailed
                    }
                }
                _effects.trySend(SettingsEffect.ShowMessage(message))
            }
            SettingsEvent.OpenSourceCode -> _effects.trySend(SettingsEffect.OpenUrl(SOURCE_CODE_URL))
            SettingsEvent.OpenLicenses -> _effects.trySend(SettingsEffect.NavigateToLicenses)
        }
    }

    companion object {
        /** Public source repository (GPL-3.0 requires publishing the source). */
        const val SOURCE_CODE_URL = "https://github.com/Kihog188/FastDownloadLink"
    }
}
