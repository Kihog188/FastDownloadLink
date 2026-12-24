package com.fdv.videodownloader.core.engine.di

import com.fdv.videodownloader.core.engine.DownloadEngine
import com.fdv.videodownloader.core.engine.YoutubeDlEngine
import com.fdv.videodownloader.core.engine.convert.DecoderCatalog
import com.fdv.videodownloader.core.engine.convert.FfmpegBinaries
import com.fdv.videodownloader.core.engine.convert.FfmpegVideoConverter
import com.fdv.videodownloader.core.engine.convert.MediaCodecDecoderCatalog
import com.fdv.videodownloader.core.engine.convert.MediaToolLauncher
import com.fdv.videodownloader.core.engine.convert.VideoConverter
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

    @Binds
    @Singleton
    abstract fun bindVideoConverter(impl: FfmpegVideoConverter): VideoConverter

    @Binds
    @Singleton
    abstract fun bindDecoderCatalog(impl: MediaCodecDecoderCatalog): DecoderCatalog

    @Binds
    @Singleton
    abstract fun bindMediaToolLauncher(impl: FfmpegBinaries): MediaToolLauncher
}
