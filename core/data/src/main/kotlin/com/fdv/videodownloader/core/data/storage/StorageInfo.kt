package com.fdv.videodownloader.core.data.storage

import android.content.Context
import android.os.StatFs
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/** Free space where downloads are written first (the private temp dir), for the "not enough storage" check. */
interface StorageInfo {
    fun freeBytes(): Long
}

class StatFsStorageInfo @Inject constructor(
    @ApplicationContext private val context: Context,
) : StorageInfo {
    override fun freeBytes(): Long = runCatching {
        StatFs(context.noBackupFilesDir.absolutePath).availableBytes
    }.getOrDefault(Long.MAX_VALUE) // unknown: do not block the download
}
