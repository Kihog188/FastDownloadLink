package com.fdv.videodownloader.core.data.repository

import com.fdv.videodownloader.core.data.prefs.UserPreferencesDataSource
import com.fdv.videodownloader.core.model.FormatChoice
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow

class UserPreferencesRepositoryImpl @Inject constructor(
    private val dataSource: UserPreferencesDataSource,
) : UserPreferencesRepository {
    override val preferences: Flow<UserPreferences> = dataSource.preferences

    override suspend fun setLastChoice(choice: FormatChoice) = dataSource.setLastChoice(choice)

    override suspend fun setNotificationPermissionAsked() = dataSource.setNotificationPermissionAsked()

    override suspend fun setStoragePermissionAsked() = dataSource.setStoragePermissionAsked()
}
