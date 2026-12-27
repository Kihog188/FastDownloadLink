package com.fdv.videodownloader.core.data.log

import android.content.Context
import com.fdv.videodownloader.core.common.AppInfo
import com.fdv.videodownloader.core.common.di.Dispatcher
import com.fdv.videodownloader.core.common.di.FdvDispatchers
import com.fdv.videodownloader.core.common.redactUrls
import com.fdv.videodownloader.core.engine.DownloadEngine
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.Platform
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Local technical error log (may be exported later). One JSON object per line at
 * `filesDir/logs/errors.log`, rotated at 1 MB (one previous file kept). Never uploaded anywhere.
 * Failures to write the log are ignored: logging must never break a download.
 */
@Singleton
class ErrorLogStore(
    private val file: File,
    private val appVersion: () -> String,
    private val engineVersion: suspend () -> String?,
    private val ioDispatcher: CoroutineDispatcher,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        appInfo: AppInfo,
        engine: DownloadEngine,
        @Dispatcher(FdvDispatchers.IO) ioDispatcher: CoroutineDispatcher,
    ) : this(
        file = File(File(context.filesDir, "logs"), "errors.log"),
        appVersion = { appInfo.versionName },
        engineVersion = { engine.version() },
        ioDispatcher = ioDispatcher,
    )

    private val mutex = Mutex()

    suspend fun append(code: ErrorCode, detail: String?, platform: Platform? = null) {
        runCatching {
            val engine = runCatching { engineVersion() }.getOrNull()
            val line = buildString {
                append('{')
                field("time", clock().toString(), quoted = false).append(',')
                field("code", code.name).append(',')
                field("platform", platform?.name).append(',')
                field("engine", engine).append(',')
                field("app", appVersion()).append(',')
                field("detail", detail?.let { shorten(redactUrls(it)) })
                append('}')
            }
            withContext(ioDispatcher) {
                mutex.withLock {
                    file.parentFile?.mkdirs()
                    if (file.length() > MAX_BYTES) {
                        val old = File(file.parentFile, file.name + ".1")
                        old.delete()
                        file.renameTo(old)
                    }
                    file.appendText(line + "\n")
                }
            }
        }
    }

    private fun StringBuilder.field(name: String, value: String?, quoted: Boolean = true): StringBuilder {
        append('"').append(name).append("\":")
        when {
            value == null -> append("null")
            quoted -> append('"').append(escape(value)).append('"')
            else -> append(value)
        }
        return this
    }

    companion object {
        const val MAX_BYTES = 1_048_576L
        const val MAX_DETAIL_CHARS = 4_096

        internal fun shorten(text: String): String =
            if (text.length <= MAX_DETAIL_CHARS) text else "…" + text.takeLast(MAX_DETAIL_CHARS - 1)

        internal fun escape(text: String): String = buildString(text.length + 8) {
            for (c in text) {
                when (c) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (c < ' ') append(String.format("\\u%04x", c.code)) else append(c)
                }
            }
        }
    }
}
