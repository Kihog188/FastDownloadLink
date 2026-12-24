package com.fdv.videodownloader.core.engine.convert

import kotlin.math.roundToInt
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** ffprobe output could not be used (invalid JSON, video stream without codec or size). */
class ProbeException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Parses `ffprobe -print_format json -show_streams -show_format`. */
object FfprobeParser {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
        explicitNulls = false
    }

    /** Still images stored as a video stream (cover art), never the main video. */
    private val IMAGE_CODECS = setOf("mjpeg", "png", "bmp", "gif", "webp")

    private val DEPTH_SUFFIX = Regex("""(\d+)(le|be)$""")

    /** @throws ProbeException */
    fun parse(output: String): SourceMedia {
        val doc = try {
            json.decodeFromString(FfprobeJson.serializer(), jsonDocument(output))
        } catch (e: Exception) {
            throw ProbeException("invalid ffprobe output: ${e.javaClass.simpleName}", e)
        }
        val streams = doc.streams.orEmpty()
        val videoStream = streams.firstOrNull { it.isMainVideoCandidate() }
        val video = videoStream?.let(::toVideo)
        val audio = streams.firstOrNull { it.codecType == "audio" }?.let { stream ->
            SourceAudio(stream.index ?: 0, stream.codecName?.lowercase().orEmpty())
        }
        val duration = (doc.format?.duration.asDouble() ?: videoStream?.duration.asDouble())?.takeIf { it > 0 }
        return SourceMedia(video, audio, duration)
    }

    private fun FfprobeStream.isMainVideoCandidate(): Boolean =
        codecType == "video" && disposition?.attachedPic != 1 && codecName?.lowercase() !in IMAGE_CODECS

    private fun toVideo(stream: FfprobeStream): SourceVideo {
        val codec = stream.codecName?.lowercase()?.takeIf { it.isNotBlank() }
            ?: throw ProbeException("video stream without codec_name")
        val width = stream.width?.takeIf { it > 0 } ?: throw ProbeException("video stream without width")
        val height = stream.height?.takeIf { it > 0 } ?: throw ProbeException("video stream without height")
        val pixFmt = stream.pixFmt?.lowercase()?.takeIf { it.isNotBlank() }
        val rawBits = stream.bitsPerRawSample.asDouble()?.toInt()?.takeIf { it > 0 }
        return SourceVideo(
            streamIndex = stream.index ?: 0,
            codec = codec,
            profile = stream.profile?.takeIf { it.isNotBlank() && it != "unknown" },
            pixFmt = pixFmt,
            bitDepth = rawBits ?: bitDepthOf(pixFmt),
            chroma = chromaOf(pixFmt),
            codedSize = VideoSize(width, height),
            rotationDegrees = rotationOf(stream),
            fps = frameRate(stream.avgFrameRate) ?: frameRate(stream.rFrameRate),
        )
    }

    internal fun bitDepthOf(pixFmt: String?): Int {
        if (pixFmt == null) return 8
        if (pixFmt.startsWith("p01") || pixFmt.startsWith("p21") || pixFmt.startsWith("p41")) {
            return if (pixFmt.startsWith("p016") || pixFmt.startsWith("p216") || pixFmt.startsWith("p416")) 16 else 10
        }
        return DEPTH_SUFFIX.find(pixFmt)?.groupValues?.get(1)?.toIntOrNull() ?: 8
    }

    internal fun chromaOf(pixFmt: String?): ChromaFormat {
        val f = pixFmt ?: return ChromaFormat.UNKNOWN
        return when {
            f.startsWith("yuv420") || f.startsWith("yuvj420") || f == "nv12" || f == "nv21" ||
                f.startsWith("p010") || f.startsWith("p016") -> ChromaFormat.YUV420
            f.startsWith("yuv422") || f.startsWith("yuvj422") || f == "nv16" || f.startsWith("p210") ->
                ChromaFormat.YUV422
            f.startsWith("yuv444") || f.startsWith("yuvj444") || f.startsWith("gbrp") || f.startsWith("p410") ->
                ChromaFormat.YUV444
            f.startsWith("gray") -> ChromaFormat.MONOCHROME
            else -> ChromaFormat.UNKNOWN
        }
    }

    /** Display matrix rotation (side data, may be negative) wins over the legacy `rotate` tag. */
    private fun rotationOf(stream: FfprobeStream): Int {
        val raw = stream.sideDataList.orEmpty().firstNotNullOfOrNull { it.rotation.asDouble() }
            ?: (stream.tags?.get("rotate") as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
            ?: return 0
        val quarter = (raw / 90.0).roundToInt()
        return ((quarter % 4 + 4) % 4) * 90
    }

    /**
     * "24000/1001", "30/1", "25"; "0/0", non-positive values and rates above [MAX_FPS] (timebase-like values
     * such as "90000/1" from broken headers) -> null.
     */
    internal fun frameRate(text: String?): Double? {
        val value = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val parts = value.split('/')
        val rate = when (parts.size) {
            1 -> parts[0].toDoubleOrNull()
            2 -> {
                val num = parts[0].toDoubleOrNull()
                val den = parts[1].toDoubleOrNull()
                if (num == null || den == null || den == 0.0) null else num / den
            }
            else -> null
        }
        return rate?.takeIf { it > 0 && it.isFinite() && it <= MAX_FPS }
    }

    internal const val MAX_FPS = 240.0

    /** Skips anything printed before the JSON document, in case warnings end up on the same stream. */
    private fun jsonDocument(output: String): String {
        val lines = output.lineSequence().toList()
        val start = lines.indexOfFirst { it.trimEnd() == "{" }
        return if (start < 0) output else lines.drop(start).joinToString("\n")
    }

    private fun JsonElement?.asDouble(): Double? =
        (this as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.takeIf { it.isFinite() }
}

@Serializable
internal data class FfprobeJson(
    @SerialName("streams") val streams: List<FfprobeStream>? = null,
    @SerialName("format") val format: FfprobeFormat? = null,
)

@Serializable
internal data class FfprobeStream(
    @SerialName("index") val index: Int? = null,
    @SerialName("codec_type") val codecType: String? = null,
    @SerialName("codec_name") val codecName: String? = null,
    @SerialName("profile") val profile: String? = null,
    @SerialName("pix_fmt") val pixFmt: String? = null,
    @SerialName("width") val width: Int? = null,
    @SerialName("height") val height: Int? = null,
    @SerialName("avg_frame_rate") val avgFrameRate: String? = null,
    @SerialName("r_frame_rate") val rFrameRate: String? = null,
    // ffprobe prints these numbers as strings; JsonElement accepts both forms.
    @SerialName("bits_per_raw_sample") val bitsPerRawSample: JsonElement? = null,
    @SerialName("duration") val duration: JsonElement? = null,
    @SerialName("disposition") val disposition: FfprobeDisposition? = null,
    @SerialName("side_data_list") val sideDataList: List<FfprobeSideData>? = null,
    @SerialName("tags") val tags: JsonObject? = null,
)

@Serializable
internal data class FfprobeDisposition(
    @SerialName("attached_pic") val attachedPic: Int? = null,
)

@Serializable
internal data class FfprobeSideData(
    @SerialName("rotation") val rotation: JsonElement? = null,
)

@Serializable
internal data class FfprobeFormat(
    @SerialName("duration") val duration: JsonElement? = null,
)
