package com.example.obd_aqua.health.alerts

/**
 * An alert as the engine raises it, before the app stores it. The evidence window is the trip's
 * samples between [windowStartMs] and [windowEndMs].
 */
data class AlertDraft(
    val timeMs: Long,
    val level: AlertLevel,
    val ruleId: String,
    val message: String,
    val signalId: String? = null,
    val binKey: String? = null,
    val expectedLow: Double? = null,
    val expectedHigh: Double? = null,
    val actual: Double? = null,
    val windowStartMs: Long? = null,
    val windowEndMs: Long? = null,
)

/** Rule ids, stored with each alert. */
object Rules {
    const val NEW_STORED_CODE = "new_stored_code"
    const val NEW_PENDING_CODE = "new_pending_code"
    const val NEW_PERMANENT_CODE = "new_permanent_code"
    const val MISFIRE = "misfire"
    const val COOLANT_OVERHEAT = "coolant_overheat"
    const val SLOW_WARMUP = "slow_warmup"
    const val AUX_12V_LOW = "aux_12v_low"
    const val FUEL_TRIM_LIMIT = "fuel_trim_limit"
    const val CATALYST_HOT = "catalyst_hot"
    const val HV_BLOCK_SPREAD = "hv_block_spread"
    const val HV_BLOCK_RESISTANCE = "hv_block_resistance"
    const val HV_BATTERY_TEMP = "hv_battery_temp"
    const val BASELINE_ANOMALY = "baseline_anomaly"
    const val TREND = "trend"

    /** The 60 s before an alert, stored as its evidence window. */
    const val WINDOW_MS = 60_000L
}
