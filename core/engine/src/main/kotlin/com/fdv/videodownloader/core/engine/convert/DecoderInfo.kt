package com.fdv.videodownloader.core.engine.convert

/** One video decoder of the device, reduced to what the playability check needs. */
data class DecoderInfo(
    val name: String,
    /** Lower-case MIME type, e.g. "video/hevc". */
    val mime: String,
    val hardware: Boolean,
    /** MediaCodecInfo.CodecProfileLevel profile constants; empty when the codec reports none. */
    val profiles: Set<Int>,
    /** VideoCapabilities.areSizeAndRateSupported(w, h, fps), or isSizeSupported(w, h) when fps is null. */
    val supports: (width: Int, height: Int, fps: Double?) -> Boolean,
)

interface DecoderCatalog {
    /** Video decoders of this device, read once per process. null = could not be read. */
    fun videoDecoders(): List<DecoderInfo>?
}
