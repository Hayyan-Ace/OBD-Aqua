package com.example.obd_aqua.trips

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.example.obd_aqua.bluetooth.AdapterPrefs
import com.example.obd_aqua.bluetooth.AdapterProfileStore
import com.example.obd_aqua.bluetooth.SocketMethod
import com.example.obd_aqua.data.db.AquaDatabase
import com.example.obd_aqua.data.db.BaselineBinEntity
import com.example.obd_aqua.data.db.TripEntity
import com.example.obd_aqua.data.db.TripSource
import com.example.obd_aqua.data.db.TripSummaryEntity
import com.example.obd_aqua.data.db.HvBlockTripEntity
import com.example.obd_aqua.elm.AdapterProfile
import com.example.obd_aqua.health.HealthMonitor
import com.example.obd_aqua.health.HealthPrefs
import com.example.obd_aqua.health.HealthSettings
import kotlinx.coroutines.flow.first
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A JSON backup of what the app has learned and how it is set up, so a phone reset or reinstall
 * doesn't start it from zero: the chosen adapter and its probed profile, the baselines, the health
 * thresholds and when the baselines started, and the
 * finished car trips with their summaries (the long-term trends). Samples, logs and demo or replay
 * trips are not included.
 *
 * Restore merges: baselines with the same signal and bin are replaced, trips already present
 * (same start time) are skipped, and the adapter becomes the chosen one.
 */
