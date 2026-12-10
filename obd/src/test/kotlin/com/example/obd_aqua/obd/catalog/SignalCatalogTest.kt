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
    fun `bundled catalogs load`() {
        assertEquals(15, SignalCatalog.fromResources(SignalCatalog.STANDARD_PIDS).signals.size)
        assertEquals(19, SignalCatalog.fromResources(SignalCatalog.TOYOTA_HYBRID).signals.size)
        assertEquals(34, catalog.signals.size)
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
        // Toyota hybrid, replies from car log session_20261210_235102 (parked READY, engine idling).
        "hv_block_v_01, 61 81 36 04 36 04 36 56 35 DB 35 A9 35 89 36 04 35 B2 35 EB 35 EB AD 68 06 9A, 16.878030365453576",
        "hv_block_v_10, 61 81 36 04 36 04 36 56 35 DB 35 A9 35 89 36 04 35 B2 35 EB 35 EB AD 68 06 9A, 16.847516136415656",
        "hv_pack_v, 61 81 36 04 36 04 36 56 35 DB 35 A9 35 89 36 04 35 B2 35 EB 35 EB AD 68 06 9A, 169.0",
        "hv_current, 61 98 74 8C 5E 9E 00 5B 5B 4B, -29.32",
        "hv_current, 61 98 81 57 5D 9E 00 5B 5B 4B, 3.43",
        "mg1_rpm, 61 61 67 6C 6C 91 BC, 4540.0",
        "mg2_rpm, 61 62 62 69 69 7F FE, -2.0",
        "mg2_inverter_temp, 61 71 49 46 4A 00, 33.0",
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
    fun `the ten HV blocks add up to the pack voltage`() {
        // Parked READY, engine off (car log session_20261210_235102).
        val reply = hex("61 81 32 B8 32 66 32 56 32 8F 32 2D 32 7E 32 8F 32 8F 32 56 32 E1 AD 58 06 2C")
        val sum = (1..10).sumOf { catalog.decode("hv_block_v_%02d".format(it), reply)!! }
        assertEquals(catalog.decode("hv_pack_v", reply)!!, sum, 0.5)
    }

    @Test
    fun `engine-derived signals are gated on engine running`() {
        assertTrue(catalog["ltft_b1"]!!.engineRunningOnly)
        assertFalse(catalog["coolant_temp"]!!.engineRunningOnly)
    }
}
