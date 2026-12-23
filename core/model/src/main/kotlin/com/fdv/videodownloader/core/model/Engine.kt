package com.fdv.videodownloader.core.model

enum class EngineState { INITIALIZING, READY, FAILED }

sealed interface EngineUpdateState {
    data object Idle : EngineUpdateState
    /** Single state for "checking + downloading": the engine API does not report the phases separately. */
    data object InProgress : EngineUpdateState
    data class Updated(val version: String) : EngineUpdateState
    data object UpToDate : EngineUpdateState
    data object Failed : EngineUpdateState
}
