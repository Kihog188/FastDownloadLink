package com.fdv.videodownloader.core.engine

import java.io.File

/**
 * Guesses a file extension from the first bytes of a downloaded file. Used when yt-dlp could not name the
 * container (`<id>.unknown_video`), which happens for plain file URLs served as application/octet-stream.
 */
internal object ContainerSniffer {

    const val HEADER_BYTES = 4096

    fun sniff(file: File): String? {
        val header = ByteArray(HEADER_BYTES)
        val read = file.inputStream().use { input ->
            var total = 0
            while (total < header.size) {
                val n = input.read(header, total, header.size - total)
                if (n < 0) break
                total += n
            }
            total
        }
        return sniff(header.copyOf(read))
    }

    fun sniff(header: ByteArray): String? {
        if (header.size < 4) return null
        return when {
            header.size >= 12 && header.ascii(4, 4) == "ftyp" -> when (header.ascii(8, 4)) {
                "M4A ", "M4B " -> "m4a"
                "qt  " -> "mov"
                "3gp4", "3gp5", "3gp6", "3g2a" -> "3gp"
                else -> "mp4"
            }
            header.startsWith(0x1A, 0x45, 0xDF, 0xA3) -> if (header.containsAscii("webm")) "webm" else "mkv"
            header.ascii(0, 4) == "OggS" -> "ogg"
            header.ascii(0, 4) == "fLaC" -> "flac"
            header.size >= 12 && header.ascii(0, 4) == "RIFF" -> when (header.ascii(8, 4)) {
                "WAVE" -> "wav"
                "AVI " -> "avi"
                else -> null
            }
            header.ascii(0, 3) == "FLV" -> "flv"
            header.ascii(0, 3) == "ID3" -> "mp3"
            header.size > TS_PACKET && header[0] == SYNC && header[TS_PACKET] == SYNC -> "ts"
            header.u(0) == 0xFF && (header.u(1) and 0xF6) == 0xF0 -> "aac" // ADTS: layer bits 00
            header.u(0) == 0xFF && (header.u(1) and 0xE0) == 0xE0 -> "mp3" // MPEG audio frame sync
            looksLikeText(header) -> "html"
            else -> null
        }
    }

    private const val TS_PACKET = 188
    private const val SYNC: Byte = 0x47

    private fun ByteArray.u(index: Int): Int = this[index].toInt() and 0xFF

    private fun ByteArray.ascii(offset: Int, length: Int): String =
        if (size < offset + length) "" else String(this, offset, length, Charsets.ISO_8859_1)

    private fun ByteArray.startsWith(vararg bytes: Int): Boolean =
        size >= bytes.size && bytes.indices.all { u(it) == bytes[it] }

    private fun ByteArray.containsAscii(text: String): Boolean =
        String(this, Charsets.ISO_8859_1).contains(text)

    /** An error or captcha page saved instead of the file. */
    private fun looksLikeText(header: ByteArray): Boolean {
        val start = String(header, 0, minOf(header.size, 64), Charsets.ISO_8859_1).trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        return start.startsWith("<") || start.startsWith("{")
    }
}
