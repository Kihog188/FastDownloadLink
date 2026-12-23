package com.fdv.videodownloader.core.common

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

/** App metadata for Settings ("Version") and the local error log. Library modules cannot read the app's BuildConfig. */
interface AppInfo {
    val versionName: String
}

@Singleton
class AndroidAppInfo @Inject constructor(
    @ApplicationContext context: Context,
) : AppInfo {
    override val versionName: String = runCatching {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, 0)
        }
        info.versionName
    }.getOrNull().orEmpty()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class AppInfoModule {
    @Binds
    abstract fun bindAppInfo(impl: AndroidAppInfo): AppInfo
}
