package com.fdv.videodownloader.core.network

import com.fdv.videodownloader.core.common.di.Dispatcher
import com.fdv.videodownloader.core.common.di.FdvDispatchers
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Downloads one file byte for byte and continues an earlier partial download. */
interface ResumableHttpClient {
    /**
     * One GET on one connection, appended to [part]. Refusals are returned, transport errors thrown.
     *
     * [meta] remembers which version of the source [part] belongs to; without it the download starts over. An
     * answer that does not fit [part] deletes both files and starts over once.
     *
     * [onBytes] is called on the IO thread with the bytes in [part] so far, first with those already there.
     * Cancelling the caller closes the connection and returns once nothing is written any more; [part] is kept.
     * @throws IOException on transport and file errors; [part] keeps what was received.
     */
    suspend fun fetch(url: String, part: File, meta: File, onBytes: (done: Long, total: Long?) -> Unit): FetchResult
}

sealed interface FetchResult {
    data class Done(val bytes: Long) : FetchResult
    data class Refused(val failure: PixeldrainResponse.Failure) : FetchResult
}

class OkHttpResumableClient @Inject constructor(
    client: OkHttpClient,
    @Dispatcher(FdvDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : ResumableHttpClient {

    /** The call timeout of the shared client covers the whole body and would cut every large file. */
    private val client: OkHttpClient = client.newBuilder().callTimeout(0, TimeUnit.MILLISECONDS).build()

    override suspend fun fetch(
        url: String,
        part: File,
        meta: File,
        onBytes: (done: Long, total: Long?) -> Unit,
    ): FetchResult = withContext(ioDispatcher) {
        exchange(url, part, meta, onBytes) ?: run {
            part.delete()
            meta.delete()
            exchange(url, part, meta, onBytes)
        } ?: throw IOException("unusable partial response")
    }

    /** @return null when the answer does not fit [part]. */
    private suspend fun exchange(
        url: String,
        part: File,
        meta: File,
        onBytes: (Long, Long?) -> Unit,
    ): FetchResult? = coroutineScope {
        val source = SourceVersion.read(meta)
        if (source == null) part.delete()
        val offset = part.length()
        val request = Request.Builder().url(url)
            // Without this OkHttp asks for gzip and the byte counts no longer match the file.
            .header("Accept-Encoding", "identity")
            .apply {
                if (source != null && offset > 0) {
                    header("Range", "bytes=$offset-")
                    header("If-Range", source.lastModified)
                }
            }
            .build()
        val call = client.newCall(request)
        // A blocked socket read ignores coroutine cancellation. Unconfined: the call is cancelled right on the
        // cancelling thread, even when every thread of the IO dispatcher is busy.
        val canceller = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }
        try {
            receive(call, source, offset, part, meta, onBytes, coroutineContext)
        } catch (e: IOException) {
            coroutineContext.ensureActive() // "Canceled" is a cancellation, not a transport error.
            throw e
        } finally {
            canceller.cancel()
        }
    }

    private fun receive(
        call: Call,
        source: SourceVersion?,
        offset: Long,
        part: File,
        meta: File,
        onBytes: (Long, Long?) -> Unit,
        context: CoroutineContext,
    ): FetchResult? = call.execute().use { response ->
        when (response.code) {
            206 -> {
                val range = ContentRange.parse(response.header("Content-Range"))
                if (offset == 0L || range == null || range.start != offset || range.total != source?.total) return null
                append(response, part, offset, range.total, onBytes, context)
            }
            200 -> {
                val total = response.body?.contentLength()?.takeIf { it >= 0 }
                part.delete()
                // Written before the first byte: a part without its version cannot be continued.
                SourceVersion(response.header("Last-Modified").orEmpty(), total ?: UNKNOWN).write(meta)
                append(response, part, 0, total, onBytes, context)
            }
            416 -> if (offset > 0 && offset == source?.total) FetchResult.Done(offset) else null
            else -> FetchResult.Refused(OkHttpPixeldrainApi.failure(response.code, response.errorText()))
        }
    }

    private fun append(
        response: Response,
        part: File,
        offset: Long,
        total: Long?,
        onBytes: (Long, Long?) -> Unit,
        context: CoroutineContext,
    ): FetchResult {
        var done = offset
        onBytes(done, total)
        val input = response.body?.byteStream() ?: throw IOException("empty response")
        FileOutputStream(part, true).use { output ->
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                context.ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                done += read
                onBytes(done, total)
            }
        }
        if (total != null && done < total) throw IOException("connection closed at $done of $total bytes")
        return FetchResult.Done(done)
    }

    private fun Response.errorText(): String = try {
        body?.readLimited(MAX_ERROR_BYTES).orEmpty()
    } catch (e: IOException) {
        "" // The status code alone is enough.
    }

    /** Identifies the source file a part came from. The server sends no ETag. */
    private data class SourceVersion(val lastModified: String, val total: Long) {
        fun write(file: File) = file.writeText("$lastModified\n$total")

        companion object {
            /** null when missing, damaged, or when the server gave nothing to compare with. */
            fun read(file: File): SourceVersion? {
                if (!file.isFile) return null
                val lines = file.readLines()
                val lastModified = lines.getOrNull(0)?.takeIf { it.isNotBlank() } ?: return null
                val total = lines.getOrNull(1)?.toLongOrNull()?.takeIf { it > 0 } ?: return null
                return SourceVersion(lastModified, total)
            }
        }
    }

    private data class ContentRange(val start: Long, val total: Long) {
        companion object {
            private val PATTERN = Regex("""bytes (\d+)-\d+/(\d+)""")

            fun parse(header: String?): ContentRange? {
                val match = PATTERN.matchEntire(header?.trim().orEmpty()) ?: return null
                val start = match.groupValues[1].toLongOrNull() ?: return null
                val total = match.groupValues[2].toLongOrNull() ?: return null
                return ContentRange(start, total)
            }
        }
    }

    private companion object {
        const val BUFFER_BYTES = 64 * 1024
        const val MAX_ERROR_BYTES = 64L * 1024
        const val UNKNOWN = -1L
    }
}