@Singleton
class Backup @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AquaDatabase,
    private val prefs: AdapterPrefs,
    private val profiles: AdapterProfileStore,
    private val healthPrefs: HealthPrefs,
    private val health: HealthMonitor,
) {
    @Serializable
    data class File(
        val format: String = FORMAT,
        val version: Int = VERSION,
        val createdAtMs: Long,
        val app: String,
        val adapter: Adapter? = null,
        val baselines: List<Baseline> = emptyList(),
        val trips: List<Trip> = emptyList(),
        /** Added in v0.6 (M6); absent in older backups. */
        val healthSettings: HealthSettings? = null,
        val baselineStartMs: Long? = null,
    )

    @Serializable
    data class Adapter(val address: String, val name: String, val socketMethod: String? = null, val profile: AdapterProfile? = null)

    @Serializable
    data class Baseline(
        val signalId: String,
        val binKey: String,
        val n: Long,
        val mean: Double,
        val m2: Double,
        val frozen: Boolean,
        val updatedAtMs: Long,
        val toleranceScale: Double = 1.0,
    )

    @Serializable
    data class Trip(
        val startMs: Long,
        val endMs: Long,
        val distanceKm: Double? = null,
        val engineOnS: Double? = null,
        val evShare: Double? = null,
        val avgConsumptionLPer100Km: Double? = null,
        val fuelL: Double? = null,
        val maxSpeedKmh: Double? = null,
        val alertCount: Int = 0,
        val sessionId: String? = null,
        val misfireEwma: List<Double?> = emptyList(),
        val ltftWarmAvg: Double? = null,
        val idleRpmStdDev: Double? = null,
        val hvBlockSpreadRestV: Double? = null,
        val startTimeToStableMs: Double? = null,
        val startPeakMg1: Double? = null,
        val aux12vRestV: Double? = null,
        /** Added in v0.7 (M4): HV block resistance (mΩ) and rest offset (mV) per block 1–10. */
        val hvBlockResistanceMOhm: List<Double>? = null,
        val hvBlockRestOffsetMv: List<Double>? = null,
        val hvBlockPairs: Int? = null,
    )

    data class Result(val baselines: Int, val trips: Int, val adapter: String?)

    suspend fun write(uri: Uri): Result = withContext(Dispatchers.IO) {
        val saved = prefs.current()
        val summaries = db.tripSummaryDao().all().associateBy { it.tripId }
        val blocks = db.hvBlockDao().all().groupBy { it.tripId }.mapValues { (_, rows) -> rows.sortedBy { it.block } }
        val file = File(
            createdAtMs = System.currentTimeMillis(),
            app = context.packageManager.getPackageInfo(context.packageName, 0).let { "${it.packageName} ${it.versionName}" },
            adapter = saved?.let { Adapter(it.address, it.name, it.method?.name, profiles.get(it.address)) },
            baselines = db.baselineDao().all().map { Baseline(it.signalId, it.binKey, it.n, it.mean, it.m2, it.frozen, it.updatedAtMs, it.toleranceScale) },
            healthSettings = healthPrefs.current(),
            baselineStartMs = healthPrefs.baselineStartMs.first(),
            trips = db.tripDao().all().filter { it.source == TripSource.CAR && it.endMs != null }.sortedBy { it.startMs }.map { t ->
                val s = summaries[t.id]
                Trip(
                    t.startMs, t.endMs!!, t.distanceKm, t.engineOnS, t.evShare, t.avgConsumptionLPer100Km, t.fuelL, t.maxSpeedKmh,
                    t.alertCount, t.sessionId,
                    listOf(s?.misfireEwmaCyl1, s?.misfireEwmaCyl2, s?.misfireEwmaCyl3, s?.misfireEwmaCyl4),
                    s?.ltftWarmAvg, s?.idleRpmStdDev, s?.hvBlockSpreadRestV, s?.startTimeToStableMs, s?.startPeakMg1, s?.aux12vRestV,
                    hvBlockResistanceMOhm = blocks[t.id]?.map { it.resistanceMOhm },
                    hvBlockRestOffsetMv = blocks[t.id]?.map { it.restOffsetMv },
                    hvBlockPairs = blocks[t.id]?.firstOrNull()?.pairs,
                )
            },
        )
        context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(JSON.encodeToString(File.serializer(), file).toByteArray()) }
        Result(file.baselines.size, file.trips.size, file.adapter?.name)
    }

    suspend fun restore(uri: Uri): Result = withContext(Dispatchers.IO) {
        val text = context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
        val file = JSON.decodeFromString(File.serializer(), text)
        require(file.format == FORMAT) { "not an Aqua OBD backup" }
        require(file.version <= VERSION) { "backup is from a newer app version (${file.version})" }
        var trips = 0
        db.withTransaction {
            db.baselineDao().upsert(file.baselines.map { BaselineBinEntity(it.signalId, it.binKey, it.n, it.mean, it.m2, it.frozen, it.updatedAtMs, it.toleranceScale) })
            val existing = db.tripDao().all().mapTo(HashSet()) { it.startMs to it.source }
            for (t in file.trips) {
                if ((t.startMs to TripSource.CAR) in existing) continue
                val id = db.tripDao().insert(
                    TripEntity(
                        startMs = t.startMs, endMs = t.endMs, distanceKm = t.distanceKm, engineOnS = t.engineOnS, evShare = t.evShare,
                        avgConsumptionLPer100Km = t.avgConsumptionLPer100Km, alertCount = t.alertCount, source = TripSource.CAR,
                        sessionId = t.sessionId, fuelL = t.fuelL, maxSpeedKmh = t.maxSpeedKmh,
                    ),
                )
                val m = t.misfireEwma
                db.tripSummaryDao().upsert(
                    TripSummaryEntity(
                        id, m.getOrNull(0), m.getOrNull(1), m.getOrNull(2), m.getOrNull(3), t.ltftWarmAvg, t.idleRpmStdDev,
                        t.hvBlockSpreadRestV, t.startTimeToStableMs, t.startPeakMg1, t.aux12vRestV,
                    ),
                )
                val r = t.hvBlockResistanceMOhm
                val o = t.hvBlockRestOffsetMv
                if (r != null && o != null && r.size == o.size) {
                    db.hvBlockDao().upsertAll(r.indices.map { k -> HvBlockTripEntity(id, k + 1, r[k], o[k], t.hvBlockPairs ?: 0) })
                }
                trips++
            }
        }
        file.healthSettings?.let { healthPrefs.save(it) }
        file.baselineStartMs?.let { healthPrefs.setBaselineStart(it) }
        health.reloadBaselines()
        file.adapter?.let { a ->
            prefs.select(a.address, a.name)
            a.socketMethod?.let { m -> runCatching { SocketMethod.valueOf(m) }.getOrNull() }?.let { prefs.rememberMethod(a.address, it) }
            a.profile?.let { profiles.save(a.address, it) }
        }
        Result(file.baselines.size, trips, file.adapter?.name)
    }

    companion object {
        const val FORMAT = "aqua-obd backup"
        const val VERSION = 1
        private val JSON = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
