package com.example.obd_aqua.health.baseline

import kotlin.math.sqrt

/**
 * Welford running mean and variance for one signal in one operating-state bin.
 * [n], [mean] and [m2] are exactly what the BaselineBin table stores, so a bin can be
 * saved and restored without losing precision.
 */
data class RunningStats(val n: Long = 0, val mean: Double = 0.0, val m2: Double = 0.0) {

    /** Sample variance (n - 1 in the denominator); 0 until there are two values. */
    val variance: Double get() = if (n < 2) 0.0 else m2 / (n - 1)

    val stdDev: Double get() = sqrt(variance)

    fun add(x: Double): RunningStats {
        val count = n + 1
        val delta = x - mean
        val newMean = mean + delta / count
        return RunningStats(count, newMean, m2 + delta * (x - newMean))
    }

    /** Combines two bins (Chan et al. parallel form), e.g. when folding a window back into a baseline. */
    fun merge(other: RunningStats): RunningStats {
        if (other.n == 0L) return this
        if (n == 0L) return other
        val count = n + other.n
        val delta = other.mean - mean
        val newMean = mean + delta * other.n / count
        val newM2 = m2 + other.m2 + delta * delta * n.toDouble() * other.n / count
        return RunningStats(count, newMean, newM2)
    }

    /**
     * Exponentially weighted update for a learned bin: the mean and variance follow slow change
     * (wear) with weight [alpha] per sample; [n] stays as it was when the bin was learned.
     */
    fun ewma(x: Double, alpha: Double): RunningStats {
        val delta = x - mean
        val newMean = mean + alpha * delta
        val newVar = (1 - alpha) * (variance + alpha * delta * delta)
        return RunningStats(n, newMean, newVar * (n - 1).coerceAtLeast(1))
    }

    /** Distance of [x] from the mean in standard deviations, or null while the bin has no spread yet. */
    fun zScore(x: Double): Double? {
        val sd = stdDev
        return if (n < 2 || sd == 0.0) null else (x - mean) / sd
    }
}
