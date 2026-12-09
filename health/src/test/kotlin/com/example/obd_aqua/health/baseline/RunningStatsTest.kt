package com.example.obd_aqua.health.baseline

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import kotlin.random.Random

class RunningStatsTest {

    private fun naive(values: List<Double>): Pair<Double, Double> {
        val mean = values.average()
        val variance = values.sumOf { (it - mean) * (it - mean) } / (values.size - 1)
        return mean to variance
    }

    @Test
    fun `matches the two-pass mean and variance`() {
        val values = List(1_000) { Random(42 + it).nextDouble(-20.0, 20.0) }
        val stats = values.fold(RunningStats()) { acc, x -> acc.add(x) }
        val (mean, variance) = naive(values)
        assertEquals(1_000, stats.n)
        assertEquals(mean, stats.mean, 1e-9)
        assertEquals(variance, stats.variance, 1e-9)
    }

    @Test
    fun `stays precise with a large offset`() {
        // Idle RPM-like values: large mean, small spread. Naive sum-of-squares loses this.
        val values = List(10_000) { 1_000_000_000.0 + (it % 7) }
        val stats = values.fold(RunningStats()) { acc, x -> acc.add(x) }
        assertEquals(naive(values.map { it - 1_000_000_000.0 }).second, stats.variance, 1e-4)
    }

    @Test
    fun `merge equals adding everything to one bin`() {
        val a = listOf(1.0, 2.0, 3.0, 4.0)
        val b = listOf(10.0, 12.0, 14.0)
        val merged = a.fold(RunningStats()) { s, x -> s.add(x) }.merge(b.fold(RunningStats()) { s, x -> s.add(x) })
        val direct = (a + b).fold(RunningStats()) { s, x -> s.add(x) }
        assertEquals(direct.n, merged.n)
        assertEquals(direct.mean, merged.mean, 1e-12)
        assertEquals(direct.m2, merged.m2, 1e-9)
    }

    @Test
    fun `merging with an empty bin changes nothing`() {
        val s = RunningStats().add(5.0).add(7.0)
        assertEquals(s, s.merge(RunningStats()))
        assertEquals(s, RunningStats().merge(s))
    }

    @Test
    fun `z-score needs spread`() {
        assertNull(RunningStats().add(3.0).zScore(4.0))
        assertNull(RunningStats().add(3.0).add(3.0).zScore(4.0))
        val s = listOf(2.0, 4.0, 4.0, 4.0, 5.0, 5.0, 7.0, 9.0).fold(RunningStats()) { acc, x -> acc.add(x) }
        assertEquals((9.0 - 5.0) / s.stdDev, s.zScore(9.0)!!, 1e-12)
    }
}
