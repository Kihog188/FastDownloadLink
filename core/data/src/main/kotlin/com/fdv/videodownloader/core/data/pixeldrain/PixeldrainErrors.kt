package com.fdv.videodownloader.core.data.pixeldrain

import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.network.PixeldrainResponse

/** Refusals that concern one file only. */
private val LOCKED_FILE = setOf(
    "file_rate_limited_captcha_required",
    "virus_detected_captcha_required",
    "hotlink_detected",
)

/** Refusals that concern every file: the network used too much, or the server is busy. */
private val SHARED_LIMIT = setOf("max_concurrent_downloads", "transfer_limit_exceeded", "download_limit_exceeded")
private val SHARED_LIMIT_PREFIXES = listOf("ip_download_limited", "server_overload")

/** Why a download was refused. A 403 without a known reason counts as a limit for every file. */
fun errorCodeFor(failure: PixeldrainResponse.Failure): ErrorCode {
    val value = failure.value.orEmpty()
    return when {
        value in LOCKED_FILE -> ErrorCode.FILE_LOCKED
        value == "not_found" || failure.httpCode == 404 || failure.httpCode == 451 -> ErrorCode.PRIVATE_OR_REMOVED
        value in SHARED_LIMIT || SHARED_LIMIT_PREFIXES.any(value::startsWith) -> ErrorCode.RATE_LIMITED
        failure.httpCode == 429 || failure.httpCode == 403 -> ErrorCode.RATE_LIMITED
        failure.httpCode in 500..599 -> ErrorCode.NETWORK
        else -> ErrorCode.UNKNOWN
    }
}

internal fun PixeldrainResponse.Failure.logDetail(what: String): String =
    "pixeldrain $what http=$httpCode value=$value message=$message"
