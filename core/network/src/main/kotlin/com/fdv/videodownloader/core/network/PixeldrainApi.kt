package com.fdv.videodownloader.core.network

import com.fdv.videodownloader.core.network.dto.PixeldrainFileDto
import com.fdv.videodownloader.core.network.dto.PixeldrainListDto

sealed interface PixeldrainResponse<out T> {
    data class Success<T>(val body: T) : PixeldrainResponse<T>

    /**
     * Non-2xx, or 2xx with `{"success":false}`. [value] is Pixeldrain's machine code ("not_found",
     * "file_rate_limited_captcha_required"…); null when the body is not Pixeldrain JSON.
     */
    data class Failure(val httpCode: Int, val value: String?, val message: String?) : PixeldrainResponse<Nothing>
}

/** Pixeldrain public API (no authentication, HTTPS only). */
interface PixeldrainApi {
    /**
     * GET https://pixeldrain.com/api/file/<id>/info.
     * @throws java.io.IOException on transport errors (including timeouts).
     * @throws kotlinx.serialization.SerializationException on a malformed 2xx body.
     */
    suspend fun fileInfo(id: String): PixeldrainResponse<PixeldrainFileDto>

    /** GET https://pixeldrain.com/api/list/<id>. Same failure contract as [fileInfo]. */
    suspend fun list(id: String): PixeldrainResponse<PixeldrainListDto>

    /**
     * Asks for the first byte of the file itself, to learn why the source refuses it: [fileInfo] may still
     * answer normally. The content is never read.
     * @throws java.io.IOException on transport errors (including timeouts).
     */
    suspend fun probeFile(id: String): PixeldrainResponse<Unit>

    companion object {
        const val BASE_URL = "https://pixeldrain.com"
    }
}
