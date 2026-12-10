package com.example.obd_aqua.health

import com.example.obd_aqua.health.alerts.AlertDraft
import com.example.obd_aqua.health.baseline.AnomalyDetector
import com.example.obd_aqua.health.baseline.BaselineModel
import com.example.obd_aqua.health.baseline.BaselineSignals
import com.example.obd_aqua.health.baseline.OperatingBin
import com.example.obd_aqua.health.rules.HardRules
import com.example.obd_aqua.obd.catalog.SignalCatalog
import com.example.obd_aqua.obd.diag.MisfireCounts
import com.example.obd_aqua.obd.dtc.DtcType
import com.example.obd_aqua.obd.poll.Reading

/**
 * The health engine for one app process: Layer 1 rules, Layer 2 baselines and anomaly scoring on
 * decoded readings. Pure Kotlin; the app feeds it readings, codes and Mode 06 reads, saves the
 * alerts it returns and the bins it changed.
 *
 * Rules that guard the baselines (spec rules 4 and 5):
 * - only `verified` signals (and values derived from verified signals) are used at all;
 * - learning only when the caller says so (car trips, never demo or replay data);
 * - only readings with the engine running, in the catalog's range, not engine-gated;
 * - no anomaly alerts until [learningComplete].
 */
class HealthEngine(
    var settings: HealthSettings,
    private val catalog: SignalCatalog,
    describeCode: (String) -> String? = { null },
) {
    val live = LiveValues()
    private var rules = HardRules(settings, describeCode)
    val baselines = BaselineModel(settings)
    private var detector = AnomalyDetector(settings)
    private val describe = describeCode

    /** The learning period is over (enough car drives or engine hours since baselines started). */
    var learningComplete = false

    fun updateSettings(new: HealthSettings) {
        settings = new
        rules = HardRules(new, describe)
        detector = AnomalyDetector(new)
    }

    fun startTrip(previousMisfireCylinders: Set<Int> = emptySet()) {
        live.clear()
        rules.startTrip(previousMisfireCylinders)
        detector.reset()
    }

    val misfireCylindersThisTrip: Set<Int> get() = rules.misfireCylinders

    fun trusted(signalId: String): Boolean {
        catalog[signalId]?.let { return it.verified }
        val derived = BaselineSignals[signalId] ?: return false
        return derived.from.isNotEmpty() && derived.from.all { catalog[it]?.verified == true }
    }

    /**
     * [learn]: these readings may feed baselines (car data). [score]: compare with baselines (car or
     * a replay of a car log; never invented demo values).
     */
    fun onReadings(batch: List<Reading>, learn: Boolean, score: Boolean): List<AlertDraft> {
        val out = mutableListOf<AlertDraft>()
        for (r in batch.sortedBy { it.timestampMs }) {
            if (!trusted(r.signalId) || !r.inRange) continue
            val t = r.timestampMs
            live.put(r.signalId, r.value, t)
            out += rules.onReading(r.signalId, r.value, t, live)
            if (r.engineGated || r.engineRunning != true) continue
            val bin = OperatingBin.of(live, t) ?: continue
            for ((id, x) in BaselineSignals.derive(r.signalId, r.value, t, live)) {
                if (!trusted(id)) continue
                if (score && learningComplete) {
                    baselines.score(id, bin, x)?.let { sc -> detector.onScore(id, t, x, bin, sc)?.let { out += it } }
                }
                if (learn) baselines.learn(id, bin, x, t)
            }
        }
        return out
    }

    fun onNewCodes(type: DtcType, codes: Collection<String>, milOn: Boolean?, t: Long) = rules.onNewCodes(type, codes, milOn, t)

    fun onMisfires(counts: List<MisfireCounts>, t: Long) = rules.onMisfires(counts, t)

    /**
     * The values of [signalId] in [binKey] that a stored trip's samples produce, for "This is
     * normal". Samples are `(timeMs, signalId, value)`, in any order.
     */
    fun windowValues(samples: List<Triple<Long, String, Double>>, signalId: String, binKey: String): List<Double> {
        val l = LiveValues()
        val out = mutableListOf<Double>()
        for ((t, id, v) in samples.sortedBy { it.first }) {
            l.put(id, v, t)
            if (OperatingBin.of(l, t) != binKey) continue
            BaselineSignals.derive(id, v, t, l).filter { it.first == signalId }.forEach { out += it.second }
        }
        return out
    }
}
