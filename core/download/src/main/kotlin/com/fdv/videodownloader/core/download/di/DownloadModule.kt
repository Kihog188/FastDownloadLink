package com.fdv.videodownloader.core.download.di

import com.fdv.videodownloader.core.data.scheduler.DownloadScheduler
import com.fdv.videodownloader.core.download.AndroidDownloadServiceLauncher
import com.fdv.videodownloader.core.download.DownloadNotifier
import com.fdv.videodownloader.core.download.DownloadQueueManager
import com.fdv.videodownloader.core.download.DownloadResultNotifier
import com.fdv.videodownloader.core.download.DownloadServiceLauncher
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class DownloadModule {

    /** Same @Singleton instance as the DownloadQueueManager injected into DownloadService. */
    @Binds
    abstract fun bindDownloadScheduler(impl: DownloadQueueManager): DownloadScheduler

    @Binds
    abstract fun bindResultNotifier(impl: DownloadNotifier): DownloadResultNotifier

    @Binds
    abstract fun bindServiceLauncher(impl: AndroidDownloadServiceLauncher): DownloadServiceLauncher
}
