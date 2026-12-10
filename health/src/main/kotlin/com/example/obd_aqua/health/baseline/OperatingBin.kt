package com.example.obd_aqua.health.baseline

import com.example.obd_aqua.health.LiveValues

/**
 * The operating state a sample was taken in, so it is compared only with samples from the same
 * state: engine state (idle, driving), coolant (cold, warm), RPM in 500 rpm steps, load in 20 %
 * steps, and speed band while driving. Key format: `idle|warm|r1000|l20` or `drive|warm|r1500|l40|s40`.
 *
 * Null while the engine is stopped or a binning signal is missing or stale: no baseline then.
 */
object OperatingBin {
    const val WARM_C = 75.0
    const val IDLE_BELOW_KMH = 3.0

    fun of(live: LiveValues, nowMs: Long): String? {
        val rpm = live.get("rpm", nowMs) ?: return null
        if (rpm <= 0) return null
        val speed = live.get("speed", nowMs) ?: return null
        val load = live.get("engine_load", nowMs) ?: return null
        val coolant = live.get("coolant_temp", nowMs, COOLANT_FRESH_MS) ?: return null
        return key(rpm, speed, load, coolant)
    }

    fun key(rpm: Double, speed: Double, load: Double, coolant: Double): String {
        val state = if (speed < IDLE_BELOW_KMH) "idle" else "drive"
        val temp = if (coolant < WARM_C) "cold" else "warm"
        val r = (rpm / 500).toInt().coerceAtMost(12) * 500
        val l = (load / 20).toInt().coerceIn(0, 4) * 20
        val base = "$state|$temp|r$r|l$l"
        if (state == "idle") return base
        val s = when {
            speed < 40 -> 0
            speed < 80 -> 40
            else -> 80
        }
        return "$base|s$s"
    }

    /** `drive|warm|r1500|l40|s40` → "driving, warm, 1500–2000 rpm, load 40–60 %, 40–80 km/h". */
    fun describe(key: String): String {
        val parts = key.split('|')
        return parts.mapNotNull { p ->
            when {
                p == "idle" -> "standing, engine on"
                p == "drive" -> "driving"
                p == "warm" || p == "cold" -> p
                p.startsWith("r") -> p.drop(1).toIntOrNull()?.let { "$it–${it + 500} rpm" }
                p.startsWith("l") -> p.drop(1).toIntOrNull()?.let { if (it >= 80) "load 80 %+" else "load $it–${it + 20} %" }
                p.startsWith("s") -> p.drop(1).toIntOrNull()?.let { if (it >= 80) "80 km/h+" else "$it–${it + 40} km/h" }
                else -> null
            }
        }.joinToString(", ")
    }

    private const val COOLANT_FRESH_MS = 20_000L
}

/**
 * A signal that gets a learned baseline. [minSd] keeps a very steady bin from making tiny changes
 * look like anomalies (e.g. long-term trim moves in 0.78 % steps). Derived signals are computed
 * from catalog signals ([BaselineSignals.derive]).
 */
data class BaselineSignal(
    val id: String,
    val name: String,
    val unit: String,
    val minSd: Double,
    val decimals: Int = 1,
    /** Catalog signals this one is computed from; empty for a catalog signal itself. */
    val from: List<String> = emptyList(),
)

object BaselineSignals {
    const val MAF_PER_REV = "maf_per_rev"

    /**
     * From the spec's "baseline first" list, the ones the standard PIDs give. Idle RPM spread and the
     * coolant warm-up are per trip (Layer 4). The HV block spread and internal-resistance proxy join
     * when the M4 hybrid signals are verified.
     */
    val ALL = listOf(
        BaselineSignal("stft_b1", "Short-term fuel trim", "%", minSd = 2.0),
        BaselineSignal("ltft_b1", "Long-term fuel trim", "%", minSd = 1.0),
        BaselineSignal("timing_advance", "Ignition timing", "°", minSd = 2.0),
        BaselineSignal("catalyst_temp_b1s1", "Catalyst temperature", "°C", minSd = 20.0, decimals = 0),
        BaselineSignal(MAF_PER_REV, "Air per engine revolution", "g/rev", minSd = 0.01, decimals = 3, from = listOf("maf", "rpm")),
    )

    private val byId = ALL.associateBy { it.id }

    operator fun get(id: String): BaselineSignal? = byId[id]

    /** Baseline values that the new reading of [signalId] produces, given the other live values. */
    fun derive(signalId: String, value: Double, nowMs: Long, live: LiveValues): List<Pair<String, Double>> {
        val out = mutableListOf<Pair<String, Double>>()
        if (signalId in byId) out += signalId to value
        if (signalId == "maf") {
            val rpm = live.get("rpm", nowMs, PAIR_MS)
            if (rpm != null && rpm >= 500) out += MAF_PER_REV to value / (rpm / 60.0)
        }
        return out
    }

    /** Readings closer together than this count as taken at the same moment. */
    private const val PAIR_MS = 1_500L
}
