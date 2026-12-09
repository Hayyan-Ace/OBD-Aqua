package com.example.obd_aqua.obd.mode01

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PidSupportTest {

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test
    fun `bitmap bits map to PIDs`() {
        // BE 1F A8 13: the classic example from SAE J1979 / Wikipedia.
        val pids = PidSupport.decodeBitmap(bytes(0x41, 0x00, 0xBE, 0x1F, 0xA8, 0x13), 0x00)!!
        assertEquals(
            setOf(0x01, 0x03, 0x04, 0x05, 0x06, 0x07, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x13, 0x15, 0x1C, 0x1F, 0x20),
            pids,
        )
    }

    @Test
    fun `second range is offset by its base`() {
        val pids = PidSupport.decodeBitmap(bytes(0x41, 0x20, 0x80, 0x00, 0x00, 0x01), 0x20)!!
        assertEquals(setOf(0x21, 0x40), pids)
    }

    @Test
    fun `wrong echo or short reply is not a bitmap`() {
        assertNull(PidSupport.decodeBitmap(bytes(0x41, 0x20, 0x80, 0x00, 0x00, 0x01), 0x00))
        assertNull(PidSupport.decodeBitmap(bytes(0x41, 0x00, 0x80), 0x00))
        assertNull(PidSupport.decodeBitmap(bytes(0x7F, 0x01, 0x12, 0, 0, 0), 0x00))
    }

    @Test
    fun `lookups across ECUs`() {
        val s = PidSupport(mapOf("7E8" to setOf(0x0C, 0x42), "7EA" to setOf(0x42, 0x5B)))
        assertEquals(listOf("7E8", "7EA"), s.ecusFor(0x42))
        assertEquals(listOf("7EA"), s.ecusFor(0x5B))
        assertEquals(setOf(0x0C, 0x42, 0x5B), s.all)
    }
}
