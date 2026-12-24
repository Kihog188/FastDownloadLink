package com.fdv.videodownloader.core.engine.convert

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

enum class MediaTool { FFMPEG, FFPROBE }

/** Starts the bundled ffmpeg / ffprobe. Separate from the converter so tests can feed fake processes. */
interface MediaToolLauncher {
    /** The executable exists in the APK's native library dir. */
    fun isAvailable(tool: MediaTool): Boolean

    /**
     * Starts [tool] with [args] (program name excluded). ffmpeg: stderr is merged into stdout (error lines
     * interleave with `-progress`). ffprobe: stderr stays separate so stdout carries only the JSON document.
     * @throws java.io.IOException when the process cannot start.
     */
    fun start(tool: MediaTool, args: List<String>): Process
}

/**
 * youtubedl-android ships ffmpeg and ffprobe as `libffmpeg.so` / `libffprobe.so` in the native library dir
 * (executables named like libraries so the installer extracts them). Their shared libraries are unpacked by
 * `FFmpeg.init` / `YoutubeDL.init` under `noBackupFilesDir/youtubedl-android/packages/`; the python package
 * holds `libc++_shared.so`, which ffmpeg needs too. The engine must be READY before anything runs.
 */
// verify-api: file names and package layout of youtubedl-android 0.18.1; re-check on every library upgrade.
@Singleton
class FfmpegBinaries @Inject constructor(
    @ApplicationContext context: Context,
) : MediaToolLauncher {

    private val nativeDir = File(context.applicationInfo.nativeLibraryDir)
    private val ffmpeg = File(nativeDir, "libffmpeg.so")
    private val ffprobe = File(nativeDir, "libffprobe.so")

    private val libraryPath: String = listOf("packages/ffmpeg/usr/lib", "packages/python/usr/lib")
        .joinToString(":") { File(context.noBackupFilesDir, "youtubedl-android/$it").absolutePath }

    private fun fileOf(tool: MediaTool): File = when (tool) {
        MediaTool.FFMPEG -> ffmpeg
        MediaTool.FFPROBE -> ffprobe
    }

    override fun isAvailable(tool: MediaTool): Boolean = fileOf(tool).isFile

    override fun start(tool: MediaTool, args: List<String>): Process =
        ProcessBuilder(listOf(fileOf(tool).absolutePath) + args)
            .redirectErrorStream(tool == MediaTool.FFMPEG)
            .apply { environment()["LD_LIBRARY_PATH"] = libraryPath }
            .start()
}
