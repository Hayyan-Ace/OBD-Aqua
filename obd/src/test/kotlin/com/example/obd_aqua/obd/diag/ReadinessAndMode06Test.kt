package com.example.obd_aqua.obd.diag

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReadinessAndMode06Test {

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test
    fun `spark-ignition readiness`() {
        // MIL on, 2 codes; misfire/fuel/components available, components incomplete;
        // catalyst, evap, O2, O2 heater available; evap incomplete.
        val r = Readiness.decode(bytes(0x41, 0x01, 0x82, 0x47, 0x65, 0x04))!!
        assertTrue(r.milOn)
        assertEquals(2, r.dtcCount)
        assertFalse(r.compressionIgnition)
        val available = r.monitors.filter { it.available }.map { it.name }
        assertEquals(
            listOf("Misfire", "Fuel system", "Comprehensive components", "Catalyst", "Evaporative system", "Oxygen sensor", "Oxygen sensor heater"),
            available,
        )
        assertEquals(listOf("Comprehensive components", "Evaporative system"), r.incomplete.map { it.name })
    }

    @Test
    fun `compression-ignition monitors use the diesel names`() {
        val r = Readiness.decode(bytes(0x41, 0x01, 0x00, 0x0F, 0x80, 0x00))!!
        assertTrue(r.compressionIgnition)
        assertTrue(r.monitors.any { it.name == "EGR/VVT system" && it.available })
        assertFalse(r.monitors.any { it.name == "Reserved" })
    }

    @Test
    fun `not a 0101 reply`() {
        assertNull(Readiness.decode(bytes(0x41, 0x0C, 0, 0, 0, 0)))
    }

    @Test
    fun `mode 06 records parse with min and max`() {
        val results = Mode06.parse(
            bytes(
                0x46,
                0xA4, 0x0B, 0x24, 0x00, 0x03, 0x00, 0x00, 0xFF, 0xFF,
                0xA4, 0x0C, 0x24, 0x00, 0x0E, 0x00, 0x00, 0xFF, 0xFF,
            ),
        )!!
        assertEquals(2, results.size)
        assertEquals(TestResult(0xA4, 0x0C, 0x24, 14, 0, 0xFFFF), results[1])
        assertTrue(results.all { it.passed })
        assertEquals(listOf(MisfireCounts(3, 3, 14)), Mode06.misfires(results))
    }

    @Test
    fun `signed unit ids give negative values`() {
        val r = Mode06.parse(bytes(0x46, 0x01, 0x01, 0x96, 0xFF, 0xF6, 0xFF, 0x00, 0x00, 0x64))!!.single()
        assertEquals(-10, r.value)
        assertEquals(-256, r.min)
        assertTrue(r.passed)
    }

    @Test
    fun `bitmap reply or truncated record is not a test result`() {
        assertNull(Mode06.parse(bytes(0x46, 0x00, 0x00, 0x00, 0x00, 0x01)))
        assertNull(Mode06.parse(bytes(0x46, 0xA2, 0x0B, 0x24, 0x00)))
    }
}
