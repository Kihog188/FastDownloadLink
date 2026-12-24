package com.fdv.videodownloader.core.engine.convert

import android.media.MediaCodecInfo.CodecProfileLevel

/**
 * Decides whether the default player can show a video: true when at least one **hardware** decoder supports
 * the codec, the profile (10-bit sources need a 10-bit profile), 4:2:0 chroma and the display size (either
 * orientation) at the source frame rate. Software decoders never count, whatever the resolution.
 *
 * CodecProfileLevel values are compile-time constants, so this object runs in plain JVM tests.
 */
object PlayabilityChecker {

    fun isPlayable(video: SourceVideo, decoders: List<DecoderInfo>): Boolean {
        if (video.chroma != ChromaFormat.YUV420 && video.chroma != ChromaFormat.UNKNOWN) return false
        val mime = mimeOf(video.codec) ?: return false
        val requirement = requirementOf(video) ?: return false
        val size = video.displaySize
        return decoders.any { decoder ->
            decoder.hardware &&
                decoder.mime.equals(mime, ignoreCase = true) &&
                requirement.accepts(decoder.profiles) &&
                (decoder.supportsSafely(size.width, size.height, video.fps) ||
                    decoder.supportsSafely(size.height, size.width, video.fps))
        }
    }

    fun mimeOf(codec: String): String? = when (codec.lowercase()) {
        "h264" -> "video/avc"
        "hevc" -> "video/hevc"
        "vp9" -> "video/x-vnd.on2.vp9"
        "av1" -> "video/av01"
        "vp8" -> "video/x-vnd.on2.vp8"
        "mpeg4" -> "video/mp4v-es"
        "h263" -> "video/3gpp"
        "mpeg2video" -> "video/mpeg2"
        else -> null
    }

    /**
     * Profiles a decoder must list for this source.
     * @property accepted null = codec without a profile check.
     * @property basic the source is 8-bit in the codec's base profile: a decoder listing no profile is accepted.
     */
    private class Requirement(val accepted: Set<Int>?, val basic: Boolean) {
        fun accepts(decoderProfiles: Set<Int>): Boolean = when {
            decoderProfiles.isEmpty() -> basic
            accepted == null -> true
            else -> decoderProfiles.any { it in accepted }
        }
    }

    /** null = no decoder can play this profile / bit depth. */
    private fun requirementOf(video: SourceVideo): Requirement? {
        val profile = video.profile?.trim()?.lowercase()
        val depth = video.bitDepth
        return when (video.codec.lowercase()) {
            "h264" -> h264(profile, depth)
            "hevc" -> hevc(profile, depth)
            "vp9" -> vp9(profile, depth)
            "av1" -> av1(profile, depth)
            "vp8", "mpeg4", "h263", "mpeg2video" -> if (depth == 8) Requirement(accepted = null, basic = true) else null
            else -> null
        }
    }

    private val AVC_BASELINE = setOf(
        CodecProfileLevel.AVCProfileConstrainedBaseline,
        CodecProfileLevel.AVCProfileBaseline,
        CodecProfileLevel.AVCProfileMain,
        CodecProfileLevel.AVCProfileHigh,
    )
    private val AVC_MAIN = setOf(CodecProfileLevel.AVCProfileMain, CodecProfileLevel.AVCProfileHigh)
    private val AVC_HIGH = setOf(CodecProfileLevel.AVCProfileHigh)
    private val AVC_HIGH10 = setOf(CodecProfileLevel.AVCProfileHigh10)

    private fun h264(profile: String?, depth: Int): Requirement? = when {
        profile != null && ("4:2:2" in profile || "4:4:4" in profile) -> null
        depth > 10 -> null
        depth == 10 -> if (profile == null) null else Requirement(AVC_HIGH10, basic = false)
        profile != null && profile.startsWith("high 10") -> Requirement(AVC_HIGH10, basic = false)
        profile != null && "baseline" in profile -> Requirement(AVC_BASELINE, basic = true)
        profile != null && "high" in profile -> Requirement(AVC_HIGH, basic = false)
        // "Main", absent or unknown 8-bit profile: the codec's base profile.
        else -> Requirement(AVC_MAIN, basic = true)
    }

    private val HEVC_MAIN = setOf(CodecProfileLevel.HEVCProfileMain, CodecProfileLevel.HEVCProfileMain10)
    private val HEVC_MAIN10 = setOf(
        CodecProfileLevel.HEVCProfileMain10,
        CodecProfileLevel.HEVCProfileMain10HDR10,
        CodecProfileLevel.HEVCProfileMain10HDR10Plus,
    )

    private fun hevc(profile: String?, depth: Int): Requirement? = when {
        depth > 10 -> null
        profile == null -> if (depth == 8) Requirement(HEVC_MAIN, basic = true) else null
        profile == "main 10" -> Requirement(HEVC_MAIN10, basic = false)
        profile == "main" || profile == "main still picture" ->
            if (depth == 8) Requirement(HEVC_MAIN, basic = true) else Requirement(HEVC_MAIN10, basic = false)
        // Rext (4:2:2 / 4:4:4 / 12-bit) and anything else.
        else -> null
    }

    private val VP9_PROFILE0 = setOf(CodecProfileLevel.VP9Profile0)
    private val VP9_PROFILE2 = setOf(
        CodecProfileLevel.VP9Profile2,
        CodecProfileLevel.VP9Profile2HDR,
        CodecProfileLevel.VP9Profile2HDR10Plus,
    )

    private fun vp9(profile: String?, depth: Int): Requirement? = when {
        profile == null -> if (depth == 8) Requirement(VP9_PROFILE0, basic = true) else null
        profile == "profile 0" -> if (depth == 8) Requirement(VP9_PROFILE0, basic = true) else null
        profile == "profile 2" -> if (depth <= 10) Requirement(VP9_PROFILE2, basic = false) else null
        else -> null
    }

    private val AV1_MAIN10 = setOf(
        CodecProfileLevel.AV1ProfileMain10,
        CodecProfileLevel.AV1ProfileMain10HDR10,
        CodecProfileLevel.AV1ProfileMain10HDR10Plus,
    )
    private val AV1_MAIN8 = AV1_MAIN10 + CodecProfileLevel.AV1ProfileMain8

    private fun av1(profile: String?, depth: Int): Requirement? = when {
        profile == null -> if (depth == 8) Requirement(AV1_MAIN8, basic = true) else null
        profile != "main" -> null // High, Professional
        depth == 8 -> Requirement(AV1_MAIN8, basic = true)
        depth == 10 -> Requirement(AV1_MAIN10, basic = false)
        else -> null
    }

    private fun DecoderInfo.supportsSafely(width: Int, height: Int, fps: Double?): Boolean =
        runCatching { supports(width, height, fps) }.getOrDefault(false)
}
