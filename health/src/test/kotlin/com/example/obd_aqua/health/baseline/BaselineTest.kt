package com.example.obd_aqua.health.baseline

import com.example.obd_aqua.health.CATALOG
import com.example.obd_aqua.health.HealthEngine
import com.example.obd_aqua.health.HealthSettings
import com.example.obd_aqua.health.alerts.AlertLevel
import com.example.obd_aqua.health.alerts.Rules
import com.example.obd_aqua.health.drive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

class BaselineTest {

    private val settings = HealthSettings(binFreezeSamples = 100)

    /** A warm cruise at 1700 rpm, 30 % load, 50 km/h: one bin. STFT is noisy around [stft]. */
    private fun cruise(seconds: Int, startMs: Long = 0, stft: (Int) -> Double = { 0.0 }, seed: Int = 1): List<com.example.obd_aqua.obd.poll.Reading> {
        val rnd = Random(seed)
        return drive(seconds, startMs) { i ->
            mapOf(
                "rpm" to 1700.0, "speed" to 50.0, "engine_load" to 30.0, "coolant_temp" to 90.0,
                "stft_b1" to stft(i) + rnd.nextDouble(-2.0, 2.0),
            )
        }
    }

    @Test
    fun `bin keys follow the operating state`() {
        assertEquals("drive|warm|r1500|l20|s40", OperatingBin.key(rpm = 1700.0, speed = 50.0, load = 30.0, coolant = 90.0))
        assertEquals("idle|cold|r1000|l0", OperatingBin.key(rpm = 1100.0, speed = 0.0, load = 15.0, coolant = 40.0))
        assertEquals("driving, warm, 1500–2000 rpm, load 20–40 %, 40–80 km/h", OperatingBin.describe("drive|warm|r1500|l20|s40"))
    }

    @Test
    fun `a bin learns, then counts as learned after the freeze count`() {
        val e = HealthEngine(settings, CATALOG)
        e.onReadings(cruise(99), learn = true, score = false)
        val bin = "drive|warm|r1500|l20|s40"
        assertFalse(e.baselines["stft_b1", bin]!!.frozen)
        assertNull(e.baselines.score("stft_b1", bin, 0.0))
        e.onReadings(cruise(5, startMs = 99_000), learn = true, score = false)
        assertTrue(e.baselines["stft_b1", bin]!!.frozen)
        assertNotNull(e.baselines.score("stft_b1", bin, 0.0))
    }

    @Test
    fun `nothing is learned without the learn flag, or with the engine stopped`() {
        val e = HealthEngine(settings, CATALOG)
        e.onReadings(cruise(200), learn = false, score = true)
        assertEquals(0, e.baselines.entries().size)
        val stopped = drive(200) { mapOf("rpm" to 0.0, "speed" to 30.0, "engine_load" to 0.0, "coolant_temp" to 90.0, "stft_b1" to 0.0) }
        e.onReadings(stopped, learn = true, score = false)
        assertEquals(0, e.baselines.entries().size)
    }

    @Test
    fun `a sustained shift raises one anomaly after the learning period`() {
        val e = HealthEngine(settings, CATALOG)
        e.onReadings(cruise(300), learn = true, score = false)
        e.learningComplete = true
        // STFT jumps by +15 % (about 13 σ with this noise) for a minute.
        val alerts = e.onReadings(cruise(60, startMs = 400_000, stft = { 15.0 }, seed = 2), learn = true, score = true)
        val anomaly = alerts.filter { it.ruleId == Rules.BASELINE_ANOMALY && it.signalId == "stft_b1" }
        assertEquals(1, anomaly.size, "$alerts")
        assertEquals(AlertLevel.WARNING, anomaly.single().level)
        assertTrue(anomaly.single().timeMs - 400_000 >= 10_000, "held 10 s first")
        assertEquals("drive|warm|r1500|l20|s40", anomaly.single().binKey)
        // The learned bin did not absorb the fault.
        assertTrue(e.baselines["stft_b1", "drive|warm|r1500|l20|s40"]!!.stats.mean < 2.0)
    }

    @Test
    fun `no anomaly during the learning period, or from a short spike`() {
        val e = HealthEngine(settings, CATALOG)
        e.onReadings(cruise(300), learn = true, score = false)
        assertTrue(e.onReadings(cruise(60, 400_000, stft = { 15.0 }), learn = false, score = true).none { it.ruleId == Rules.BASELINE_ANOMALY })
        e.learningComplete = true
        val spike = cruise(60, 500_000, stft = { if (it in 10..14) 15.0 else 0.0 })
        assertTrue(e.onReadings(spike, learn = false, score = true).none { it.ruleId == Rules.BASELINE_ANOMALY })
    }

    @Test
    fun `hysteresis keeps one run and the cooldown blocks a second alert`() {
        val e = HealthEngine(settings, CATALOG)
        e.onReadings(cruise(300), learn = true, score = false)
        e.learningComplete = true
        // Above 4 σ, dipping to about 3 σ (still above the 2.5 σ clear level), then high again.
        val wobble = cruise(120, 400_000, stft = { if (it % 20 < 5) 7.0 else 12.0 })
        val alerts = e.onReadings(wobble, learn = false, score = true).filter { it.ruleId == Rules.BASELINE_ANOMALY }
        assertEquals(1, alerts.size)
        // Back to normal, then high again within 30 min: still quiet.
        e.onReadings(cruise(30, 600_000), learn = false, score = true)
        assertTrue(e.onReadings(cruise(60, 700_000, stft = { 15.0 }), learn = false, score = true).none { it.ruleId == Rules.BASELINE_ANOMALY })
    }

    @Test
    fun `this is normal folds the window in and widens the bin`() {
        val e = HealthEngine(settings, CATALOG)
        e.onReadings(cruise(300), learn = true, score = false)
        val bin = "drive|warm|r1500|l20|s40"
        val before = e.baselines.score("stft_b1", bin, 8.0)!!.z
        val window = cruise(60, 400_000, stft = { 8.0 }).map { Triple(it.timestampMs, it.signalId, it.value) }
        val values = e.windowValues(window, "stft_b1", bin)
        assertEquals(60, values.size)
        e.baselines.fold("stft_b1", bin, values, 460_000)
        val after = e.baselines.score("stft_b1", bin, 8.0)!!.z
        assertTrue(after < before / 1.5, "z $before -> $after")
        assertEquals(1.25, e.baselines["stft_b1", bin]!!.toleranceScale, 1e-9)
    }

    @Test
    fun `air per revolution is derived from MAF and RPM`() {
        val e = HealthEngine(settings, CATALOG)
        val batch = drive(150) { mapOf("rpm" to 1200.0, "speed" to 0.0, "engine_load" to 25.0, "coolant_temp" to 90.0, "maf" to 2.0) }
        e.onReadings(batch, learn = true, score = false)
        val bin = e.baselines["maf_per_rev", "idle|warm|r1000|l20"]!!
        assertEquals(0.1, bin.stats.mean, 1e-9) // 2 g/s at 20 rev/s
        assertTrue(e.trusted("maf_per_rev"))
    }

    @Test
    fun `dirty bins drain once`() {
        val e = HealthEngine(settings, CATALOG)
        e.onReadings(cruise(10), learn = true, score = false)
        assertEquals(1, e.baselines.drainDirty().size)
        assertTrue(e.baselines.drainDirty().isEmpty())
    }
}
