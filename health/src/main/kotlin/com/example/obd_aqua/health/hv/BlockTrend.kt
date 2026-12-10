package com.example.obd_aqua.health.hv

import com.example.obd_aqua.health.HealthSettings
import com.example.obd_aqua.health.alerts.AlertDraft
import com.example.obd_aqua.health.alerts.AlertLevel
import com.example.obd_aqua.health.alerts.Rules
import com.example.obd_aqua.health.baseline.RunningStats
import java.util.Locale
import kotlin.math.max

/**
 * Layer 4 for the HV blocks: a Watch alert when a block's resistance (relative to the pack, one figure
 * per car trip from [BlockResistance]) keeps rising. Unlike the other trends, one odd trip is not
 * enough: the average of the last [HealthSettings.hvBlockRecentTrips] trips must be above the earlier
 * trips' average by more than [HealthSettings.hvBlockRiseMOhm] (or 2 σ of the earlier trips, if
 * larger), and every one of those recent trips must be above the earlier average.
 */
object BlockTrend {

    data class Rise(val block: Int, val recentMOhm: Double, val earlierMOhm: Double, val earlierSd: Double, val earlierTrips: Int)

    /** [trips]: per car trip, oldest first, the 10 block resistances (mΩ, null when not measured). */
    fun rises(trips: List<List<Double>?>, s: HealthSettings): List<Rise> {
        val measured = trips.filterNotNull()
        val recentN = s.hvBlockRecentTrips
        if (measured.size < recentN + s.trendMinTrips) return emptyList()
        val recent = measured.takeLast(recentN)
        val earlier = measured.dropLast(recentN)
        return (0 until BlockResistance.BLOCKS).mapNotNull { k ->
            val st = earlier.fold(RunningStats()) { acc, t -> acc.add(t[k]) }
            val recentMean = recent.map { it[k] }.average()
            val limit = max(s.hvBlockRiseMOhm, 2 * st.stdDev)
            if (recentMean - st.mean > limit && recent.all { it[k] > st.mean }) {
                Rise(k + 1, recentMean, st.mean, st.stdDev, earlier.size)
            } else {
                null
            }
        }
    }

    /**
     * Alerts for blocks that rise with the latest trip but didn't before it, so a block that stays high
     * is reported once, not after every trip.
     */
    fun check(trips: List<List<Double>?>, s: HealthSettings, t: Long): List<AlertDraft> {
        val before = rises(trips.dropLast(1), s).mapTo(HashSet()) { it.block }
        return rises(trips, s).filter { it.block !in before }.map { r ->
            fun fmt(v: Double) = String.format(Locale.US, "%+.1f", v)
            AlertDraft(
                t, AlertLevel.WATCH, Rules.HV_BLOCK_RESISTANCE,
                "HV block ${r.block} resistance is rising: ${fmt(r.recentMOhm)} mΩ against the pack over the last " +
                    "${s.hvBlockRecentTrips} trips, usual ${fmt(r.earlierMOhm)} mΩ over ${r.earlierTrips} trips before. " +
                    "Higher resistance is how a NiMH block usually starts to age; keep an eye on it.",
                signalId = "hv_block_v_%02d".format(r.block),
                expectedHigh = r.earlierMOhm + max(s.hvBlockRiseMOhm, 2 * r.earlierSd),
                actual = r.recentMOhm,
            )
        }
    }
}
