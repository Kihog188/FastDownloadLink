package com.fdv.videodownloader.feature.settings.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fdv.videodownloader.core.common.AppInfo
import com.fdv.videodownloader.core.common.locale.AppLanguageController
import com.fdv.videodownloader.core.data.repository.EngineRepository
import com.fdv.videodownloader.core.data.repository.UserPreferencesRepository
import com.fdv.videodownloader.core.domain.EngineUpdateOutcome
import com.fdv.videodownloader.core.domain.UpdateEngineUseCase
import com.fdv.videodownloader.core.model.AppLanguage
import com.fdv.videodownloader.core.model.EngineUpdateState
import com.fdv.videodownloader.core.model.VideoContainer
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Settings. Rows: language, video format, automatic conversion, engine, version, source code, licenses. */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val engineRepository: EngineRepository,
    private val updateEngine: UpdateEngineUseCase,
    private val preferencesRepository: UserPreferencesRepository,
    private val appLanguage: AppLanguageController,
    appInfo: AppInfo,
) : ViewModel() {

    private val engineVersion = MutableStateFlow<String?>(null)

    /** Kept here so an open sheet survives a rotation. */
    private val openPicker = MutableStateFlow<SettingsPicker?>(null)

    val uiState: StateFlow<SettingsUiState> = combine(
        engineVersion,
        engineRepository.updateState,
        preferencesRepository.preferences,
        appLanguage.language,
        openPicker,
    ) { version, update, preferences, language, picker ->
        SettingsUiState(
            engineVersion = version,
            engineUpdate = update,
            appVersion = appInfo.versionName,
            language = language,
            videoContainer = preferences.videoContainer,
            autoConvert = preferences.autoConvert,
            openPicker = picker,
        )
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
        // The language can also change in the system settings while a sheet is open.
        viewModelScope.launch {
            appLanguage.language.drop(1).collect { openPicker.value = null }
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
            is SettingsEvent.OpenPicker -> if (isRead(event.picker)) openPicker.value = event.picker
            SettingsEvent.DismissPicker -> openPicker.value = null
            is SettingsEvent.SelectLanguage -> selectLanguage(event.language)
            is SettingsEvent.SelectVideoContainer -> selectVideoContainer(event.container)
            is SettingsEvent.SetAutoConvert -> viewModelScope.launch {
                preferencesRepository.setAutoConvert(event.enabled)
            }
        }
    }

    private fun isRead(picker: SettingsPicker): Boolean = when (picker) {
        SettingsPicker.LANGUAGE -> uiState.value.language != null
        SettingsPicker.VIDEO_FORMAT -> uiState.value.videoContainer != null
    }

    /** Does not depend on the sheet still being open: the event arrives once the sheet has finished hiding. */
    private fun selectLanguage(language: AppLanguage) {
        openPicker.value = null
        if (appLanguage.language.value != language) appLanguage.set(language)
    }

    private fun selectVideoContainer(container: VideoContainer) {
        openPicker.value = null
        viewModelScope.launch {
            if (preferencesRepository.preferences.first().videoContainer != container) {
                preferencesRepository.setVideoContainer(container)
            }
        }
    }

    companion object {
        /** Public source repository (GPL-3.0 requires publishing the source). */
        const val SOURCE_CODE_URL = "https://github.com/Kihog188/FastDownloadLink"
    }
}
