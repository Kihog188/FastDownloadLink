package com.fdv.videodownloader.core.engine.convert

import android.media.MediaCodecInfo.CodecProfileLevel

internal object ConvertFixtures {

    fun json(name: String): String =
        requireNotNull(javaClass.classLoader?.getResource(name)) { "missing test resource $name" }.readText()

    fun media(name: String): SourceMedia = FfprobeParser.parse(json(name))

    fun video(name: String): SourceVideo = requireNotNull(media(name).video) { "no video in $name" }

    fun decoder(
        mime: String,
        profiles: Set<Int>,
        maxWidth: Int,
        maxHeight: Int,
        maxFps: Double,
        hardware: Boolean = true,
        name: String = "c2.vendor.$mime",
    ) = DecoderInfo(
        name = name,
        mime = mime,
        hardware = hardware,
        profiles = profiles,
        supports = { w, h, fps -> w <= maxWidth && h <= maxHeight && (fps == null || fps <= maxFps) },
    )

    /**
     * "A22-like" device (assumption for tests, not real specs): AVC Baseline/Main/High <= 1920x1088 @ 60,
     * HEVC Main <= 2560x1440 @ 30 (no Main10), VP9 Profile 0 <= 1920x1088, no AV1, plus a **software**
     * HEVC Main10 decoder <= 4096x2304 that must never count.
     */
    val A22: List<DecoderInfo> = listOf(
        decoder(
            "video/avc",
            setOf(
                CodecProfileLevel.AVCProfileBaseline,
                CodecProfileLevel.AVCProfileConstrainedBaseline,
                CodecProfileLevel.AVCProfileMain,
                CodecProfileLevel.AVCProfileHigh,
            ),
            1920, 1088, 60.0,
        ),
        decoder("video/hevc", setOf(CodecProfileLevel.HEVCProfileMain), 2560, 1440, 30.0),
        decoder("video/x-vnd.on2.vp9", setOf(CodecProfileLevel.VP9Profile0), 1920, 1088, 60.0),
        decoder(
            "video/hevc",
            setOf(CodecProfileLevel.HEVCProfileMain, CodecProfileLevel.HEVCProfileMain10),
            4096, 2304, 60.0,
            hardware = false,
            name = "c2.android.hevc.decoder",
        ),
    )
}
