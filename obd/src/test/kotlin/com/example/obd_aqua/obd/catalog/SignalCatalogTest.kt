package com.example.obd_aqua.obd.catalog

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class SignalCatalogTest {

    private val catalog = SignalCatalog.fromResources()

    private fun hex(s: String) = s.split(" ").map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun `bundled standard catalog loads`() {
        assertEquals(15, catalog.signals.size)
        // Spec rule 4: a signal is verified only by a car log, and the note says which one.
        catalog.signals.filter { it.verified }.forEach {
            assertTrue(it.notes?.contains("car log") == true, "${it.id} is verified without naming the car log")
        }
    }

    @Test
    fun `every signal decodes a full-scale reply within its declared range`() {
        for (def in catalog.signals) {
            val formula = catalog.formula(def.id)
            for (fill in listOf(0x00, 0x80, 0xFF)) {
                val payload = SignalCatalog.expectedEcho(def.request) +
                    ByteArray(def.offset + formula.bytesNeeded) { fill.toByte() }
                val value = catalog.decode(def.id, payload)!!
                def.min?.let { assertTrue(value >= it - 1e-9, "${def.id}: $value < min $it") }
                def.max?.let { assertTrue(value <= it + 1e-9, "${def.id}: $value > max $it") }
            }
        }
    }

    @ParameterizedTest(name = "{0} from [{1}] = {2}")
    @CsvSource(
        "rpm, 41 0C 1A F8, 1726.0",
        "speed, 41 0D 32, 50.0",
        "coolant_temp, 41 05 7B, 83.0",
        "engine_load, 41 04 FF, 100.0",
        "stft_b1, 41 06 80, 0.0",
        "ltft_b1, 41 07 70, -12.5",
        "timing_advance, 41 0E 94, 10.0",
        "maf, 41 10 01 F4, 5.0",
        "catalyst_temp_b1s1, 41 3C 13 88, 460.0",
        "module_voltage, 41 42 36 B0, 14.0",
        "hv_soc, 41 5B 99, 60.0",
        "mil_on, 41 01 83 07 E5 00, 1.0",
        "dtc_count, 41 01 83 07 E5 00, 3.0",
    )
    fun `known replies decode to known values`(id: String, reply: String, expected: Double) {
        assertEquals(expected, catalog.decode(id, hex(reply))!!, 1e-9)
    }

    @Test
    fun `a reply to another request is not decoded`() {
        assertNull(catalog.decode("rpm", hex("41 0D 32 00")))
        assertNull(catalog.decode("rpm", hex("7F 01 12")))
    }

    @Test
    fun `a short reply is not decoded`() {
        assertNull(catalog.decode("rpm", hex("41 0C 1A")))
    }

    @Test
    fun `one request feeds several signals`() {
        val ids = catalog.byRequest().getValue("7DF" to "0101").map { it.id }
        assertEquals(listOf("mil_on", "dtc_count"), ids)
    }

    @Test
    fun `positive reply echo`() {
        assertTrue(SignalCatalog.expectedEcho("010C").contentEquals(hex("41 0C")))
        assertTrue(SignalCatalog.expectedEcho("2181").contentEquals(hex("61 81")))
        assertTrue(SignalCatalog.expectedEcho("03").contentEquals(hex("43")))
    }

    @Test
    fun `duplicate ids are rejected`() {
        val file = """{"version":1,"signals":[
            {"id":"x","name":"x","unit":"","request":"010C","formula":"A","tier":"fast","verified":false},
            {"id":"x","name":"x","unit":"","request":"010D","formula":"A","tier":"fast","verified":false}]}"""
        assertThrows<IllegalArgumentException> { SignalCatalog.fromJson(file) }
    }

    @Test
    fun `bad formula or request in JSON fails at load time`() {
        val badFormula = """{"version":1,"signals":[
            {"id":"x","name":"x","unit":"","request":"010C","formula":"A+","tier":"fast","verified":false}]}"""
        val badRequest = """{"version":1,"signals":[
            {"id":"x","name":"x","unit":"","request":"01ZZ","formula":"A","tier":"fast","verified":false}]}"""
        assertThrows<IllegalArgumentException> { SignalCatalog.fromJson(badFormula) }
        assertThrows<IllegalArgumentException> { SignalCatalog.fromJson(badRequest) }
    }

    @Test
    fun `engine-derived signals are gated on engine running`() {
        assertTrue(catalog["ltft_b1"]!!.engineRunningOnly)
        assertFalse(catalog["coolant_temp"]!!.engineRunningOnly)
    }
}
