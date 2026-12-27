package com.fdv.videodownloader.core.network

import com.fdv.videodownloader.core.common.di.Dispatcher
import com.fdv.videodownloader.core.common.di.FdvDispatchers
import com.fdv.videodownloader.core.network.dto.PixeldrainErrorDto
import com.fdv.videodownloader.core.network.dto.PixeldrainFileDto
import com.fdv.videodownloader.core.network.dto.PixeldrainListDto
import java.io.IOException
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody

/**
 * [PixeldrainApi] on OkHttp. Calls are enqueued (the caller's thread is never blocked) and cancelled together
 * with the calling coroutine. Bodies are read up to [MAX_BODY_BYTES] and parsed on IO.
 */
class OkHttpPixeldrainApi @Inject constructor(
    private val client: OkHttpClient,
    @Dispatcher(FdvDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : PixeldrainApi {

    override suspend fun fileInfo(id: String): PixeldrainResponse<PixeldrainFileDto> =
        get("${PixeldrainApi.BASE_URL}/api/file/$id/info", PixeldrainFileDto.serializer())

    override suspend fun list(id: String): PixeldrainResponse<PixeldrainListDto> =
        get("${PixeldrainApi.BASE_URL}/api/list/$id", PixeldrainListDto.serializer())

    override suspend fun probeFile(id: String): PixeldrainResponse<Unit> {
        val request = Request.Builder().url("${PixeldrainApi.BASE_URL}/api/file/$id").header("Range", "bytes=0-0").build()
        // A server that ignores the range answers with the whole file: only the body of an error is read.
        val (code, body) = client.newCall(request).await(readBody = { !it.isSuccessful })
        return if (code in 200..299) PixeldrainResponse.Success(Unit) else failure(code, body)
    }

    private suspend fun <T> get(url: String, deserializer: DeserializationStrategy<T>): PixeldrainResponse<T> {
        val request = Request.Builder().url(url).get().build()
        val (code, body) = client.newCall(request).await()
        return withContext(ioDispatcher) { parse(code, body, deserializer) }
    }

    private suspend fun Call.await(
        readBody: (Response) -> Boolean = { true },
    ): Pair<Int, String> = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isCancelled) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    // Anything thrown here would escape on OkHttp's dispatcher thread and leave the caller suspended.
                    val result = try {
                        response.use { it.code to (if (readBody(it)) it.body?.readLimited(MAX_BODY_BYTES).orEmpty() else "") }
                    } catch (e: Throwable) {
                        if (!continuation.isCancelled) continuation.resumeWithException(e)
                        return
                    }
                    continuation.resume(result)
                }
            },
        )
    }

    companion object {
        /** API metadata is a few KB; a 1,000-file list stays well below this. */
        const val MAX_BODY_BYTES: Long = 8L * 1024 * 1024

        internal val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            explicitNulls = false
        }

        /** Pure mapping of a finished HTTP exchange, unit-tested without OkHttp. */
        internal fun <T> parse(code: Int, body: String, deserializer: DeserializationStrategy<T>): PixeldrainResponse<T> {
            if (code !in 200..299) return failure(code, body)
            // 2xx with {"success":false} is still a failure.
            val explicitFailure = runCatching {
                json.parseToJsonElement(body).jsonObject["success"]?.jsonPrimitive?.booleanOrNull == false
            }.getOrDefault(false)
            if (explicitFailure) return failure(code, body)
            return PixeldrainResponse.Success(json.decodeFromString(deserializer, body))
        }

        internal fun failure(code: Int, body: String): PixeldrainResponse.Failure {
            val error = runCatching {
                val element = json.parseToJsonElement(body)
                if (element !is JsonObject) null else json.decodeFromJsonElement(PixeldrainErrorDto.serializer(), element)
            }.getOrNull()
            return PixeldrainResponse.Failure(
                httpCode = code,
                value = error?.value?.takeIf { it.isNotBlank() },
                message = error?.message?.takeIf { it.isNotBlank() },
            )
        }
    }
}

/** The response body is larger than [limitBytes]; the rest of the body is never read. */
class ResponseTooLargeException(val limitBytes: Long) : IOException("response body larger than $limitBytes bytes")

/** Reads the whole body as text, failing as soon as it exceeds [limit] bytes. */
internal fun ResponseBody.readLimited(limit: Long): String {
    if (contentLength() > limit) throw ResponseTooLargeException(limit)
    val source = source()
    if (source.request(limit + 1)) throw ResponseTooLargeException(limit)
    val charset = contentType()?.charset() ?: Charsets.UTF_8
    return source.buffer.readString(charset)
}
