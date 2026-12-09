package com.example.obd_aqua.obd.dtc

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class DtcTest {

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @ParameterizedTest
    @CsvSource("01,33,P0133", "03,03,P0303", "0A,80,P0A80", "30,00,P3000", "41,23,C0123", "81,00,B0100", "C1,55,U0155", "D0,01,U1001")
    fun `two bytes format as a code and back`(a: String, b: String, code: String) {
        assertEquals(code, DtcDecoder.format(a.toInt(16), b.toInt(16)))
        assertEquals(a.toInt(16) to b.toInt(16), DtcDecoder.encode(code))
    }

    @Test
    fun `CAN reply starts with the count`() {
        assertEquals(listOf("P0303", "P0171"), DtcDecoder.decode(bytes(0x43, 0x02, 0x03, 0x03, 0x01, 0x71), DtcType.STORED))
        assertEquals(emptyList<String>(), DtcDecoder.decode(bytes(0x47, 0x00), DtcType.PENDING))
    }

    @Test
    fun `older format packs three codes and pads with zeros`() {
        assertEquals(listOf("P0420"), DtcDecoder.decode(bytes(0x43, 0x04, 0x20, 0x00, 0x00, 0x00, 0x00), DtcType.STORED))
    }

    @Test
    fun `wrong service is not decoded`() {
        assertNull(DtcDecoder.decode(bytes(0x47, 0x00), DtcType.STORED))
        assertNull(DtcDecoder.decode(bytes(), DtcType.PERMANENT))
    }

    @Test
    fun `description table loads and is well formed`() {
        val d = DtcDescriptions.fromResources()
        assertTrue(d.size > 100)
        assertEquals("Cylinder 3 misfire detected", d.describe("P0303"))
        assertNotNull(d["P0A80"])
        assertTrue(d["P3000"]!!.note!!.isNotEmpty(), "Toyota codes carry a caution note")
        assertNull(d.describe("P1999"))
    }

    @ParameterizedTest
    @CsvSource(
        "P0303, 'Powertrain, generic (SAE)'",
        "P2195, 'Powertrain, generic (SAE)'",
        "P1349, 'Powertrain, manufacturer-specific'",
        "P3000, 'Powertrain, manufacturer-specific'",
        "P3400, 'Powertrain, generic (SAE)'",
        "U0100, 'Network, generic (SAE)'",
        "B1234, 'Body, manufacturer-specific'",
    )
    fun `categories follow SAE J2012`(code: String, expected: String) {
        assertEquals(expected, DtcDescriptions.category(code))
    }
}
