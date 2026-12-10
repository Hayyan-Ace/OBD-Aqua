package com.example.obd_aqua.health.rules

import com.example.obd_aqua.health.HealthSettings
import com.example.obd_aqua.health.Hold
import com.example.obd_aqua.health.LiveValues
import com.example.obd_aqua.health.alerts.AlertDraft
import com.example.obd_aqua.health.alerts.AlertLevel
import com.example.obd_aqua.health.alerts.Rules
import com.example.obd_aqua.obd.diag.MisfireCounts
import com.example.obd_aqua.obd.dtc.DtcType
import java.util.Locale
import kotlin.math.abs

/**
 * Layer 1: fixed rules that apply from the first drive, before anything is learned. Each rule fires
 * at most once per trip (overheat re-arms after the coolant drops 5 °C). Readings of signals that
 * aren't trusted (`verified: false`) are ignored, so a wrong Toyota decode can't raise an alert.
 */
class HardRules(
    private val s: HealthSettings,
    private val describeCode: (String) -> String? = { null },
) {
    private val fired = HashSet<String>()
    private var previousMisfireCylinders: Set<Int> = emptySet()
    private val misfireStart = HashMap<Int, Int>()
    private val _misfireCylinders = HashSet<Int>()
    /** Cylinders the misfire rule flagged this trip; the next trip escalates a repeat to Critical. */
    val misfireCylinders: Set<Int> get() = _misfireCylinders

    private var engineOnMs = 0L
    private var lastRpmMs: Long? = null
    private var lastReadyMs: Long? = null

    private val overheat = Hold(sec(s.coolantOverheatHoldS))
    private val lowAny = Hold(sec(s.aux12vHoldS))
    private val lowReady = Hold(sec(s.aux12vHoldS))
    private val trimHigh = Hold(sec(s.fuelTrimHoldS))
    private val trimLow = Hold(sec(s.fuelTrimHoldS))
    private val catalyst = Hold(sec(s.catalystHoldS))
    private val blockSpread = Hold(sec(s.hvHoldS))
    private val batteryHot = Hold(sec(s.hvHoldS))
    private val batterySpread = Hold(sec(s.hvHoldS))

    /** Resets everything that is per trip. [previousMisfire]: cylinders flagged on the last car trip. */
    fun startTrip(previousMisfire: Set<Int> = emptySet()) {
        fired.clear()
        previousMisfireCylinders = previousMisfire
        misfireStart.clear()
        _misfireCylinders.clear()
        engineOnMs = 0
        lastRpmMs = null
        lastReadyMs = null
        listOf(overheat, lowAny, lowReady, trimHigh, trimLow, catalyst, blockSpread, batteryHot, batterySpread).forEach { it.reset() }
    }

    /** Engine-on time so far this trip, from the RPM readings. */
    val engineOnMinutes: Double get() = engineOnMs / 60_000.0

    /** Call after [live] holds [signalId]'s new value. */
    fun onReading(signalId: String, value: Double, t: Long, live: LiveValues): List<AlertDraft> {
        val out = mutableListOf<AlertDraft>()
        when (signalId) {
            "rpm" -> {
                val last = lastRpmMs
                if (value > 0 && last != null) engineOnMs += (t - last).coerceIn(0, MAX_STEP_MS)
                lastRpmMs = t
                if (value > 0) lastReadyMs = t
                slowWarmup(t, live)?.let { out += it }
            }
            "speed" -> if (value > 0) lastReadyMs = t
            "coolant_temp" -> {
                coolant(value, t)?.let { out += it }
                slowWarmup(t, live)?.let { out += it }
            }
            "module_voltage" -> out += aux12v(value, t)
            "stft_b1", "ltft_b1" -> fuelTrim(t, live)?.let { out += it }
            "catalyst_temp_b1s1" -> if (catalyst.update(value > s.catalystHighC, t)) once(Rules.CATALYST_HOT) {
                AlertDraft(
                    t, AlertLevel.WARNING, Rules.CATALYST_HOT,
                    "Catalyst at ${f0(value)} °C for ${s.catalystHoldS.toInt()} s (usual warm 400–800 °C). Misfires or rich running overheat it.",
                    signalId, expectedHigh = s.catalystHighC, actual = value, windowStartMs = t - Rules.WINDOW_MS, windowEndMs = t,
                )
            }?.let { out += it }
        }
        if (signalId.startsWith(HV_BLOCK_PREFIX) || signalId == HV_CURRENT) hvBlocks(t, live)?.let { out += it }
        if (signalId.startsWith(HV_TEMP_PREFIX)) out += hvTemps(t, live)
        return out
    }

    fun onNewCodes(type: DtcType, codes: Collection<String>, milOn: Boolean?, t: Long): List<AlertDraft> = codes.mapNotNull { code ->
        once("${type.name}:$code") {
            val text = describeCode(code)?.let { ": $it" } ?: ""
            when (type) {
                DtcType.PENDING -> AlertDraft(
                    t, AlertLevel.WARNING, Rules.NEW_PENDING_CODE,
                    "New pending code $code$text. The ECU saw the fault once; it becomes a stored code if it comes back.",
                )
                DtcType.STORED, DtcType.PERMANENT -> AlertDraft(
                    t, if (milOn == true) AlertLevel.CRITICAL else AlertLevel.WARNING,
                    if (type == DtcType.STORED) Rules.NEW_STORED_CODE else Rules.NEW_PERMANENT_CODE,
                    "New ${type.name.lowercase()} code $code$text" + if (milOn == true) " (check-engine light on)." else ".",
                )
            }
        }
    }

    /** Mode 06 misfire counters: a cylinder rising by [HealthSettings.misfireRisePerTrip] this trip, or holding most misfires. */
    fun onMisfires(counts: List<MisfireCounts>, t: Long): List<AlertDraft> {
        val current = counts.mapNotNull { c -> c.currentCycle?.let { c.cylinder to it } }.toMap()
        current.forEach { (cyl, n) -> misfireStart.putIfAbsent(cyl, n) }
        val total = current.values.sum()
        val out = mutableListOf<AlertDraft>()
        for ((cyl, n) in current) {
            val rise = n - (misfireStart[cyl] ?: n)
            val share = if (total > 0) n.toDouble() / total else 0.0
            val reason = when {
                rise >= s.misfireRisePerTrip -> "rose by $rise this trip"
                total >= s.misfireShareMinTotal && share > s.misfireShareOfTotal -> "holds ${kotlin.math.round(share * 100).toInt()} % of all misfires"
                else -> null
            } ?: continue
            once("misfire:$cyl") {
                _misfireCylinders += cyl
                val others = current.filterKeys { it != cyl }.entries.joinToString(", ") { "cyl ${it.key}: ${it.value}" }
                val repeat = cyl in previousMisfireCylinders
                AlertDraft(
                    t, if (repeat) AlertLevel.CRITICAL else AlertLevel.WARNING, Rules.MISFIRE,
                    "Cylinder $cyl: $n misfires this drive cycle ($reason; $others)" + if (repeat) ". Also flagged last trip." else ".",
                    signalId = "misfire_cyl$cyl", actual = n.toDouble(),
                )
            }?.let { out += it }
        }
        return out
    }

    private fun coolant(c: Double, t: Long): AlertDraft? {
        if (c < s.coolantOverheatC - 5) fired.remove(Rules.COOLANT_OVERHEAT)
        if (!overheat.update(c > s.coolantOverheatC, t)) return null
        return once(Rules.COOLANT_OVERHEAT) {
            AlertDraft(
                t, AlertLevel.CRITICAL, Rules.COOLANT_OVERHEAT,
                "Coolant at ${f0(c)} °C for ${s.coolantOverheatHoldS.toInt()} s. Stop when safe and let the engine cool; check the coolant level, fan and water pump.",
                "coolant_temp", expectedHigh = s.coolantOverheatC, actual = c, windowStartMs = t - Rules.WINDOW_MS, windowEndMs = t,
            )
        }
    }

    private fun slowWarmup(t: Long, live: LiveValues): AlertDraft? {
        if (engineOnMinutes < s.slowWarmupAfterEngineMin) return null
        val c = live.get("coolant_temp", t, COOLANT_FRESH_MS) ?: return null
        if (c >= s.slowWarmupBelowC) return null
        return once(Rules.SLOW_WARMUP) {
            AlertDraft(
                t, AlertLevel.WATCH, Rules.SLOW_WARMUP,
                "Coolant only ${f0(c)} °C after ${s.slowWarmupAfterEngineMin.toInt()} min of engine running. The thermostat may be stuck open (Toyota: it opens at 80–84 °C).",
                "coolant_temp", expectedLow = s.slowWarmupBelowC, actual = c, windowStartMs = t - Rules.WINDOW_MS, windowEndMs = t,
            )
        }
    }

    private fun aux12v(v: Double, t: Long): List<AlertDraft> {
        val ready = lastReadyMs?.let { t - it <= READY_WINDOW_MS } == true
        val out = mutableListOf<AlertDraft>()
        if (lowAny.update(v < s.aux12vMinReadyOffV, t)) once("${Rules.AUX_12V_LOW}:any") {
            AlertDraft(
                t, AlertLevel.WARNING, Rules.AUX_12V_LOW,
                "12 V system at ${f1(v)} V. The auxiliary battery is low; the car may not start READY next time.",
                "module_voltage", expectedLow = s.aux12vMinReadyOffV, actual = v, windowStartMs = t - Rules.WINDOW_MS, windowEndMs = t,
            )
        }?.let { out += it }
        if (lowReady.update(ready && v < s.aux12vMinReadyOnV, t)) once("${Rules.AUX_12V_LOW}:ready") {
            AlertDraft(
                t, AlertLevel.WARNING, Rules.AUX_12V_LOW,
                "12 V system at ${f1(v)} V with the car READY (usual 13.5–14.7 V): the DC-DC converter may not be charging.",
                "module_voltage", expectedLow = s.aux12vMinReadyOnV, actual = v, windowStartMs = t - Rules.WINDOW_MS, windowEndMs = t,
            )
        }?.let { out += it }
        return out
    }

    private fun fuelTrim(t: Long, live: LiveValues): AlertDraft? {
        val st = live.get("stft_b1", t)
        val lt = live.get("ltft_b1", t)
        val c = live.get("coolant_temp", t, COOLANT_FRESH_MS)
        val warm = st != null && lt != null && c != null && c > s.fuelTrimWarmAboveC && live.engineRunning(t) == true
        val total = if (warm) st!! + lt!! else 0.0
        val high = trimHigh.update(warm && total > s.fuelTrimTotalHighPct, t)
        val low = trimLow.update(warm && total < s.fuelTrimTotalLowPct, t)
        if (!high && !low) return null
        val lean = high
        return once(Rules.FUEL_TRIM_LIMIT) {
            AlertDraft(
                t, AlertLevel.WATCH, Rules.FUEL_TRIM_LIMIT,
                "Fuel trims at ${sign(total)} % (short ${sign(st!!)}, long ${sign(lt!!)}) for ${s.fuelTrimHoldS.toInt()} s, near Toyota's " +
                    (if (lean) "+33 % limit (P0171, running lean: intake leak, MAF sensor, fuel pressure)." else "−30 % limit (P0172, running rich: injector, purge valve, MAF sensor)."),
                "fuel_trim_total", expectedLow = s.fuelTrimTotalLowPct, expectedHigh = s.fuelTrimTotalHighPct, actual = total,
                windowStartMs = t - Rules.WINDOW_MS, windowEndMs = t,
            )
        }
    }

    private fun hvBlocks(t: Long, live: LiveValues): AlertDraft? {
        val blocks = live.withPrefix(HV_BLOCK_PREFIX, t)
        if (blocks.size < 2) return null
        val spread = blocks.values.max() - blocks.values.min()
        val current = live.get(HV_CURRENT, t)
        val atRest = current != null && abs(current) < s.hvRestCurrentA
        val limit = if (atRest) s.hvBlockSpreadRestV else s.hvBlockSpreadLoadV
        if (!blockSpread.update(spread > limit, t)) return null
        val low = blocks.minBy { it.value }.key.removePrefix(HV_BLOCK_PREFIX)
        return once(Rules.HV_BLOCK_SPREAD) {
            AlertDraft(
                t, AlertLevel.WARNING, Rules.HV_BLOCK_SPREAD,
                "HV battery blocks ${f2(spread)} V apart ${if (atRest) "at rest" else "under load"} (limit ${f2(limit)} V); block $low is lowest. A healthy pack stays within about 0.3 V at rest.",
                "hv_block_spread", expectedHigh = limit, actual = spread, windowStartMs = t - Rules.WINDOW_MS, windowEndMs = t,
            )
        }
    }

    private fun hvTemps(t: Long, live: LiveValues): List<AlertDraft> {
        val temps = live.withPrefix(HV_TEMP_PREFIX, t)
        if (temps.isEmpty()) return emptyList()
        val max = temps.values.max()
        val spread = max - temps.values.min()
        val out = mutableListOf<AlertDraft>()
        if (batteryHot.update(max > s.hvBatteryMaxC, t)) once("${Rules.HV_BATTERY_TEMP}:hot") {
            AlertDraft(
                t, AlertLevel.WARNING, Rules.HV_BATTERY_TEMP,
                "HV battery at ${f0(max)} °C (limit ${f0(s.hvBatteryMaxC)} °C). Check the battery cooling fan and its intake for dust.",
                "hv_battery_temp_max", expectedHigh = s.hvBatteryMaxC, actual = max, windowStartMs = t - Rules.WINDOW_MS, windowEndMs = t,
            )
        }?.let { out += it }
        if (temps.size >= 2 && batterySpread.update(spread > s.hvBatterySpreadC, t)) once("${Rules.HV_BATTERY_TEMP}:spread") {
            AlertDraft(
                t, AlertLevel.WARNING, Rules.HV_BATTERY_TEMP,
                "HV battery sensors ${f0(spread)} °C apart (limit ${f0(s.hvBatterySpreadC)} °C): uneven cooling or a failing sensor.",
                "hv_battery_temp_spread", expectedHigh = s.hvBatterySpreadC, actual = spread, windowStartMs = t - Rules.WINDOW_MS, windowEndMs = t,
            )
        }?.let { out += it }
        return out
    }

    private inline fun once(key: String, make: () -> AlertDraft): AlertDraft? = if (fired.add(key)) make() else null

    companion object {
        const val HV_BLOCK_PREFIX = "hv_block_v_"
        const val HV_TEMP_PREFIX = "hv_battery_temp_"
        const val HV_CURRENT = "hv_current"
        /** The engine running or the car moving within this time counts as READY on. */
        const val READY_WINDOW_MS = 60_000L
        /** Coolant is polled less often than the fast signals. */
        const val COOLANT_FRESH_MS = 20_000L
        private const val MAX_STEP_MS = 5_000L

        private fun sec(s: Double) = (s * 1000).toLong()
        private fun f0(x: Double) = String.format(Locale.US, "%.0f", x)
        private fun f1(x: Double) = String.format(Locale.US, "%.1f", x)
        private fun f2(x: Double) = String.format(Locale.US, "%.2f", x)
        private fun sign(x: Double) = String.format(Locale.US, "%+.1f", x)
    }
}
