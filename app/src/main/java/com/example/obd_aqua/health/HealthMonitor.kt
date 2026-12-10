package com.example.obd_aqua.health

import com.example.obd_aqua.data.db.AlertDao
import com.example.obd_aqua.data.db.AlertEntity
import com.example.obd_aqua.data.db.AlertFeedback
import com.example.obd_aqua.data.db.BaselineBinEntity
import com.example.obd_aqua.data.db.BaselineDao
import com.example.obd_aqua.data.db.SampleDao
import com.example.obd_aqua.data.db.TripDao
import com.example.obd_aqua.data.db.TripEntity
import com.example.obd_aqua.data.db.TripSource
import com.example.obd_aqua.data.db.TripSummaryDao
import com.example.obd_aqua.data.db.TripSummaryEntity
import com.example.obd_aqua.di.ApplicationScope
import com.example.obd_aqua.diagnostics.DiagnosticsManager
import com.example.obd_aqua.health.alerts.AlertDraft
import com.example.obd_aqua.health.baseline.BaselineModel
import com.example.obd_aqua.health.baseline.BaselineSignals
import com.example.obd_aqua.health.baseline.RunningStats
import com.example.obd_aqua.health.trend.Trends
import com.example.obd_aqua.health.hv.BlockResistance
import com.example.obd_aqua.health.hv.BlockTrend
import com.example.obd_aqua.data.db.HvBlockDao
import com.example.obd_aqua.obd.catalog.SignalCatalog
import com.example.obd_aqua.obd.dtc.DtcDescriptions
import com.example.obd_aqua.obd.dtc.DtcType
import com.example.obd_aqua.session.ConnectionManager
import com.example.obd_aqua.trips.TripRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Runs the [HealthEngine] on every session: live readings, new codes and Mode 06 reads go in,
 * alerts come out and are stored (with their trip) and notified. Learned bins are saved every
 * [SAVE_MS]; a finished car trip is checked against its own history (Layer 4).
 *
 * Only car data teaches the baselines. A replay of a car log is scored but teaches nothing; the
 * demo adapter's invented values are never scored against the car's baselines (Layer 1 still runs,
 * so the demo shows alerts, tagged as demo).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class HealthMonitor @Inject constructor(
    private val manager: ConnectionManager,
    private val trips: TripRecorder,
    private val diagnostics: DiagnosticsManager,
    catalog: SignalCatalog,
    descriptions: DtcDescriptions,
    private val prefs: HealthPrefs,
    private val alertDao: AlertDao,
    private val tripDao: TripDao,
    private val baselineDao: BaselineDao,
    private val summaryDao: TripSummaryDao,
    private val hvBlockDao: HvBlockDao,
    private val sampleDao: SampleDao,
    private val notifier: AlertNotifier,
    @ApplicationScope private val appScope: CoroutineScope,
) {
    data class Learning(
        val drives: Int = 0,
        val engineHours: Double = 0.0,
        val drivesNeeded: Int = HealthSettings().learningDrives,
        val hoursNeeded: Double = HealthSettings().learningEngineHours,
        val startMs: Long = 0,
    ) {
        val complete: Boolean get() = drives >= drivesNeeded || engineHours >= hoursNeeded
        /** 0 to 1: the further of the two ways to finish. */
        val fraction: Double get() = maxOf(drives.toDouble() / drivesNeeded, engineHours / hoursNeeded).coerceIn(0.0, 1.0)
    }

    private val lock = Mutex()
    private val engine = HealthEngine(HealthSettings(), catalog) { descriptions.describe(it) }

    private val _learning = MutableStateFlow(Learning())
    val learning: StateFlow<Learning> = _learning.asStateFlow()

    val settings: StateFlow<HealthSettings> = prefs.settings.stateIn(appScope, SharingStarted.Eagerly, HealthSettings())

    private var tripId: Long? = null
    private val handledCodes = HashSet<String>()
    private var lastMisfireRead: Long? = null

    init {
        appScope.launch {
            lock.withLock { engine.baselines.load(baselineDao.all().map { it.toEntry() }) }
            launch {
                prefs.settings.collect { s -> lock.withLock { engine.updateSettings(s) } }
            }
            launch {
                prefs.baselineStartMs.flatMapLatest { start ->
                    combine(tripDao.observeCarTripsSince(start), tripDao.observeCarEngineSecondsSince(start), prefs.settings) { n, sec, s ->
                        Learning(n, sec / 3600.0, s.learningDrives, s.learningEngineHours, start)
                    }
                }.collect { l ->
                    _learning.value = l
                    lock.withLock { engine.learningComplete = l.complete }
                }
            }
            launch(start = CoroutineStart.UNDISPATCHED) {
                trips.currentTripId.collect { id ->
                    if (id == null || id == tripId) return@collect
                    val trip = tripDao.get(id)
                    val previous = alertDao.misfireSignalsOfLastCarTrip(trip?.startMs ?: Long.MAX_VALUE)
                        .mapNotNull { it.removePrefix("misfire_cyl").toIntOrNull() }.toSet()
                    lock.withLock {
                        tripId = id
                        engine.startTrip(if (trip?.source == TripSource.CAR) previous else emptySet())
                        handledCodes.clear()
                    }
                }
            }
            launch(start = CoroutineStart.UNDISPATCHED) {
                manager.readings.collect { batch ->
                    val source = manager.status.value.source
                    val drafts = lock.withLock {
                        engine.onReadings(batch, learn = source == TripSource.CAR, score = source != TripSource.DEMO)
                    }
                    save(drafts, source)
                }
            }
            launch {
                diagnostics.state.collect { st ->
                    val source = manager.status.value.source
                    val now = manager.now()
                    val milOn = st.readiness.values.any { it.milOn }.takeIf { st.readiness.isNotEmpty() }
                    val drafts = mutableListOf<AlertDraft>()
                    lock.withLock {
                        val fresh = st.newCodes.filter { handledCodes.add(it) }
                        for ((type, keys) in fresh.groupBy { it.substringBefore(':') }) {
                            val t = runCatching { DtcType.valueOf(type) }.getOrNull() ?: continue
                            drafts += engine.onNewCodes(t, keys.map { it.substringAfter(':') }, milOn, now)
                        }
                        val read = st.misfiresReadAtMs
                        if (read != null && read != lastMisfireRead) {
                            lastMisfireRead = read
                            st.misfires?.let { drafts += engine.onMisfires(it.counts, now) }
                        }
                    }
                    save(drafts, source)
                }
            }
            launch {
                trips.ended.collect { trip -> if (trip.source == TripSource.CAR) checkTrends(trip) }
            }
            launch {
                while (true) {
                    delay(SAVE_MS)
                    saveBins()
                }
            }
        }
    }

    private suspend fun save(drafts: List<AlertDraft>, source: TripSource, forTrip: Long? = null) {
        if (drafts.isEmpty()) return
        val trip = forTrip ?: trips.currentTripId.value
        val driving = (engine.live.get("speed", manager.now()) ?: 0.0) > 0
        for (d in drafts) {
            val entity = AlertEntity(
                tripId = trip, timeMs = d.timeMs, level = d.level, ruleId = d.ruleId, signalId = d.signalId,
                binKey = d.binKey, expectedLow = d.expectedLow, expectedHigh = d.expectedHigh, actual = d.actual,
                message = d.message, windowStartMs = d.windowStartMs, windowEndMs = d.windowEndMs,
            )
            val id = alertDao.insert(entity)
            trip?.let { tripDao.countAlert(it) }
            manager.logEvent("alert ${d.level.name.lowercase()} ${d.ruleId}: ${d.message}")
            notifier.post(entity.copy(id = id), source, driving)
        }
    }

    private suspend fun saveBins() {
        val dirty = lock.withLock { engine.baselines.drainDirty() }
        if (dirty.isNotEmpty()) baselineDao.upsert(dirty.map { it.toEntity() })
    }

    private suspend fun checkTrends(trip: TripEntity) {
        val all = summaryDao.carHistory()
        val latest = all.firstOrNull { it.summary.tripId == trip.id }?.summary ?: return
        val history = all.filter { it.startMs < trip.startMs }.map { it.summary.figures() }
        val drafts = Trends.check(latest.figures(), history, settings.value, trip.endMs ?: trip.startMs)
        save(drafts, TripSource.CAR, forTrip = trip.id)
        checkBlocks(trip)
    }

    /** HV block resistance across car trips, up to and including [trip] (only if it was measured). */
    private suspend fun checkBlocks(trip: TripEntity) {
        val byTrip = hvBlockDao.carHistory().filter { it.startMs <= trip.startMs }.groupBy { it.row.tripId }
        if (trip.id !in byTrip) return
        val series = byTrip.values.sortedBy { it.first().startMs }.map { rows ->
            rows.sortedBy { it.row.block }.map { it.row.resistanceMOhm }.takeIf { it.size == BlockResistance.BLOCKS }
        }
        save(BlockTrend.check(series, settings.value, trip.endMs ?: trip.startMs), TripSource.CAR, forTrip = trip.id)
    }

    /**
     * "This is normal" on an anomaly alert: its window's values go into the bin, which also widens
     * its tolerance. Only for baseline anomalies from car trips.
     */
    suspend fun markNormal(alertId: Long): Boolean {
        val alert = alertDao.get(alertId) ?: return false
        val signal = alert.signalId ?: return false
        val bin = alert.binKey ?: return false
        val trip = alert.tripId ?: return false
        val from = alert.windowStartMs ?: return false
        val to = alert.windowEndMs ?: return false
        val samples = sampleDao.window(trip, from, to).map { Triple(it.timestampMs, it.signalId, it.value) }
        lock.withLock {
            val values = engine.windowValues(samples, signal, bin)
            engine.baselines.fold(signal, bin, values, manager.now())
        }
        saveBins()
        alertDao.setFeedback(alertId, AlertFeedback.MARKED_NORMAL)
        manager.logEvent("alert $alertId marked normal: $signal in $bin widened")
        return true
    }

    /** Forgets every learned bin and learns again from car trips after now (e.g. after a repair). */
    suspend fun restartLearning() {
        val now = System.currentTimeMillis()
        lock.withLock {
            engine.baselines.clear()
            baselineDao.deleteAll()
        }
        prefs.setBaselineStart(now)
        manager.logEvent("baselines cleared; learning again from now")
    }

    suspend fun saveSettings(s: HealthSettings) = prefs.save(s)

    /** After a restore: the stored bins replace the ones in memory; unsaved changes are dropped. */
    suspend fun reloadBaselines() {
        lock.withLock {
            val stored = baselineDao.all().map { it.toEntry() }
            engine.baselines.clear()
            engine.baselines.load(stored)
        }
    }

    /** Per-signal learning progress, for the Health screen. */
    suspend fun progress(): List<BaselineModel.Progress> = lock.withLock {
        BaselineSignals.ALL.map { engine.baselines.progress(it.id) }
    }

    suspend fun learningStartMs(): Long = prefs.baselineStartMs.first()

    companion object {
        const val SAVE_MS = 10_000L

        fun TripSummaryEntity.figures(): Map<String, Double> = buildMap {
            ltftWarmAvg?.let { put(Trends.LTFT_WARM, it) }
            idleRpmStdDev?.let { put(Trends.IDLE_RPM_SD, it) }
            aux12vRestV?.let { put(Trends.AUX_12V_REST, it) }
            hvBlockSpreadRestV?.let { put(Trends.HV_SPREAD_REST, it) }
            listOf(misfireEwmaCyl1, misfireEwmaCyl2, misfireEwmaCyl3, misfireEwmaCyl4).forEachIndexed { i, v -> v?.let { put(Trends.misfire(i + 1), it) } }
        }

        private fun BaselineBinEntity.toEntry() =
            BaselineModel.Entry(signalId, binKey, BaselineModel.Bin(RunningStats(n, mean, m2), frozen, toleranceScale, updatedAtMs))

        private fun BaselineModel.Entry.toEntity() = BaselineBinEntity(
            signalId, binKey, bin.stats.n, bin.stats.mean, bin.stats.m2, bin.frozen, bin.updatedAtMs, bin.toleranceScale,
        )
    }
}
