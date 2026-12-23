package com.fdv.videodownloader.core.engine.di

import com.fdv.videodownloader.core.engine.DownloadEngine
import com.fdv.videodownloader.core.engine.YoutubeDlEngine
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class EngineModule {
    @Binds
    @Singleton
    abstract fun bindDownloadEngine(impl: YoutubeDlEngine): DownloadEngine
}
