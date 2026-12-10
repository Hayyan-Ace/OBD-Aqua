package com.example.obd_aqua.health.baseline

import com.example.obd_aqua.health.HealthSettings
import com.example.obd_aqua.health.alerts.AlertDraft
import com.example.obd_aqua.health.alerts.AlertLevel
import com.example.obd_aqua.health.alerts.Rules
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sign

/**
 * Turns z-scores into anomaly alerts: |z| above [HealthSettings.anomalyZ] for at least
 * [HealthSettings.anomalyHoldS] across [HealthSettings.anomalyMinSamples] samples, in one direction.
 * The run continues while |z| stays above [HealthSettings.anomalyClearZ] (hysteresis), and a signal
 * that alerted stays quiet for [HealthSettings.anomalyCooldownMin].
 */
class AnomalyDetector(private val s: HealthSettings) {

    private class Run(val startMs: Long, val sign: Double, val binKey: String) {
        var lastMs = startMs
        var samples = 0
        var peakZ = 0.0
        var peakValue = 0.0
        var mean = 0.0
        var sd = 0.0
        var alerted = false
    }

    private val runs = HashMap<String, Run>()
    private val quietUntil = HashMap<String, Long>()

    fun reset() {
        runs.clear()
    }

    fun onScore(signalId: String, t: Long, value: Double, binKey: String, score: BaselineModel.Score): AlertDraft? {
        val z = score.z
        var run = runs[signalId]
        if (run != null && (abs(z) < s.anomalyClearZ || sign(z) != run.sign || t - run.lastMs > MAX_GAP_MS)) {
            runs.remove(signalId)
            run = null
        }
        if (run == null) {
            if (abs(z) < s.anomalyZ) return null
            run = Run(t, sign(z), binKey).also { runs[signalId] = it }
        }
        run.lastMs = t
        run.samples++
        if (abs(z) > abs(run.peakZ)) {
            run.peakZ = z
            run.peakValue = value
            run.mean = score.mean
            run.sd = score.sd
        }
        val held = t - run.startMs
        if (run.alerted || run.samples < s.anomalyMinSamples || held < s.anomalyHoldS * 1000) return null
        if (t < (quietUntil[signalId] ?: Long.MIN_VALUE)) return null
        run.alerted = true
        quietUntil[signalId] = t + (s.anomalyCooldownMin * 60_000).toLong()
        val def = BaselineSignals[signalId]
        val name = def?.name ?: signalId
        val unit = def?.unit.orEmpty()
        val d = def?.decimals ?: 1
        fun fmt(x: Double) = String.format(Locale.US, "%.${d}f", x)
        val low = run.mean - s.anomalyZ * run.sd
        val high = run.mean + s.anomalyZ * run.sd
        return AlertDraft(
            timeMs = t,
            level = if (abs(run.peakZ) >= s.anomalyWarningZ) AlertLevel.WARNING else AlertLevel.WATCH,
            ruleId = Rules.BASELINE_ANOMALY,
            message = "$name ${fmt(run.peakValue)} $unit, usual ${fmt(run.mean)} ± ${fmt(run.sd)} $unit when ${OperatingBin.describe(run.binKey)} " +
                "(${String.format(Locale.US, "%+.1f", run.peakZ)} σ, held ${held / 1000} s).",
            signalId = signalId,
            binKey = run.binKey,
            expectedLow = low,
            expectedHigh = high,
            actual = run.peakValue,
            windowStartMs = minOf(run.startMs, t - Rules.WINDOW_MS),
            windowEndMs = t,
        )
    }

    private companion object {
        const val MAX_GAP_MS = 15_000L
    }
}
