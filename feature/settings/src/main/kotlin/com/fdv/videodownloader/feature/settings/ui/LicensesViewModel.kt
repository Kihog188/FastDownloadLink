package com.fdv.videodownloader.feature.settings.ui

import androidx.lifecycle.ViewModel
import com.fdv.videodownloader.feature.settings.licenses.LicenseCatalog
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Licenses list. Static data; navigation on [LicensesEvent.Open] is done by the UI (contract has no effect type). */
@HiltViewModel
class LicensesViewModel @Inject constructor() : ViewModel() {
    val uiState: StateFlow<LicensesUiState> = MutableStateFlow(LicensesUiState(LicenseCatalog.entries)).asStateFlow()

    @Suppress("UNUSED_PARAMETER")
    fun onEvent(event: LicensesEvent) = Unit
}
