package com.fdv.videodownloader.feature.settings.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fdv.videodownloader.core.common.di.Dispatcher
import com.fdv.videodownloader.core.common.di.FdvDispatchers
import com.fdv.videodownloader.feature.settings.licenses.LicenseCatalog
import com.fdv.videodownloader.feature.settings.licenses.LicenseTextSource
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** License full text. `licenseId` comes from LicenseDetailDestination through SavedStateHandle. */
@HiltViewModel
class LicenseDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val textSource: LicenseTextSource,
    @Dispatcher(FdvDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val entry = savedStateHandle.get<String>(KEY_LICENSE_ID)?.let(LicenseCatalog::find)

    private val _uiState = MutableStateFlow(LicenseDetailUiState(component = entry?.component.orEmpty()))
    val uiState: StateFlow<LicenseDetailUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val text = entry?.let { withContext(ioDispatcher) { textSource.read(it.assetPath) } }
            _uiState.value = _uiState.value.copy(text = text.orEmpty())
        }
    }

    private companion object {
        /** Property name of LicenseDetailDestination (type-safe navigation stores args under it). */
        const val KEY_LICENSE_ID = "licenseId"
    }
}
