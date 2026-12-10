package com.example.obd_aqua.data.db

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.obd_aqua.health.alerts.AlertLevel
import com.example.obd_aqua.obd.dtc.DtcType

/** One drive, from first data to 2 minutes without data. Summary columns are filled when the trip ends. */
@Entity(tableName = "trip")
data class TripEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startMs: Long,
    val endMs: Long? = null,
    val distanceKm: Double? = null,
    val engineOnS: Double? = null,
    /** Share of distance driven with the engine off, 0 to 1. */
    val evShare: Double? = null,
    val avgConsumptionLPer100Km: Double? = null,
    val alertCount: Int = 0,
    /** Where the data came from. Only [TripSource.CAR] trips may ever feed baselines. Added in v3. */
    @ColumnInfo(defaultValue = "CAR") val source: TripSource = TripSource.CAR,
    /** The session log the trip was recorded in (`session_20261209_191502`). Added in v3. */
    val sessionId: String? = null,
    /** Estimated from MAF; see TripStats. Added in v3. */
    val fuelL: Double? = null,
    val maxSpeedKmh: Double? = null,
) {
    val isOpen: Boolean get() = endMs == null
}

/** The car itself, the demo adapter (invented values), or a replayed session log. */
enum class TripSource { CAR, DEMO, REPLAY }

/** Decoded values in long format: one row per signal per reading, inserted in batches. */
@Entity(
    tableName = "sample",
    primaryKeys = ["tripId", "signalId", "timestampMs"],
    foreignKeys = [ForeignKey(entity = TripEntity::class, parentColumns = ["id"], childColumns = ["tripId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("tripId", "timestampMs")],
)
data class SampleEntity(
    val tripId: Long,
    val timestampMs: Long,
    val signalId: String,
    val value: Double,
)

/**
 * An alert with its evidence. The data window is the samples of [tripId] between
 * [windowStartMs] and [windowEndMs], so it can be charted later.
 */
@Entity(
    tableName = "alert",
    foreignKeys = [ForeignKey(entity = TripEntity::class, parentColumns = ["id"], childColumns = ["tripId"], onDelete = ForeignKey.SET_NULL)],
    indices = [Index("tripId"), Index("timeMs")],
)
data class AlertEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val tripId: Long?,
    val timeMs: Long,
    val level: AlertLevel,
    val ruleId: String,
    val signalId: String?,
    val binKey: String? = null,
    val expectedLow: Double? = null,
    val expectedHigh: Double? = null,
    val actual: Double? = null,
    val message: String,
    val windowStartMs: Long? = null,
    val windowEndMs: Long? = null,
    val feedback: AlertFeedback? = null,
)

enum class AlertFeedback { MARKED_NORMAL }

/** Persisted Welford statistics for one signal in one operating-state bin. */
@Entity(tableName = "baseline_bin", primaryKeys = ["signalId", "binKey"])
data class BaselineBinEntity(
    val signalId: String,
    val binKey: String,
    val n: Long,
    val mean: Double,
    val m2: Double,
    val frozen: Boolean,
    val updatedAtMs: Long,
    /** Widened by "This is normal" (1 = as learned). Added in v4. */
    @ColumnInfo(defaultValue = "1.0") val toleranceScale: Double = 1.0,
)

/** Layer 4 trend fields, one row per finished trip. Null where the trip had no data for a field. */
@Entity(
    tableName = "trip_summary",
    foreignKeys = [ForeignKey(entity = TripEntity::class, parentColumns = ["id"], childColumns = ["tripId"], onDelete = ForeignKey.CASCADE)],
)
data class TripSummaryEntity(
    @PrimaryKey val tripId: Long,
    val misfireEwmaCyl1: Double? = null,
    val misfireEwmaCyl2: Double? = null,
    val misfireEwmaCyl3: Double? = null,
    val misfireEwmaCyl4: Double? = null,
    val ltftWarmAvg: Double? = null,
    val idleRpmStdDev: Double? = null,
    val hvBlockSpreadRestV: Double? = null,
    val startTimeToStableMs: Double? = null,
    val startPeakMg1: Double? = null,
    val aux12vRestV: Double? = null,
)

/**
 * One HV battery block on one trip (v5, M4): its internal resistance relative to the pack average and
 * its voltage difference at 0 A, fitted from the trip's block voltages against the pack current.
 */
@Entity(
    tableName = "hv_block_trip",
    primaryKeys = ["tripId", "block"],
    foreignKeys = [ForeignKey(entity = TripEntity::class, parentColumns = ["id"], childColumns = ["tripId"], onDelete = ForeignKey.CASCADE)],
)
data class HvBlockTripEntity(
    val tripId: Long,
    /** 1–10. */
    val block: Int,
    val resistanceMOhm: Double,
    val restOffsetMv: Double,
    /** Block/current reading pairs the fit used. */
    val pairs: Int,
)

/** An [HvBlockTripEntity] with its trip's start time. */
data class HvBlockTripWithTime(
    @Embedded val row: HvBlockTripEntity,
    val startMs: Long,
)

/** A trouble code as read, with its freeze frame (service 02) when there is one. */
@Entity(
    tableName = "dtc_event",
    foreignKeys = [ForeignKey(entity = TripEntity::class, parentColumns = ["id"], childColumns = ["tripId"], onDelete = ForeignKey.SET_NULL)],
    indices = [Index("code"), Index("tripId")],
)
data class DtcEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val tripId: Long?,
    val timeMs: Long,
    val code: String,
    val type: DtcType,
    val freezeFrameJson: String? = null,
    /** CAN id of the ECU that reported it (`7E8`); null for rows from schema v1. Added in v2. */
    val ecu: String? = null,
)

/** One Mode 06 test record (e.g. a cylinder's misfire counter), kept as history for the M6 misfire rule. Added in v2. */
@Entity(tableName = "mode06_result", indices = [Index("mid", "tid", "timeMs")])
data class Mode06ResultEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val tripId: Long?,
    val timeMs: Long,
    val ecu: String,
    val mid: Int,
    val tid: Int,
    val uasid: Int,
    val value: Int,
    val min: Int,
    val max: Int,
)

/** A trip summary with its trip's start time, for trend charts. */
data class TripSummaryWithTime(
    @androidx.room.Embedded val summary: TripSummaryEntity,
    val startMs: Long,
)

/** An alert with the source of its trip (null when the trip was deleted). */
data class AlertWithSource(
    @androidx.room.Embedded val alert: AlertEntity,
    val source: TripSource?,
)
