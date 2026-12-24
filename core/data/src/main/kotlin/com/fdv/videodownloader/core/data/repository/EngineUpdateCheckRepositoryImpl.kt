package com.fdv.videodownloader.core.data.repository

import com.fdv.videodownloader.core.data.prefs.UserPreferencesDataSource
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class EngineUpdateCheckRepositoryImpl @Inject constructor(
    private val dataSource: UserPreferencesDataSource,
) : EngineUpdateCheckRepository {
    override suspend fun lastCheckAt(): Long? = dataSource.engineLastCheckAt()

    override suspend fun setLastCheckAt(epochMillis: Long) = dataSource.setEngineLastCheckAt(epochMillis)
}
