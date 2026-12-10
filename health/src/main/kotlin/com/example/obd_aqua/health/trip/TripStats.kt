package com.example.obd_aqua.health.trip

import com.example.obd_aqua.health.baseline.RunningStats
import com.example.obd_aqua.health.hv.BlockResistance

/**
 * Trip figures built from decoded values in time order: live readings as they arrive, or a trip's
 * stored samples afterwards (the same answer either way).
 *
 * - Distance integrates vehicle speed between consecutive readings (trapezoid). A gap longer than
 *   [maxGapMs] is a dropout and adds nothing.
 * - Engine state comes from RPM (> 0 = running). EV share is the share of the distance driven with
 *   the engine known to be stopped, out of the distance where its state was known.
 * - Fuel is an **estimate** from mass air flow at a stoichiometric 14.7:1 and 745 g/L petrol.
 * - [Summary.ltftWarmAvg]: long-term fuel trim with the engine running and coolant at least 70 °C.
 * - [Summary.idleRpmStdDev]: RPM spread with the engine running and the car stopped (10+ readings).
 */
class TripStats(private val maxGapMs: Long = MAX_GAP_MS) {

    data class Summary(
        val distanceKm: Double,
        val engineOnS: Double,
        val evShare: Double?,
        val fuelL: Double?,
        val avgConsumptionLPer100Km: Double?,
        val maxSpeedKmh: Double?,
        val ltftWarmAvg: Double?,
        val idleRpmStdDev: Double?,
        val maxCoolantC: Double?,
        /**
         * The first 12 V reading, if the trip began before READY (below [READY_ON_V], so the DC-DC
         * converter wasn't charging yet): the auxiliary battery's own voltage. Null when the trip
         * started with the car already READY, which is the usual case.
         */
        val aux12vRestV: Double? = null,
        /** HV block resistance and rest offsets for this trip; null without enough charge and discharge. */
        val hvBlocks: BlockResistance.Result? = null,
    )

    private var distanceKm = 0.0
    private var evKm = 0.0
    private var knownStateKm = 0.0
    private var engineOnMs = 0L
    private var fuelGrams = 0.0
    private var sawMaf = false
    private var maxSpeed: Double? = null
    private var maxCoolant: Double? = null
    private var ltft = RunningStats()
    private var idleRpm = RunningStats()
    private val hvBlocks = BlockResistance()

    private var lastSpeed: Pair<Long, Double>? = null
    private var lastRpm: Pair<Long, Double>? = null
    private var lastMaf: Pair<Long, Double>? = null
    private var coolant: Double? = null
    private var firstVoltage: Double? = null
    private var sawReady = false

    private val engineRunning: Boolean? get() = lastRpm?.let { it.second > 0 }

    fun add(timeMs: Long, signalId: String, value: Double) {
        hvBlocks.add(timeMs, signalId, value)
        if ((signalId == SPEED || signalId == RPM) && value > 0) sawReady = true
        when (signalId) {
            SPEED -> {
                lastSpeed?.let { (t, v) ->
                    val dt = timeMs - t
                    if (dt in 1..maxGapMs) {
                        val km = (v + value) / 2 * dt / 3_600_000.0
                        distanceKm += km
                        engineRunning?.let { running ->
                            knownStateKm += km
                            if (!running) evKm += km
                        }
                    }
                }
                lastSpeed = timeMs to value
                maxSpeed = maxOf(maxSpeed ?: value, value)
            }
            RPM -> {
                lastRpm?.let { (t, v) ->
                    val dt = timeMs - t
                    if (v > 0 && dt in 1..maxGapMs) engineOnMs += dt
                }
                lastRpm = timeMs to value
                if (value <= 0) lastMaf = null
                if (value > 0 && lastSpeed?.second == 0.0) idleRpm = idleRpm.add(value)
            }
            MAF -> {
                sawMaf = true
                if (engineRunning == true) {
                    lastMaf?.let { (t, v) ->
                        val dt = timeMs - t
                        if (dt in 1..maxGapMs) fuelGrams += (v + value) / 2 * dt / 1000.0 / STOICHIOMETRIC
                    }
                    lastMaf = timeMs to value
                }
            }
            COOLANT -> {
                coolant = value
                maxCoolant = maxOf(maxCoolant ?: value, value)
            }
            VOLTAGE -> if (firstVoltage == null) firstVoltage = if (!sawReady) value else Double.NaN
            LTFT -> if (engineRunning == true && (coolant ?: 0.0) >= WARM_COOLANT_C) ltft = ltft.add(value)
        }
    }

    /** The HV block fit so far (null until there is enough charge and discharge). */
    fun hvBlocks(): BlockResistance.Result? = hvBlocks.result()

    fun summary(): Summary {
        val fuelL = if (sawMaf) fuelGrams / PETROL_G_PER_L else null
        return Summary(
            distanceKm = distanceKm,
            engineOnS = engineOnMs / 1000.0,
            evShare = if (knownStateKm >= MIN_KM_FOR_SHARE) evKm / knownStateKm else null,
            fuelL = fuelL,
            avgConsumptionLPer100Km = if (fuelL != null && distanceKm >= MIN_KM_FOR_CONSUMPTION) fuelL / distanceKm * 100 else null,
            maxSpeedKmh = maxSpeed,
            ltftWarmAvg = if (ltft.n > 0) ltft.mean else null,
            idleRpmStdDev = if (idleRpm.n >= MIN_IDLE_READINGS) idleRpm.stdDev else null,
            maxCoolantC = maxCoolant,
            aux12vRestV = firstVoltage?.takeIf { !it.isNaN() && it < READY_ON_V },
            hvBlocks = hvBlocks.result(),
        )
    }

    companion object {
        const val MAX_GAP_MS = 5_000L
        const val STOICHIOMETRIC = 14.7
        const val PETROL_G_PER_L = 745.0
        const val WARM_COOLANT_C = 70.0
        const val MIN_KM_FOR_SHARE = 0.1
        const val MIN_KM_FOR_CONSUMPTION = 0.5
        const val MIN_IDLE_READINGS = 10

        const val SPEED = "speed"
        const val RPM = "rpm"
        const val MAF = "maf"
        const val COOLANT = "coolant_temp"
        const val LTFT = "ltft_b1"
        const val VOLTAGE = "module_voltage"
        /** At or above this the DC-DC converter is charging, so the battery's own voltage is hidden. */
        const val READY_ON_V = 13.0
    }
}
