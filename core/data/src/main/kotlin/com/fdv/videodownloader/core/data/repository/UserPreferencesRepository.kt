package com.fdv.videodownloader.core.data.repository

import com.fdv.videodownloader.core.model.FormatChoice
import kotlinx.coroutines.flow.Flow

interface UserPreferencesRepository {
    val preferences: Flow<UserPreferences>

    suspend fun setLastChoice(choice: FormatChoice)
    suspend fun setNotificationPermissionAsked()
    suspend fun setStoragePermissionAsked()
}

data class UserPreferences(
    val lastChoice: FormatChoice?,
    val notificationPermissionAsked: Boolean,
    val storagePermissionAsked: Boolean,
    /** Currently fixed at 2; the storage already accepts 1..3. */
    val maxConcurrentDownloads: Int,
)
