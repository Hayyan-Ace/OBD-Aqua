package com.example.obd_aqua.health.trend

import com.example.obd_aqua.health.HealthSettings
import com.example.obd_aqua.health.alerts.AlertDraft
import com.example.obd_aqua.health.alerts.AlertLevel
import com.example.obd_aqua.health.alerts.Rules
import com.example.obd_aqua.health.baseline.RunningStats
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * Layer 4: one figure per field per finished car trip, compared with the same field's own history.
 * A Watch alert fires when the latest trip is more than [HealthSettings.trendZ] standard deviations
 * from at least [HealthSettings.trendMinTrips] earlier trips.
 */
object Trends {

    data class Field(val id: String, val name: String, val unit: String, val minSd: Double, val decimals: Int = 1)

    const val LTFT_WARM = "ltft_warm_avg"
    const val IDLE_RPM_SD = "idle_rpm_sd"
    const val AUX_12V_REST = "aux_12v_rest"
    const val HV_SPREAD_REST = "hv_block_spread_rest"
    fun misfire(cyl: Int) = "misfire_ewma_cyl$cyl"

    val FIELDS = listOf(
        Field(LTFT_WARM, "Warm long-term fuel trim", "%", minSd = 0.8),
        Field(IDLE_RPM_SD, "Idle RPM unevenness", "rpm", minSd = 10.0, decimals = 0),
        Field(AUX_12V_REST, "12 V before READY", "V", minSd = 0.1, decimals = 2),
        Field(HV_SPREAD_REST, "HV block spread at rest", "V", minSd = 0.02, decimals = 2),
    ) + (1..4).map { Field(misfire(it), "Cylinder $it misfires (10-cycle average)", "", minSd = 1.0, decimals = 0) }

    data class Stats(val field: Field, val mean: Double, val sd: Double, val trips: Int)

    fun stats(field: Field, history: List<Map<String, Double>>): Stats? {
        val values = history.mapNotNull { it[field.id] }
        if (values.isEmpty()) return null
        val r = values.fold(RunningStats()) { acc, x -> acc.add(x) }
        return Stats(field, r.mean, max(r.stdDev, field.minSd), values.size)
    }

    /** [latest]: the trip that just ended. [history]: earlier car trips, oldest first. */
    fun check(latest: Map<String, Double>, history: List<Map<String, Double>>, s: HealthSettings, t: Long): List<AlertDraft> =
        FIELDS.mapNotNull { f ->
            val x = latest[f.id] ?: return@mapNotNull null
            val st = stats(f, history)?.takeIf { it.trips >= s.trendMinTrips } ?: return@mapNotNull null
            val z = (x - st.mean) / st.sd
            if (abs(z) <= s.trendZ) return@mapNotNull null
            fun fmt(v: Double) = String.format(Locale.US, "%.${f.decimals}f", v)
            AlertDraft(
                t, AlertLevel.WATCH, Rules.TREND,
                "${f.name} ${fmt(x)} ${f.unit} this trip, usual ${fmt(st.mean)} ± ${fmt(st.sd)} ${f.unit} over the last ${st.trips} trips.".replace("  ", " "),
                signalId = f.id, expectedLow = st.mean - s.trendZ * st.sd, expectedHigh = st.mean + s.trendZ * st.sd, actual = x,
            )
        }
}
