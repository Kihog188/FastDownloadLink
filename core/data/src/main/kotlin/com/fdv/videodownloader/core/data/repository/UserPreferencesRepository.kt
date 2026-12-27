package com.fdv.videodownloader.core.data.repository

import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.VideoContainer
import kotlinx.coroutines.flow.Flow

interface UserPreferencesRepository {
    val preferences: Flow<UserPreferences>

    suspend fun setLastChoice(choice: FormatChoice)
    suspend fun setNotificationPermissionAsked()
    suspend fun setStoragePermissionAsked()
    suspend fun setVideoContainer(container: VideoContainer)
    suspend fun setAutoConvert(enabled: Boolean)
}

data class UserPreferences(
    val lastChoice: FormatChoice?,
    val notificationPermissionAsked: Boolean,
    val storagePermissionAsked: Boolean,
    /** Currently fixed at 2; the storage already accepts 1..3. */
    val maxConcurrentDownloads: Int,
    /** For new video downloads; every row keeps the value it was added with. */
    val videoContainer: VideoContainer = VideoContainer.MP4,
    /** Convert videos the device cannot play. Applies to rows that are already queued as well. */
    val autoConvert: Boolean = true,
)
