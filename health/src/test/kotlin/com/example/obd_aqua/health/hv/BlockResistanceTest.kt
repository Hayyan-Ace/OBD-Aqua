package com.example.obd_aqua.health.hv

import com.example.obd_aqua.health.HealthSettings
import com.example.obd_aqua.health.alerts.Rules
import com.example.obd_aqua.health.carFixtureReadings
import com.example.obd_aqua.health.trip.TripStats
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class BlockResistanceTest {

    /** 10 blocks at [rest] V each, block [weak] with [extraMOhm] more resistance, at [amps]. */
    private fun feed(b: BlockResistance, t: Long, amps: Double, weak: Int = 3, extraMOhm: Double = 8.0, restMv: Double = 0.0) {
        b.add(t, "hv_current", amps)
        for (k in 1..10) {
            val base = 15.8 - amps * 0.020 // every block: 20 mΩ
            val v = if (k == weak) base - amps * extraMOhm / 1000 + restMv / 1000 else base
            b.add(t + 120, "hv_block_v_%02d".format(k), v)
        }
    }

    @Test
    fun `a block with more resistance stands out against the pack`() {
        val b = BlockResistance()
        var t = 0L
        repeat(80) { i ->
            feed(b, t, amps = listOf(-40.0, -10.0, 0.0, 20.0, 45.0)[i % 5], restMv = -50.0)
            t += 1_000
        }
        val r = checkNotNull(b.result())
        assertEquals(80, r.pairs)
        // Relative to the pack average: the weak block +7.2 (8 × 9/10), the others −0.8 each.
        assertEquals(7.2, r.resistanceMOhm[2], 1e-6)
        assertTrue(r.resistanceMOhm.filterIndexed { i, _ -> i != 2 }.all { abs(it + 0.8) < 1e-6 })
        assertEquals(-45.0, r.restOffsetMv[2], 1e-6)
    }

    @Test
    fun `no result without both charging and discharging`() {
        val b = BlockResistance()
        repeat(80) { i -> feed(b, i * 1_000L, amps = 5.0 + (i % 5) * 10) }
        assertNull(b.result())
    }

    @Test
    fun `a block set too far from any current reading is not used`() {
        val b = BlockResistance()
        b.add(0, "hv_current", 30.0)
        for (k in 1..10) b.add(5_000, "hv_block_v_%02d".format(k), 15.0)
        b.add(9_000, "hv_current", -30.0)
        repeat(40) { i -> feed(b, 20_000L + i * 1_000, amps = if (i % 2 == 0) -30.0 else 30.0) }
        assertEquals(40, b.result()!!.pairs)
    }

    @Test
    fun `the drive of 2026-12-11 shows block 3 above the others`() {
        // Offline fit of the same log: block 3 +6.7 mΩ, every other block within ±3 mΩ.
        val stats = TripStats()
        carFixtureReadings("car_20261211_000219").forEach { stats.add(it.timestampMs, it.signalId, it.value) }
        val r = checkNotNull(stats.summary().hvBlocks)
        assertTrue(r.pairs > 300, "${r.pairs} pairs")
        assertEquals(2, r.resistanceMOhm.indices.maxBy { r.resistanceMOhm[it] }, "$r")
        assertEquals(6.7, r.resistanceMOhm[2], 1.5)
        assertTrue(r.resistanceMOhm.filterIndexed { i, _ -> i != 2 }.all { abs(it) < 3.5 }, "$r")
        assertTrue(r.spreadRestV!! in 0.1..0.4, "${r.spreadRestV}")
    }

    private fun trip(block3: Double) = List(10) { if (it == 2) block3 else 0.0 }

    @Test
    fun `a steadily higher block is not an alert, a rising one is, once`() {
        val s = HealthSettings()
        val steady = List(10) { trip(6.7 + (it % 2) * 0.4) }
        assertTrue(BlockTrend.check(steady, s, 0).isEmpty())

        val rising = steady.take(6) + listOf(trip(10.5), trip(11.0), trip(11.4))
        val alerts = BlockTrend.check(rising, s, 0)
        assertEquals(listOf(Rules.HV_BLOCK_RESISTANCE), alerts.map { it.ruleId })
        assertEquals("hv_block_v_03", alerts.single().signalId)
        // Next trip still high: already reported.
        assertTrue(BlockTrend.check(rising + listOf(trip(11.6)), s, 0).isEmpty())
    }

    @Test
    fun `one odd trip is not a rise`() {
        val s = HealthSettings()
        val trips = List(8) { trip(6.7) } + listOf(trip(6.5), trip(14.0), trip(6.9))
        assertTrue(BlockTrend.check(trips, s, 0).isEmpty())
    }
}
