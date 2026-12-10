package com.example.obd_aqua.health

import com.example.obd_aqua.health.reference.ReferenceRanges
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The first car log (2026-12-09, a healthy-looking 7 min drive) through the health engine. */
class CarFixtureHealthTest {

    @Test
    fun `the car log raises no layer 1 alert`() {
        val e = HealthEngine(HealthSettings(), CATALOG)
        val alerts = e.onReadings(carFixtureReadings(), learn = false, score = false)
        assertTrue(alerts.isEmpty(), alerts.joinToString("\n") { it.message })
    }

    @Test
    fun `the hybrid drive of 2026-12-11 raises no layer 1 alert`() {
        // Verified HV blocks and current are in this log, so the block spread rule is live.
        val readings = carFixtureReadings("car_20261211_000219")
        assertTrue(readings.count { it.signalId.startsWith("hv_block_v_") } > 3000)
        val alerts = HealthEngine(HealthSettings(), CATALOG).onReadings(readings, learn = false, score = false)
        assertTrue(alerts.isEmpty(), alerts.joinToString("\n") { it.message })
    }

    @Test
    fun `learning from the car log and scoring it again raises no anomaly`() {
        val e = HealthEngine(HealthSettings(binFreezeSamples = 20), CATALOG)
        val readings = carFixtureReadings()
        e.onReadings(readings, learn = true, score = false)
        assertTrue(e.baselines.entries().any { it.bin.frozen }, "some bins learned")
        e.learningComplete = true
        e.startTrip()
        val alerts = e.onReadings(readings, learn = false, score = true)
        assertTrue(alerts.isEmpty(), alerts.joinToString("\n") { it.message })
    }

    @Test
    fun `the car log sits inside the published reference ranges`() {
        val ref = ReferenceRanges.fromResources()
        val readings = carFixtureReadings()
        fun values(id: String) = readings.filter { it.signalId == id && it.engineRunning == true }.map { it.value }
        val warmCoolant = values("coolant_temp")
        assertTrue(warmCoolant.all { it in 80.0..100.0 }, "coolant ${warmCoolant.min()}–${warmCoolant.max()}")
        val volts = readings.filter { it.signalId == "module_voltage" }.map { it.value }
        val r = ref["aux_12v_ready"]!!
        assertTrue(volts.all { it in r.low..r.high })
        assertEquals(9, ref.ranges.size)
    }
}
