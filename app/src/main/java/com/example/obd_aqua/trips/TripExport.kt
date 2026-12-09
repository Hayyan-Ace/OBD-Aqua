package com.example.obd_aqua.trips

import android.content.Context
import com.example.obd_aqua.data.db.AlertDao
import com.example.obd_aqua.data.db.SampleDao
import com.example.obd_aqua.data.db.TripDao
import com.example.obd_aqua.data.db.TripSummaryDao
import com.example.obd_aqua.health.export.Csv
import com.example.obd_aqua.obd.catalog.SignalCatalog
import com.example.obd_aqua.session.LogSharing
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/** CSV exports, shared through the Android share sheet. */
@Singleton
class TripExport @Inject constructor(
    @ApplicationContext private val context: Context,
    private val tripDao: TripDao,
    private val sampleDao: SampleDao,
    private val summaryDao: TripSummaryDao,
    private val alertDao: AlertDao,
    private val catalog: SignalCatalog,
) {
    private val zone: ZoneId get() = ZoneId.systemDefault()

    /** One trip, wide: one row per second, one column per signal, units in the heading. */
    suspend fun shareTrip(tripId: Long) {
        val file = withContext(Dispatchers.IO) {
            val trip = tripDao.get(tripId) ?: error("trip $tripId not found")
            val samples = sampleDao.forTrip(tripId)
            val present = samples.mapTo(HashSet()) { it.signalId }
            val known = catalog.signals.filter { it.id in present }.map { Csv.Column(it.id, it.name, it.unit) }
            val unknown = (present - known.map { it.signalId }.toSet()).sorted().map { Csv.Column(it, it, "") }
            val name = "trip_${tripId}_${STAMP.withZone(zone).format(Instant.ofEpochMilli(trip.startMs))}" +
                (if (trip.source.name != "CAR") "_${trip.source.name.lowercase()}" else "") + ".csv"
            File(LogSharing.shareDir(context), name).also { f ->
                f.bufferedWriter().use { w ->
                    w.write(BOM)
                    Csv.wide(samples.asSequence().map { Csv.Value(it.timestampMs, it.signalId, it.value) }, known + unknown, zone, w)
                }
            }
        }
        LogSharing.shareFile(context, file, "text/csv", "Aqua OBD ${file.nameWithoutExtension}")
    }

    /** Every trip's summary and every alert, as two CSV files in one zip. */
    suspend fun shareSummaries() {
        val file = withContext(Dispatchers.IO) {
            val stamp = STAMP.withZone(zone).format(Instant.now())
            File(LogSharing.shareDir(context), "aqua_trips_alerts_$stamp.zip").also { f ->
                ZipOutputStream(f.outputStream()).use { zip ->
                    zip.putNextEntry(ZipEntry("trips.csv"))
                    zip.write((BOM + tripsCsv()).toByteArray())
                    zip.closeEntry()
                    zip.putNextEntry(ZipEntry("alerts.csv"))
                    zip.write((BOM + alertsCsv()).toByteArray())
                    zip.closeEntry()
                }
            }
        }
        LogSharing.shareFile(context, file, "application/zip", "Aqua OBD trips and alerts")
    }

    private suspend fun tripsCsv(): String {
        val summaries = summaryDao.all().associateBy { it.tripId }
        val sb = StringBuilder()
        sb.append(
            Csv.row(
                listOf(
                    "trip_id", "source", "start", "end", "duration_min", "distance_km", "engine_on_min", "ev_share_pct",
                    "fuel_l_estimate", "consumption_l_per_100km_estimate", "max_speed_kmh", "alerts",
                    "ltft_warm_avg_pct", "idle_rpm_sd", "misfire_ewma_cyl1", "misfire_ewma_cyl2", "misfire_ewma_cyl3",
                    "misfire_ewma_cyl4", "session_log",
                ),
            ),
        ).append("\r\n")
        for (t in tripDao.all().sortedBy { it.startMs }) {
            val s = summaries[t.id]
            sb.append(
                Csv.row(
                    listOf(
                        t.id.toString(), t.source.name, time(t.startMs), t.endMs?.let(::time),
                        t.endMs?.let { Csv.number((it - t.startMs) / 60_000.0, 1) },
                        Csv.number(t.distanceKm, 2), Csv.number(t.engineOnS?.div(60), 1), Csv.number(t.evShare?.times(100), 0),
                        Csv.number(t.fuelL, 2), Csv.number(t.avgConsumptionLPer100Km, 1), Csv.number(t.maxSpeedKmh, 0),
                        t.alertCount.toString(), Csv.number(s?.ltftWarmAvg, 2), Csv.number(s?.idleRpmStdDev, 1),
                        Csv.number(s?.misfireEwmaCyl1, 0), Csv.number(s?.misfireEwmaCyl2, 0), Csv.number(s?.misfireEwmaCyl3, 0),
                        Csv.number(s?.misfireEwmaCyl4, 0), t.sessionId,
                    ),
                ),
            ).append("\r\n")
        }
        return sb.toString()
    }

    private suspend fun alertsCsv(): String {
        val sb = StringBuilder()
        sb.append(
            Csv.row(listOf("alert_id", "time", "level", "rule", "signal", "bin", "expected_low", "expected_high", "actual", "message", "trip_id", "feedback")),
        ).append("\r\n")
        for (a in alertDao.all()) {
            sb.append(
                Csv.row(
                    listOf(
                        a.id.toString(), time(a.timeMs), a.level.name, a.ruleId, a.signalId, a.binKey,
                        Csv.number(a.expectedLow), Csv.number(a.expectedHigh), Csv.number(a.actual), a.message,
                        a.tripId?.toString(), a.feedback?.name,
                    ),
                ),
            ).append("\r\n")
        }
        return sb.toString()
    }

    private fun time(ms: Long) = TIME.withZone(zone).format(Instant.ofEpochMilli(ms))

    companion object {
        /** UTF-8 byte order mark: without it Excel reads "°C" as mojibake. */
        private const val BOM = "\uFEFF"
        private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmm")
        private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    }
}
