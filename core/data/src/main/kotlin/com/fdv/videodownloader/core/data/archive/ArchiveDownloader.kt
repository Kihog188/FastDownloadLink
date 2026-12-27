package com.fdv.videodownloader.core.data.archive

import com.fdv.videodownloader.core.common.di.Dispatcher
import com.fdv.videodownloader.core.common.di.FdvDispatchers
import com.fdv.videodownloader.core.data.pixeldrain.PixeldrainMapper
import com.fdv.videodownloader.core.data.pixeldrain.errorCodeFor
import com.fdv.videodownloader.core.data.pixeldrain.logDetail
import com.fdv.videodownloader.core.data.storage.isNoSpace
import com.fdv.videodownloader.core.engine.EngineDownloadEvent
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.network.FetchResult
import com.fdv.videodownloader.core.network.PixeldrainApi
import com.fdv.videodownloader.core.network.PixeldrainResponse
import com.fdv.videodownloader.core.network.ResumableHttpClient
import java.io.File
import java.io.IOException
import java.time.Clock
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn

/** Downloads an archive unchanged. Emits the events of the engine, so the queue treats both the same way. */
interface ArchiveDownloader {
    /**
     * Cold flow ending with [EngineDownloadEvent.Finished]. A partial download in [dir] is continued when the
     * source is still the same file. Cancelling closes the connection and keeps the partial download.
     * @param expectedBytes size of the file when it was added, null when unknown.
     * @throws FdvException with a mapped error code (in the flow).
     */
    fun download(url: String, fileId: String, expectedBytes: Long?, dir: File): Flow<EngineDownloadEvent>
}

class PixeldrainArchiveDownloader @Inject constructor(
    private val http: ResumableHttpClient,
    private val api: PixeldrainApi,
    private val clock: Clock,
    @Dispatcher(FdvDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : ArchiveDownloader {

    override fun download(url: String, fileId: String, expectedBytes: Long?, dir: File): Flow<EngineDownloadEvent> =
        channelFlow {
            dir.mkdirs()
            val part = File(dir, PART_NAME)
            val meta = File(dir, META_NAME)
            val output = File(dir, OUTPUT_NAME)
            // Left when the process died between the rename below and the move to its final place.
            if (expectedBytes == null || output.length() != expectedBytes) {
                output.delete()
                val bytes = fetchWithRetries(url, fileId, expectedBytes, part, meta)
                verifySize(bytes, fileId, expectedBytes, part, meta)
                if (!part.renameTo(output)) throw FdvException(ErrorCode.UNKNOWN, "archive file=$fileId cannot be renamed")
                meta.delete()
            }
            send(EngineDownloadEvent.Finished(output))
        }.flowOn(ioDispatcher)

    /**
     * Retries lost connections. The count starts again only when an attempt gets further than all before it:
     * a source that cannot resume sends the same first bytes again every time.
     */
    private suspend fun ProducerScope<EngineDownloadEvent>.fetchWithRetries(
        url: String,
        fileId: String,
        expectedBytes: Long?,
        part: File,
        meta: File,
    ): Long {
        val meter = TransferMeter(clock)
        var failures = 0
        var furthest = part.length()
        while (true) {
            var advanced = false
            val result = try {
                http.fetch(url, part, meta) { done, total ->
                    if (done > furthest) {
                        furthest = done
                        advanced = true
                    }
                    // A dropped report is replaced by the next one.
                    meter.update(done, expectedBytes ?: total)?.let { trySend(EngineDownloadEvent.Progress(it)) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                if (e.isNoSpace()) throw FdvException(ErrorCode.NO_SPACE, "archive file=$fileId: ${e.message}", e)
                if (advanced) failures = 0
                if (failures == RETRY_DELAYS_MS.size) throw PixeldrainMapper.exception(e, "file=$fileId")
                delay(RETRY_DELAYS_MS[failures++])
                continue
            }
            when (result) {
                is FetchResult.Done -> return result.bytes
                is FetchResult.Refused -> throw refused(result.failure, fileId)
            }
        }
    }

    /** The source may have been replaced since the row was added: its current size decides. */
    private suspend fun verifySize(bytes: Long, fileId: String, expectedBytes: Long?, part: File, meta: File) {
        if (bytes == expectedBytes) return
        val current = try {
            when (val response = api.fileInfo(fileId)) {
                is PixeldrainResponse.Success -> response.body.size
                is PixeldrainResponse.Failure -> throw refused(response, fileId)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw PixeldrainMapper.exception(e, "file=$fileId") // The part is kept for the next attempt.
        }
        if (bytes == current) return
        part.delete()
        meta.delete()
        throw FdvException(ErrorCode.NETWORK, "archive file=$fileId has $bytes bytes, expected $expectedBytes, now $current")
    }

    private fun refused(failure: PixeldrainResponse.Failure, fileId: String) =
        FdvException(errorCodeFor(failure), failure.logDetail("file=$fileId"))

    internal companion object {
        const val PART_NAME = "archive.part"
        const val META_NAME = "archive.meta"
        const val OUTPUT_NAME = "archive.bin"
        val RETRY_DELAYS_MS = listOf(1_000L, 3_000L, 9_000L)
    }
}
