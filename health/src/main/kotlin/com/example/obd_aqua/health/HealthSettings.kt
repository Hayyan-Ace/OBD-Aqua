package com.example.obd_aqua.health

import kotlinx.serialization.Serializable

/**
 * Every threshold the health engine uses, with the spec's defaults. Stored as JSON in the app's
 * settings; a field missing from stored JSON takes its default, so new fields need no migration.
 * Sources for the defaults are in `health/reference.json` and the M6 doc.
 */
@Serializable
data class HealthSettings(
    // Layer 1: hard rules
    val coolantOverheatC: Double = 105.0,
    val coolantOverheatHoldS: Double = 10.0,
    /** Toyota: the thermostat opens at 80–84 °C. Still below this after the engine-on time: Watch. */
    val slowWarmupBelowC: Double = 70.0,
    val slowWarmupAfterEngineMin: Double = 15.0,
    val aux12vMinReadyOffV: Double = 12.0,
    val aux12vMinReadyOnV: Double = 13.0,
    val aux12vHoldS: Double = 30.0,
    /** Toyota's normal window for STFT + LTFT, warm, is +33 / −30 %; warn before the ECU sets a code. */
    val fuelTrimTotalHighPct: Double = 25.0,
    val fuelTrimTotalLowPct: Double = -22.0,
    val fuelTrimWarmAboveC: Double = 75.0,
    val fuelTrimHoldS: Double = 60.0,
    /** Toyota's catalyst monitor runs below 800 °C; sustained heat above this points at misfire or rich running. */
    val catalystHighC: Double = 900.0,
    val catalystHoldS: Double = 30.0,
    val misfireRisePerTrip: Int = 5,
    val misfireShareOfTotal: Double = 0.6,
    /** The share rule needs at least this many misfires in total, or one stray misfire would trip it. */
    val misfireShareMinTotal: Int = 10,
    val hvBlockSpreadRestV: Double = 0.6,
    val hvBlockSpreadLoadV: Double = 1.2,
    /** Below this HV current (either direction) the pack counts as at rest. */
    val hvRestCurrentA: Double = 5.0,
    val hvBatteryMaxC: Double = 50.0,
    val hvBatterySpreadC: Double = 8.0,
    val hvHoldS: Double = 10.0,

    // Layer 2: learned baselines
    /** Samples before a bin counts as learned and is used for scoring. */
    val binFreezeSamples: Int = 200,
    /** EWMA weight for each new sample once a bin is learned (slow, so wear shows as drift). */
    val frozenAlpha: Double = 0.002,
    val anomalyZ: Double = 4.0,
    /** An anomaly run ends when |z| falls below this (hysteresis). */
    val anomalyClearZ: Double = 2.5,
    val anomalyHoldS: Double = 10.0,
    val anomalyMinSamples: Int = 2,
    /** |z| at or above this raises Warning instead of Watch. */
    val anomalyWarningZ: Double = 8.0,
    val anomalyCooldownMin: Double = 30.0,
    val learningDrives: Int = 10,
    val learningEngineHours: Double = 5.0,

    // Layer 4: trends
    val trendZ: Double = 2.0,
    val trendMinTrips: Int = 5,
    /** HV block resistance trend: rise (mΩ against the pack) over the last [hvBlockRecentTrips] trips that alerts. */
    val hvBlockRiseMOhm: Double = 3.0,
    val hvBlockRecentTrips: Int = 3,
)
