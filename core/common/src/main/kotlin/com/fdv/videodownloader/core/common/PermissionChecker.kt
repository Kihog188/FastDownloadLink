package com.fdv.videodownloader.core.common

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Wraps runtime permission checks so ViewModels and the download queue stay unit-testable
 * (no Context in ViewModels). Only the permissions that are requested at runtime.
 */
interface PermissionChecker {
    /** API 26-28 only: WRITE_EXTERNAL_STORAGE is needed to save to Movies/Music and is not granted. Always false on 29+. */
    fun isStoragePermissionMissing(): Boolean

    /** API 33+ only: POST_NOTIFICATIONS is not granted. Always false below 33. */
    fun isNotificationPermissionMissing(): Boolean
}

@Singleton
class AndroidPermissionChecker @Inject constructor(
    @ApplicationContext private val context: Context,
) : PermissionChecker {

    override fun isStoragePermissionMissing(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            !isGranted(Manifest.permission.WRITE_EXTERNAL_STORAGE)

    override fun isNotificationPermissionMissing(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !isGranted(Manifest.permission.POST_NOTIFICATIONS)

    private fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}

@Module
@InstallIn(SingletonComponent::class)
abstract class PermissionModule {
    @Binds
    abstract fun bindPermissionChecker(impl: AndroidPermissionChecker): PermissionChecker
}
