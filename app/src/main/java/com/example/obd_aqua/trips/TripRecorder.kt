package com.example.obd_aqua.trips

import com.example.obd_aqua.data.db.Mode06Dao
import com.example.obd_aqua.data.db.SampleDao
import com.example.obd_aqua.data.db.SampleEntity
import com.example.obd_aqua.data.db.TripDao
import com.example.obd_aqua.data.db.TripEntity
import com.example.obd_aqua.data.db.TripSource
import com.example.obd_aqua.data.db.TripSummaryDao
import com.example.obd_aqua.data.db.HvBlockDao
import com.example.obd_aqua.data.db.HvBlockTripEntity
import com.example.obd_aqua.health.hv.BlockResistance
import com.example.obd_aqua.data.db.TripSummaryEntity
import com.example.obd_aqua.di.ApplicationScope
import com.example.obd_aqua.health.trip.TripStats
import com.example.obd_aqua.health.trip.TripTracker
import com.example.obd_aqua.obd.diag.Mode06
import com.example.obd_aqua.obd.poll.Reading
import com.example.obd_aqua.session.ConnectionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Records trips from the live readings: a trip starts with the first data and ends after
 * [TripTracker.END_AFTER_MS] without data (a replay's trip ends with the replay). Samples go to
 * Room in batches every [FLUSH_MS]; the trip's figures ([TripStats]) are written when it ends.
 *
 * Each trip is tagged with where its data came from ([TripSource]); a change of source ends the
 * open trip. Trips shorter than [MIN_TRIP_MS] are dropped (connect tests, not drives). A trip left
 * open by a killed process is closed from its samples at the next start.
 */
@Singleton
class TripRecorder @Inject constructor(
    private val manager: ConnectionManager,
    private val tripDao: TripDao,
    private val sampleDao: SampleDao,
    private val summaryDao: TripSummaryDao,
    private val mode06Dao: Mode06Dao,
    private val hvBlockDao: HvBlockDao,
    @ApplicationScope private val appScope: CoroutineScope,
) {
    private val _currentTripId = MutableStateFlow<Long?>(null)
    /** The trip being recorded, or null. */
    val currentTripId: StateFlow<Long?> = _currentTripId.asStateFlow()

    private val _ended = MutableSharedFlow<TripEntity>(extraBufferCapacity = 8)
    /** Each finished trip (not the dropped short ones), after its figures and summary are written. */
    val ended: SharedFlow<TripEntity> = _ended.asSharedFlow()

    private val _hvBlocks = MutableStateFlow<BlockResistance.Result?>(null)
    /** HV block resistance fitted so far on the trip being recorded (null until enough data). */
    val hvBlocks: StateFlow<BlockResistance.Result?> = _hvBlocks.asStateFlow()
    private var hvBlocksAtMs = 0L

    private val lock = Mutex()
    private val tracker = TripTracker()
    private var stats = TripStats()
    private var trip: TripEntity? = null
    private val buffer = ArrayList<SampleEntity>()

    init {
        appScope.launch {
            closeLeftovers()
            backfillHvBlocks()
            launch(start = CoroutineStart.UNDISPATCHED) { manager.readings.collect { onReadings(it) } }
            launch {
                while (true) {
                    delay(FLUSH_MS)
                    lock.withLock {
                        flushLocked()
                        tracker.check(manager.now())?.let { endLocked("no data for ${TripTracker.END_AFTER_MS / 1000} s") }
                    }
                }
            }
            launch {
                manager.sessionActive.drop(1).collect { active ->
                    if (!active) lock.withLock { if (trip?.source == TripSource.REPLAY) endLocked("replay ended") }
                }
            }
        }
    }

    private suspend fun onReadings(batch: List<Reading>) = lock.withLock {
        val status = manager.status.value
        val source = status.source
        if (trip != null && trip?.source != source) endLocked("data source changed to $source")
        for (r in batch) {
            tracker.onData(r.timestampMs)?.let { started ->
                val entity = TripEntity(startMs = started.startMs, source = source, sessionId = status.sessionId)
                trip = entity.copy(id = tripDao.insert(entity))
                stats = TripStats()
                _hvBlocks.value = null
                _currentTripId.value = trip!!.id
                manager.logEvent("trip ${trip!!.id} started (${source.name.lowercase()})")
            }
            val id = trip?.id ?: continue
            stats.add(r.timestampMs, r.signalId, r.value)
            if (r.signalId == BlockResistance.CURRENT && r.timestampMs - hvBlocksAtMs >= HV_BLOCKS_EVERY_MS) {
                hvBlocksAtMs = r.timestampMs
                _hvBlocks.value = stats.hvBlocks()
            }
            buffer += SampleEntity(id, r.timestampMs, r.signalId, r.value)
        }
        if (buffer.size >= MAX_BUFFER) flushLocked()
    }

    private suspend fun flushLocked() {
        if (buffer.isEmpty()) return
        val batch = ArrayList(buffer)
        buffer.clear()
        sampleDao.insertAll(batch)
    }

    private suspend fun endLocked(reason: String) {
        flushLocked()
        val open = trip ?: return
        val ended = tracker.endNow()
        trip = null
        _currentTripId.value = null
        finish(open, ended?.endMs ?: open.startMs, stats, reason)
    }

    /** Writes the trip's figures, or drops a trip too short to be a drive. */
    private suspend fun finish(open: TripEntity, endMs: Long, stats: TripStats, reason: String) {
        if (endMs - open.startMs < MIN_TRIP_MS) {
            tripDao.delete(open.id)
            manager.logEvent("trip ${open.id} dropped: ${(endMs - open.startMs) / 1000} s is too short ($reason)")
            return
        }
        val s = stats.summary()
        val finished = open.copy(
            endMs = endMs,
            distanceKm = s.distanceKm,
            engineOnS = s.engineOnS,
            evShare = s.evShare,
            avgConsumptionLPer100Km = s.avgConsumptionLPer100Km,
            fuelL = s.fuelL,
            maxSpeedKmh = s.maxSpeedKmh,
        )
        tripDao.upsert(finished)
        // The last Mode 06 read of the trip stands in for the end-of-trip read: the adapter is
        // usually gone by the time a trip is known to have ended.
        val misfire = mode06Dao.forTrip(open.id)
            .filter { it.tid == Mode06.TID_EWMA }
            .associateBy({ it.mid }, { it.value.toDouble() })
        summaryDao.upsert(
            TripSummaryEntity(
                tripId = open.id,
                misfireEwmaCyl1 = misfire[Mode06.MID_MISFIRE_CYL1],
                misfireEwmaCyl2 = misfire[Mode06.MID_MISFIRE_CYL1 + 1],
                misfireEwmaCyl3 = misfire[Mode06.MID_MISFIRE_CYL1 + 2],
                misfireEwmaCyl4 = misfire[Mode06.MID_MISFIRE_CYL1 + 3],
                ltftWarmAvg = s.ltftWarmAvg,
                idleRpmStdDev = s.idleRpmStdDev,
                aux12vRestV = s.aux12vRestV,
                hvBlockSpreadRestV = s.hvBlocks?.spreadRestV,
            ),
        )
        s.hvBlocks?.let { r ->
            hvBlockDao.upsertAll(
                (0 until BlockResistance.BLOCKS).map { k ->
                    HvBlockTripEntity(open.id, k + 1, r.resistanceMOhm[k], r.restOffsetMv[k], r.pairs)
                },
            )
        }
        _ended.tryEmit(finished)
        manager.logEvent(
            "trip ${open.id} ended ($reason): %.2f km, %.0f s engine on, EV share %s, %s L/100 km (estimate)".format(
                s.distanceKm, s.engineOnS, s.evShare?.let { "%.0f%%".format(it * 100) } ?: "-",
                s.avgConsumptionLPer100Km?.let { "%.1f".format(it) } ?: "-",
            ),
        )
    }

    /**
     * Car trips recorded before the block fit existed (v0.7.0) get it from their stored samples, once.
     * A trip without enough charge and discharge is looked at again at each start; there are few.
     */
    private suspend fun backfillHvBlocks() {
        for (id in hvBlockDao.tripsToBackfill()) {
            val rebuilt = TripStats()
            sampleDao.forTrip(id).forEach { rebuilt.add(it.timestampMs, it.signalId, it.value) }
            val r = rebuilt.hvBlocks() ?: continue
            hvBlockDao.upsertAll((0 until BlockResistance.BLOCKS).map { k -> HvBlockTripEntity(id, k + 1, r.resistanceMOhm[k], r.restOffsetMv[k], r.pairs) })
            summaryDao.get(id)?.let { summaryDao.upsert(it.copy(hvBlockSpreadRestV = r.spreadRestV)) }
            manager.logEvent("trip $id: HV block resistance filled in from its samples (${r.pairs} readings)")
        }
    }

    /** Trips left open when the process died: close them from their stored samples. */
    private suspend fun closeLeftovers() = lock.withLock {
        for (open in tripDao.open()) {
            val samples = sampleDao.forTrip(open.id)
            val rebuilt = TripStats()
            samples.forEach { rebuilt.add(it.timestampMs, it.signalId, it.value) }
            finish(open, samples.lastOrNull()?.timestampMs ?: open.startMs, rebuilt, "closed after the app restarted")
        }
    }

    companion object {
        const val HV_BLOCKS_EVERY_MS = 5_000L
        const val FLUSH_MS = 1_500L
        const val MAX_BUFFER = 2_000
        const val MIN_TRIP_MS = 30_000L
    }
}
