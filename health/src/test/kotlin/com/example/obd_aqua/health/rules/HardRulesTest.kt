package com.example.obd_aqua.health.rules

import com.example.obd_aqua.health.CATALOG
import com.example.obd_aqua.health.HealthEngine
import com.example.obd_aqua.health.HealthSettings
import com.example.obd_aqua.health.alerts.AlertLevel
import com.example.obd_aqua.health.alerts.Rules
import com.example.obd_aqua.health.drive
import com.example.obd_aqua.health.reading
import com.example.obd_aqua.obd.diag.MisfireCounts
import com.example.obd_aqua.obd.dtc.DtcType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HardRulesTest {

    private fun engine() = HealthEngine(HealthSettings(), CATALOG) { if (it == "P0443") "EVAP purge valve circuit" else null }

    private val warm = mapOf("rpm" to 1200.0, "speed" to 40.0, "engine_load" to 30.0, "stft_b1" to 0.0, "ltft_b1" to 2.0)

    @Test
    fun `coolant above 105 for 10 s is critical, once`() {
        val e = engine()
        val alerts = e.onReadings(drive(30) { warm + ("coolant_temp" to if (it >= 5) 108.0 else 95.0) }, learn = false, score = false)
        val hot = alerts.filter { it.ruleId == Rules.COOLANT_OVERHEAT }
        assertEquals(1, hot.size)
        assertEquals(AlertLevel.CRITICAL, hot.single().level)
        assertEquals(15_000L, hot.single().timeMs) // 108 from t = 5 s, held 10 s
    }

    @Test
    fun `a brief coolant spike does not alert`() {
        val e = engine()
        val alerts = e.onReadings(drive(30) { warm + ("coolant_temp" to if (it in 5..9) 108.0 else 95.0) }, learn = false, score = false)
        assertTrue(alerts.none { it.ruleId == Rules.COOLANT_OVERHEAT })
    }

    @Test
    fun `coolant still cold after 15 min of engine running is a watch`() {
        val e = engine()
        val alerts = e.onReadings(drive(16 * 60) { warm + ("coolant_temp" to 60.0) }, learn = false, score = false)
        val slow = alerts.single { it.ruleId == Rules.SLOW_WARMUP }
        assertEquals(AlertLevel.WATCH, slow.level)
        assertTrue(slow.timeMs >= 15 * 60_000L)
    }

    @Test
    fun `engine-off time does not count toward the warm-up`() {
        val e = engine()
        // Hybrid: the engine runs one minute in three.
        val alerts = e.onReadings(drive(30 * 60) { i -> warm + ("rpm" to if (i % 180 < 60) 1200.0 else 0.0) + ("coolant_temp" to 60.0) }, learn = false, score = false)
        assertTrue(alerts.none { it.ruleId == Rules.SLOW_WARMUP }, "only 10 min of engine time")
    }

    @Test
    fun `12 V below 13 with the car READY means the DC-DC is not charging`() {
        val e = engine()
        val alerts = e.onReadings(drive(60) { warm + ("coolant_temp" to 90.0) + ("module_voltage" to 12.6) }, learn = false, score = false)
        val low = alerts.filter { it.ruleId == Rules.AUX_12V_LOW }
        assertEquals(1, low.size)
        assertTrue("DC-DC" in low.single().message)
    }

    @Test
    fun `12 V at 14_2 like the car log is fine`() {
        val e = engine()
        val alerts = e.onReadings(drive(120) { warm + ("coolant_temp" to 90.0) + ("module_voltage" to 14.2) }, learn = false, score = false)
        assertTrue(alerts.isEmpty(), "$alerts")
    }

    @Test
    fun `fuel trims near Toyota's lean limit for a minute are a watch`() {
        val e = engine()
        val alerts = e.onReadings(drive(90) { warm + ("coolant_temp" to 90.0) + ("stft_b1" to 12.0) + ("ltft_b1" to 15.0) }, learn = false, score = false)
        val trim = alerts.single { it.ruleId == Rules.FUEL_TRIM_LIMIT }
        assertTrue("P0171" in trim.message, trim.message)
    }

    @Test
    fun `fuel trims are ignored while the engine is cold`() {
        val e = engine()
        val alerts = e.onReadings(drive(90) { warm + ("coolant_temp" to 50.0) + ("stft_b1" to 20.0) + ("ltft_b1" to 15.0) }, learn = false, score = false)
        assertTrue(alerts.none { it.ruleId == Rules.FUEL_TRIM_LIMIT })
    }

    @Test
    fun `a new stored code with the light on is critical, a pending one a warning`() {
        val e = engine()
        val stored = e.onNewCodes(DtcType.STORED, listOf("P0443"), milOn = true, t = 0).single()
        assertEquals(AlertLevel.CRITICAL, stored.level)
        assertTrue("EVAP purge valve circuit" in stored.message)
        assertEquals(AlertLevel.WARNING, e.onNewCodes(DtcType.PENDING, listOf("P0303"), milOn = false, t = 0).single().level)
        assertTrue(e.onNewCodes(DtcType.STORED, listOf("P0443"), milOn = true, t = 1).isEmpty(), "once per trip")
    }

    @Test
    fun `misfires rising on one cylinder warn, and a repeat next trip is critical`() {
        val e = engine()
        fun counts(c3: Int) = (1..4).map { MisfireCounts(it, ewma10 = 0, currentCycle = if (it == 3) c3 else 0) }
        assertTrue(e.onMisfires(counts(2), 0).isEmpty())
        val first = e.onMisfires(counts(9), 45_000).single()
        assertEquals(AlertLevel.WARNING, first.level)
        assertTrue(first.message.startsWith("Cylinder 3: 9 misfires"), first.message)
        assertEquals(setOf(3), e.misfireCylindersThisTrip)

        e.startTrip(previousMisfireCylinders = setOf(3))
        e.onMisfires(counts(0), 0)
        assertEquals(AlertLevel.CRITICAL, e.onMisfires(counts(6), 45_000).single().level)
    }

    @Test
    fun `one cylinder holding most misfires warns even without a rise this trip`() {
        val e = engine()
        val counts = listOf(MisfireCounts(1, 0, 1), MisfireCounts(2, 0, 0), MisfireCounts(3, 0, 11), MisfireCounts(4, 0, 1))
        assertTrue("85 %" in e.onMisfires(counts, 0).single().message)
    }

    @Test
    fun `catalyst above 900 for 30 s warns`() {
        val e = engine()
        val alerts = e.onReadings(drive(60) { warm + ("coolant_temp" to 90.0) + ("catalyst_temp_b1s1" to 920.0) }, learn = false, score = false)
        assertEquals(1, alerts.count { it.ruleId == Rules.CATALYST_HOT })
    }

    @Test
    fun `unverified signals never raise an alert`() {
        // The HV cell temperatures are still unverified (M4): 70 °C for 30 s must stay silent.
        val e = engine()
        val batch = (0 until 30).flatMap { i ->
            val t = i * 1000L
            listOf(reading("hv_battery_temp_1", 70.0, t), reading("hv_battery_temp_2", 40.0, t))
        }
        assertTrue(e.onReadings(batch, learn = false, score = false).isEmpty())
    }

    @Test
    fun `a weak HV block at rest raises a warning`() {
        // hv_block_v_* and hv_current are verified from the car log of 2026-12-10.
        val e = engine()
        val batch = (0 until 30).flatMap { i ->
            val t = i * 1000L
            (1..10).map { reading("hv_block_v_%02d".format(it), if (it == 4) 14.9 else 15.8, t) } +
                reading("hv_current", 2.0, t)
        }
        val alerts = e.onReadings(batch, learn = false, score = false)
        assertEquals(listOf(Rules.HV_BLOCK_SPREAD), alerts.map { it.ruleId })
        assertTrue("04" in alerts.single().message, alerts.single().message)
    }
}
