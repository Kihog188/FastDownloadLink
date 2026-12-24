package com.fdv.videodownloader.core.engine.convert

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.util.Log
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Video decoders from `MediaCodecList(REGULAR_CODECS)`, read once per process. Encoders and `.secure` variants
 * are skipped. Call from an IO thread: the first read can take a few hundred milliseconds.
 *
 * Hardware detection:
 * - API 29+: `isHardwareAccelerated && !isSoftwareOnly && !isAlias`.
 * - API 26-28: by name. Android's software codecs are `OMX.google.*` / `c2.android.*`; vendor software
 *   decoders contain `.ffmpeg.` or a `.sw` part.
 */
@Singleton
class MediaCodecDecoderCatalog @Inject constructor() : DecoderCatalog {

    private val decoders: List<DecoderInfo>? by lazy {
        try {
            read()
        } catch (e: Exception) {
            Log.w(TAG, "MediaCodecList unreadable: ${e.javaClass.simpleName}")
            null
        }
    }

    override fun videoDecoders(): List<DecoderInfo>? = decoders

    private fun read(): List<DecoderInfo> =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { !it.isEncoder && !it.name.lowercase(Locale.ROOT).endsWith(".secure") }
            .flatMap { info ->
                val hardware = isHardware(info)
                info.supportedTypes
                    .filter { it.lowercase(Locale.ROOT).startsWith("video/") }
                    .mapNotNull { type -> runCatching { toDecoderInfo(info, type, hardware) }.getOrNull() }
            }

    private fun toDecoderInfo(info: MediaCodecInfo, type: String, hardware: Boolean): DecoderInfo? {
        val caps = info.getCapabilitiesForType(type)
        val video = caps.videoCapabilities ?: return null
        return DecoderInfo(
            name = info.name,
            mime = type.lowercase(Locale.ROOT),
            hardware = hardware,
            profiles = caps.profileLevels.orEmpty().map { it.profile }.toSet(),
            supports = { w, h, fps ->
                if (fps != null) video.areSizeAndRateSupported(w, h, fps) else video.isSizeSupported(w, h)
            },
        )
    }

    private fun isHardware(info: MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            info.isHardwareAccelerated && !info.isSoftwareOnly && !info.isAlias
        } else {
            isHardwareByName(info.name)
        }

    internal companion object {
        private const val TAG = "DecoderCatalog"

        fun isHardwareByName(name: String): Boolean {
            val n = name.lowercase(Locale.ROOT)
            return !n.startsWith("omx.google.") &&
                !n.startsWith("c2.android.") &&
                !n.contains(".ffmpeg.") &&
                !n.contains("c2.ffmpeg") &&
                !n.contains(".sw.") &&
                !n.endsWith(".sw")
        }
    }
}
