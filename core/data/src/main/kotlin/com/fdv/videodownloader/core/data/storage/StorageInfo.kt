package com.fdv.videodownloader.core.data.storage

import android.content.Context
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject

interface StorageInfo {
    /** Free space where downloads are written first (the private temp dir). */
    fun freeBytes(): Long

    /** Whether a download that needs [need] can be stored. true when the free space cannot be read. */
    fun fits(need: SpaceNeed): Boolean
}

class StatFsStorageInfo @Inject constructor(
    @ApplicationContext private val context: Context,
) : StorageInfo {

    private val tempDir: File get() = context.noBackupFilesDir

    @Suppress("DEPRECATION") // Only measured, never written to.
    private val sharedDir: File get() = Environment.getExternalStorageDirectory()

    override fun freeBytes(): Long = freeBytes(tempDir)

    override fun fits(need: SpaceNeed): Boolean = need.fitsIn(freeBytes(tempDir), freeBytes(sharedDir), sameVolume())

    private fun freeBytes(dir: File): Long = runCatching {
        StatFs(dir.absolutePath).availableBytes
    }.getOrDefault(Long.MAX_VALUE) // unknown: do not block the download

    /** Assumes one volume when it cannot be told: true for almost every device, and the stricter check. */
    private fun sameVolume(): Boolean = runCatching {
        val manager = context.getSystemService(StorageManager::class.java)
        manager.getUuidForPath(tempDir) == manager.getUuidForPath(sharedDir)
    }.getOrDefault(true)
}

/** Whether the volume is full, as reported by the system somewhere in the chain of causes. */
fun IOException.isNoSpace(): Boolean = generateSequence<Throwable>(this) { it.cause }.any { cause ->
    val message = cause.message.orEmpty()
    message.contains("ENOSPC") || message.contains("No space left", ignoreCase = true)
}
