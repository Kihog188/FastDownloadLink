package com.fdv.videodownloader.core.network.di

import com.fdv.videodownloader.core.network.OkHttpPixeldrainApi
import com.fdv.videodownloader.core.network.OkHttpResumableClient
import com.fdv.videodownloader.core.network.PixeldrainApi
import com.fdv.videodownloader.core.network.ResumableHttpClient
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import javax.inject.Singleton
import okhttp3.OkHttpClient

@Module
@InstallIn(SingletonComponent::class)
abstract class NetworkModule {

    @Binds
    @Singleton
    abstract fun bindPixeldrainApi(impl: OkHttpPixeldrainApi): PixeldrainApi

    @Binds
    @Singleton
    abstract fun bindResumableHttpClient(impl: OkHttpResumableClient): ResumableHttpClient

    companion object {
        /**
         * No logging interceptor and no custom headers: the default OkHttp User-Agent carries no user data.
         * Redirects are not followed, so a request can never leave https://pixeldrain.com; a 3xx is a failure.
         */
        @Provides
        @Singleton
        fun okHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
