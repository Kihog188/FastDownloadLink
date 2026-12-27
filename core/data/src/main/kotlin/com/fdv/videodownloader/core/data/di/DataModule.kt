package com.fdv.videodownloader.core.data.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import com.fdv.videodownloader.core.common.di.ApplicationScope
import com.fdv.videodownloader.core.common.di.Dispatcher
import com.fdv.videodownloader.core.common.di.FdvDispatchers
import com.fdv.videodownloader.core.data.archive.ArchiveDownloader
import com.fdv.videodownloader.core.data.archive.PixeldrainArchiveDownloader
import com.fdv.videodownloader.core.data.network.AndroidNetworkStatus
import com.fdv.videodownloader.core.data.network.NetworkStatus
import com.fdv.videodownloader.core.data.pixeldrain.ApiPixeldrainLimitClassifier
import com.fdv.videodownloader.core.data.pixeldrain.PixeldrainLimitClassifier
import com.fdv.videodownloader.core.data.prefs.UserPreferencesDataSource
import com.fdv.videodownloader.core.data.queue.DownloadQueueStore
import com.fdv.videodownloader.core.data.queue.RoomDownloadQueueStore
import com.fdv.videodownloader.core.data.repository.DownloadRepository
import com.fdv.videodownloader.core.data.repository.DownloadRepositoryImpl
import com.fdv.videodownloader.core.data.repository.EngineRepository
import com.fdv.videodownloader.core.data.repository.EngineRepositoryImpl
import com.fdv.videodownloader.core.data.repository.EngineUpdateCheckRepository
import com.fdv.videodownloader.core.data.repository.EngineUpdateCheckRepositoryImpl
import com.fdv.videodownloader.core.data.repository.MediaInfoRepository
import com.fdv.videodownloader.core.data.repository.MediaInfoRepositoryImpl
import com.fdv.videodownloader.core.data.repository.UserPreferencesRepository
import com.fdv.videodownloader.core.data.repository.UserPreferencesRepositoryImpl
import com.fdv.videodownloader.core.data.storage.AndroidMediaStoreSaver
import com.fdv.videodownloader.core.data.storage.MediaStoreSaver
import com.fdv.videodownloader.core.data.storage.StatFsStorageInfo
import com.fdv.videodownloader.core.data.storage.StorageInfo
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.plus

/** DownloadScheduler is bound in core:download. */
@Module
@InstallIn(SingletonComponent::class)
abstract class DataModule {

    @Binds
    abstract fun bindMediaInfoRepository(impl: MediaInfoRepositoryImpl): MediaInfoRepository

    @Binds
    abstract fun bindDownloadRepository(impl: DownloadRepositoryImpl): DownloadRepository

    @Binds
    abstract fun bindEngineRepository(impl: EngineRepositoryImpl): EngineRepository

    @Binds
    abstract fun bindEngineUpdateCheckRepository(impl: EngineUpdateCheckRepositoryImpl): EngineUpdateCheckRepository

    @Binds
    abstract fun bindNetworkStatus(impl: AndroidNetworkStatus): NetworkStatus

    @Binds
    abstract fun bindUserPreferencesRepository(impl: UserPreferencesRepositoryImpl): UserPreferencesRepository

    @Binds
    abstract fun bindDownloadQueueStore(impl: RoomDownloadQueueStore): DownloadQueueStore

    @Binds
    abstract fun bindMediaStoreSaver(impl: AndroidMediaStoreSaver): MediaStoreSaver

    @Binds
    abstract fun bindStorageInfo(impl: StatFsStorageInfo): StorageInfo

    @Binds
    abstract fun bindArchiveDownloader(impl: PixeldrainArchiveDownloader): ArchiveDownloader

    @Binds
    abstract fun bindPixeldrainLimitClassifier(impl: ApiPixeldrainLimitClassifier): PixeldrainLimitClassifier

    companion object {
        @Provides
        @Singleton
        fun provideUserPreferencesDataStore(
            @ApplicationContext context: Context,
            @Dispatcher(FdvDispatchers.IO) ioDispatcher: CoroutineDispatcher,
            @ApplicationScope appScope: CoroutineScope,
        ): DataStore<Preferences> = PreferenceDataStoreFactory.create(
            scope = appScope + ioDispatcher,
            produceFile = { context.preferencesDataStoreFile(UserPreferencesDataSource.FILE_NAME) },
        )

        /** Unscoped: picks up a time-zone change on the next injection. */
        @Provides
        fun provideClock(): Clock = Clock.systemDefaultZone()
    }
}
