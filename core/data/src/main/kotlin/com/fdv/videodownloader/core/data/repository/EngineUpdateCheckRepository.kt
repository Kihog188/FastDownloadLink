package com.fdv.videodownloader.core.data.repository

/** Time of the last engine update that ended Updated or UpToDate, used to schedule the background update. */
interface EngineUpdateCheckRepository {
    /** Epoch millis, or null when no update has succeeded yet in this install. */
    suspend fun lastCheckAt(): Long?

    suspend fun setLastCheckAt(epochMillis: Long)
}
