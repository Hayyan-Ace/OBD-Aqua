package com.example.obd_aqua.transport.log

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class FrameEscapingTest {

    @Test
    fun `typical ELM reply escapes readably`() {
        val reply = "010C\r41 0C 1A F8 \r\r>".toByteArray(Charsets.ISO_8859_1)
        assertEquals("010C\\r41 0C 1A F8 \\r\\r>", FrameEscaping.escape(reply))
    }

    @Test
    fun `NUL, high bytes and backslash`() {
        val bytes = byteArrayOf(0x00, 0xFF.toByte(), '\\'.code.toByte(), '\n'.code.toByte(), 0x7F)
        assertEquals("\\x00\\xFF\\\\\\n\\x7F", FrameEscaping.escape(bytes))
    }

    @Test
    fun `every byte value round-trips`() {
        val all = ByteArray(256) { it.toByte() }
        assertArrayEquals(all, FrameEscaping.unescape(FrameEscaping.escape(all)))
    }

    @Test
    fun `bad escapes are rejected`() {
        assertThrows<IllegalArgumentException> { FrameEscaping.unescape("abc\\") }
        assertThrows<IllegalArgumentException> { FrameEscaping.unescape("\\q") }
        assertThrows<IllegalArgumentException> { FrameEscaping.unescape("\\x4") }
    }
}
