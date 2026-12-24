package com.fdv.videodownloader.core.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ContainerSnifferTest {

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
    private fun ascii(text: String) = text.toByteArray(Charsets.ISO_8859_1)
    private fun ftyp(brand: String) = bytes(0, 0, 0, 0x20) + ascii("ftyp$brand") + ByteArray(16)

    @Test
    fun `iso base media brands`() {
        assertEquals("mp4", ContainerSniffer.sniff(ftyp("isom")))
        assertEquals("mp4", ContainerSniffer.sniff(ftyp("mp42")))
        assertEquals("m4a", ContainerSniffer.sniff(ftyp("M4A ")))
        assertEquals("mov", ContainerSniffer.sniff(ftyp("qt  ")))
        assertEquals("3gp", ContainerSniffer.sniff(ftyp("3gp5")))
    }

    @Test
    fun `matroska and webm`() {
        val ebml = bytes(0x1A, 0x45, 0xDF, 0xA3, 0x9F, 0x42, 0x86, 0x81, 0x01, 0x42, 0x82, 0x84)
        assertEquals("webm", ContainerSniffer.sniff(ebml + ascii("webm") + ByteArray(8)))
        assertEquals("mkv", ContainerSniffer.sniff(ebml + ascii("matroska") + ByteArray(8)))
    }

    @Test
    fun `audio containers`() {
        assertEquals("ogg", ContainerSniffer.sniff(ascii("OggS") + ByteArray(8)))
        assertEquals("flac", ContainerSniffer.sniff(ascii("fLaC") + ByteArray(8)))
        assertEquals("wav", ContainerSniffer.sniff(ascii("RIFF") + bytes(0, 0, 0, 0) + ascii("WAVE")))
        assertEquals("avi", ContainerSniffer.sniff(ascii("RIFF") + bytes(0, 0, 0, 0) + ascii("AVI ")))
        assertEquals("mp3", ContainerSniffer.sniff(ascii("ID3") + bytes(4, 0, 0, 0)))
        assertEquals("mp3", ContainerSniffer.sniff(bytes(0xFF, 0xFB, 0x90, 0x64)))
        assertEquals("aac", ContainerSniffer.sniff(bytes(0xFF, 0xF1, 0x50, 0x80)))
        assertEquals("flv", ContainerSniffer.sniff(ascii("FLV") + bytes(1, 5, 0, 0)))
    }

    @Test
    fun `mpeg transport stream`() {
        val ts = ByteArray(400).also {
            it[0] = 0x47
            it[188] = 0x47
        }
        assertEquals("ts", ContainerSniffer.sniff(ts))
    }

    @Test
    fun `text pages are html, unknown bytes and short headers are null`() {
        assertEquals("html", ContainerSniffer.sniff(ascii("\n  <!DOCTYPE html><html>")))
        assertEquals("html", ContainerSniffer.sniff(ascii("{\"success\":false}")))
        assertNull(ContainerSniffer.sniff(bytes(1, 2, 3, 4, 5, 6, 7, 8)))
        assertNull(ContainerSniffer.sniff(bytes(0x1A, 0x45)))
    }
}
