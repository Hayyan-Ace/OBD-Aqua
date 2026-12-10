package com.example.obd_aqua.health

/** The latest value of each signal and when it was read, on the session clock. */
class LiveValues {
    data class Value(val value: Double, val timeMs: Long)

    private val latest = HashMap<String, Value>()

    fun put(signalId: String, value: Double, timeMs: Long) {
        latest[signalId] = Value(value, timeMs)
    }

    /** The value if it was read no more than [maxAgeMs] before [nowMs]. */
    fun get(signalId: String, nowMs: Long, maxAgeMs: Long = FRESH_MS): Double? =
        latest[signalId]?.takeIf { nowMs - it.timeMs <= maxAgeMs }?.value

    fun withPrefix(prefix: String, nowMs: Long, maxAgeMs: Long = FRESH_MS): Map<String, Double> =
        latest.filter { (id, v) -> id.startsWith(prefix) && nowMs - v.timeMs <= maxAgeMs }.mapValues { it.value.value }

    fun engineRunning(nowMs: Long): Boolean? = get("rpm", nowMs)?.let { it > 0 }

    fun clear() = latest.clear()

    companion object {
        const val FRESH_MS = 5_000L
    }
}

/**
 * True once [condition] has held for [holdMs] across at least [minSamples] samples. A sample more
 * than [maxGapMs] after the previous one starts over, so a dropout can't fake a long hold.
 */
class Hold(private val holdMs: Long, private val minSamples: Int = 2, private val maxGapMs: Long = 15_000) {
    private var sinceMs: Long? = null
    private var lastMs: Long? = null
    private var samples = 0

    fun update(condition: Boolean, timeMs: Long): Boolean {
        val last = lastMs
        lastMs = timeMs
        if (!condition || (last != null && timeMs - last > maxGapMs)) {
            sinceMs = if (condition) timeMs else null
            samples = if (condition) 1 else 0
            return false
        }
        if (sinceMs == null) sinceMs = timeMs
        samples++
        return samples >= minSamples && timeMs - sinceMs!! >= holdMs
    }

    val startMs: Long? get() = sinceMs

    fun reset() {
        sinceMs = null
        lastMs = null
        samples = 0
    }
}
