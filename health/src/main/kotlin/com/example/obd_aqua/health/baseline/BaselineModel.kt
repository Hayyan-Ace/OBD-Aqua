package com.example.obd_aqua.health.baseline

import com.example.obd_aqua.health.HealthSettings
import kotlin.math.abs
import kotlin.math.max

/**
 * Learned statistics per signal per operating bin. A bin learns with Welford until it has
 * [HealthSettings.binFreezeSamples] samples, then counts as learned ("frozen") and follows slow
 * change by EWMA. A learned bin skips samples more than [OUTLIER_Z] away, so a developing fault
 * isn't absorbed into "normal". Only learned bins score.
 */
class BaselineModel(private val s: HealthSettings) {

    data class Bin(
        val stats: RunningStats,
        val frozen: Boolean,
        /** Widened by "This is normal" so the same behaviour doesn't alert again. */
        val toleranceScale: Double = 1.0,
        val updatedAtMs: Long = 0,
    )

    data class Entry(val signalId: String, val binKey: String, val bin: Bin)

    data class Score(val z: Double, val mean: Double, val sd: Double)

    data class Progress(val signalId: String, val samples: Long, val bins: Int, val learnedBins: Int, val learnedSamples: Long)

    private val bins = HashMap<Pair<String, String>, Bin>()
    private val dirty = HashSet<Pair<String, String>>()

    fun load(entries: List<Entry>) {
        entries.forEach { bins[it.signalId to it.binKey] = it.bin }
    }

    fun clear() {
        bins.clear()
        dirty.clear()
    }

    operator fun get(signalId: String, binKey: String): Bin? = bins[signalId to binKey]

    fun learn(signalId: String, binKey: String, x: Double, t: Long) {
        val key = signalId to binKey
        val bin = bins[key] ?: Bin(RunningStats(), frozen = false)
        val next = if (!bin.frozen) {
            val stats = bin.stats.add(x)
            bin.copy(stats = stats, frozen = stats.n >= s.binFreezeSamples, updatedAtMs = t)
        } else {
            val z = score(signalId, binKey, x)?.z
            if (z != null && abs(z) > OUTLIER_Z) return
            bin.copy(stats = bin.stats.ewma(x, s.frozenAlpha), updatedAtMs = t)
        }
        bins[key] = next
        dirty += key
    }

    /** The z-score of [x] against its learned bin, or null if the bin isn't learned yet. */
    fun score(signalId: String, binKey: String, x: Double): Score? {
        val bin = bins[signalId to binKey] ?: return null
        if (!bin.frozen) return null
        val minSd = BaselineSignals[signalId]?.minSd ?: 0.0
        val sd = max(bin.stats.stdDev, minSd) * bin.toleranceScale
        if (sd <= 0) return null
        return Score((x - bin.stats.mean) / sd, bin.stats.mean, sd)
    }

    /**
     * "This is normal": merges the alert's window into the bin and widens its tolerance by
     * [WIDEN] (at most [MAX_SCALE]).
     */
    fun fold(signalId: String, binKey: String, values: List<Double>, t: Long) {
        val key = signalId to binKey
        val window = values.fold(RunningStats()) { acc, x -> acc.add(x) }
        val bin = bins[key] ?: Bin(RunningStats(), frozen = false)
        bins[key] = bin.copy(
            stats = bin.stats.merge(window),
            toleranceScale = (bin.toleranceScale * WIDEN).coerceAtMost(MAX_SCALE),
            updatedAtMs = t,
        )
        dirty += key
    }

    /** Bins changed since the last call, to save. */
    fun drainDirty(): List<Entry> {
        val out = dirty.mapNotNull { k -> bins[k]?.let { Entry(k.first, k.second, it) } }
        dirty.clear()
        return out
    }

    fun entries(): List<Entry> = bins.map { (k, v) -> Entry(k.first, k.second, v) }

    fun progress(signalId: String): Progress {
        val mine = bins.filterKeys { it.first == signalId }.values
        return Progress(
            signalId,
            samples = mine.sumOf { it.stats.n },
            bins = mine.size,
            learnedBins = mine.count { it.frozen },
            learnedSamples = mine.filter { it.frozen }.sumOf { it.stats.n },
        )
    }

    companion object {
        const val OUTLIER_Z = 3.0
        const val WIDEN = 1.25
        const val MAX_SCALE = 4.0
    }
}
