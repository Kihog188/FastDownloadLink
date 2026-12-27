package com.fdv.videodownloader.core.data.pixeldrain

import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.network.PixeldrainApi
import com.fdv.videodownloader.core.network.PixeldrainResponse
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.withTimeoutOrNull

/** Tells a file that is locked by itself from a limit that concerns every download. */
fun interface PixeldrainLimitClassifier {
    /** @return FILE_LOCKED or PRIVATE_OR_REMOVED when only [fileId] is refused, RATE_LIMITED in every other case. */
    suspend fun classify(fileId: String): ErrorCode
}

/** yt-dlp only reports "403"; the reason is in the body of the same answer, so the file is asked for once more. */
class ApiPixeldrainLimitClassifier @Inject constructor(
    private val api: PixeldrainApi,
) : PixeldrainLimitClassifier {

    override suspend fun classify(fileId: String): ErrorCode {
        val response = try {
            withTimeoutOrNull(TIMEOUT_MS) { api.probeFile(fileId) }
        } catch (e: IOException) {
            null // No answer, no reason: the caller logs the original refusal.
        }
        val code = (response as? PixeldrainResponse.Failure)?.let(::errorCodeFor)
        return if (code == ErrorCode.FILE_LOCKED || code == ErrorCode.PRIVATE_OR_REMOVED) code else ErrorCode.RATE_LIMITED
    }

    companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
