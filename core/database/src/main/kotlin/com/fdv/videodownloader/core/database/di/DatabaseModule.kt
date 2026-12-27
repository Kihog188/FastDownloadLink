package com.fdv.videodownloader.core.database.di

import android.content.Context
import androidx.room.Room
import com.fdv.videodownloader.core.database.FdvDatabase
import com.fdv.videodownloader.core.database.dao.DownloadItemDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): FdvDatabase =
        Room.databaseBuilder(context, FdvDatabase::class.java, FdvDatabase.NAME)
            .addMigrations(*FdvDatabase.MIGRATIONS)
            .build()

    @Provides
    fun provideDownloadItemDao(database: FdvDatabase): DownloadItemDao = database.downloadItemDao()
}
