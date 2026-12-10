package com.example.obd_aqua.diagnostics

import com.example.obd_aqua.data.db.DtcEventDao
import com.example.obd_aqua.data.db.DtcEventEntity
import com.example.obd_aqua.data.db.Mode06Dao
import com.example.obd_aqua.data.db.Mode06ResultEntity
import com.example.obd_aqua.data.db.TripSource
import com.example.obd_aqua.di.ApplicationScope
import com.example.obd_aqua.elm.ObdResult
import com.example.obd_aqua.obd.catalog.SignalCatalog
import com.example.obd_aqua.obd.diag.CodeRead
import com.example.obd_aqua.obd.diag.DiagnosticsReader
import com.example.obd_aqua.obd.diag.FreezeFrame
import com.example.obd_aqua.obd.diag.MisfireRead
import com.example.obd_aqua.obd.diag.Readiness
import com.example.obd_aqua.obd.dtc.DtcType
import com.example.obd_aqua.obd.poll.LivePoller
import com.example.obd_aqua.session.ConnectionManager
import com.example.obd_aqua.transport.log.SessionLogStore
import com.example.obd_aqua.trips.TripRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Codes, readiness, freeze frame and Mode 06 misfire counters for the Health screen.
 *
 * Once a session is polling it reads everything, then Mode 06 every [MODE06_PERIOD_MS] and the
 * codes every [CODES_PERIOD_MS]. Each read is logged. Codes and Mode 06 results are stored in Room,
 * tagged with the current trip, **only when the data comes from the car**: demo and replay reads
 * show on screen but never enter the history the health rules learn from.
 * Clearing codes is only reachable through [clearCodes], which the Health screen calls after its
 * confirmation dialog.
 */
@Singleton
class DiagnosticsManager @Inject constructor(
    private val manager: ConnectionManager,
    private val catalog: SignalCatalog,
    private val dtcDao: DtcEventDao,
    private val mode06Dao: Mode06Dao,
    private val trips: TripRecorder,
    private val logStore: SessionLogStore,
    @ApplicationScope private val appScope: CoroutineScope,
) {
    data class State(
        val stored: CodeRead? = null,
        val pending: CodeRead? = null,
        val permanent: CodeRead? = null,
        val readiness: Map<String, Readiness> = emptyMap(),
        val freezeFrame: FreezeFrame? = null,
        val mode06Support: Map<String, Set<Int>>? = null,
        val misfires: MisfireRead? = null,
        val codesReadAtMs: Long? = null,
        val misfiresReadAtMs: Long? = null,
        /** `TYPE:CODE` keys never seen before this session. */
        val newCodes: Set<String> = emptySet(),
        val busy: String? = null,
        val message: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val readLock = Mutex()
    /** Codes already recorded in this session, so repeated reads don't add rows. */
    private val recorded = mutableSetOf<String>()

    init {
        appScope.launch { removeDemoRows() }
        appScope.launch {
            manager.activeSession.collectLatest { session ->
                if (session == null) {
                    _state.update { it.copy(busy = null) }
                    return@collectLatest
                }
                recorded.clear()
                _state.update { it.copy(newCodes = emptySet(), mode06Support = null, message = null) }
                val reader = DiagnosticsReader(session, catalog)
                waitForPolling()
                readAll(reader)
                var lastCodesMs = System.currentTimeMillis()
                while (true) {
                    delay(MODE06_PERIOD_MS)
                    waitForPolling()
                    readLock.withLock { readMisfires(reader) }
                    if (System.currentTimeMillis() - lastCodesMs >= CODES_PERIOD_MS) {
                        readLock.withLock { readCodes(reader) }
                        lastCodesMs = System.currentTimeMillis()
                    }
                }
            }
        }
    }

    /** Reads everything again now (Health → Read now). */
    fun readNow() {
        val session = manager.activeSession.value ?: return
        appScope.launch { readAll(DiagnosticsReader(session, catalog)) }
    }

    /**
     * Sends service 04. Call only from the Health screen's confirmation dialog: this is the one
     * user action allowed to clear codes.
     */
    fun clearCodes() {
        val session = manager.activeSession.value ?: return
        appScope.launch {
            readLock.withLock {
                _state.update { it.copy(busy = "Clearing codes…", message = null) }
                val result = session.clearCodes(userConfirmed = true)
                val ok = result is ObdResult.Messages && result.messages.any { it.payload.firstOrNull() == 0x44.toByte() }
                manager.logEvent("diagnostics: clear codes ${if (ok) "acknowledged" else "failed: $result"}")
                _state.update { it.copy(busy = null, message = if (ok) "Codes cleared" else "Clear codes failed") }
            }
            if (manager.activeSession.value === session) readAll(DiagnosticsReader(session, catalog))
        }
    }

    /** History is kept for the car only. */
    private val persist: Boolean get() = manager.status.value.source == TripSource.CAR

    /**
     * Before v0.4 (M5) the demo adapter's codes and Mode 06 results went into the history too.
     * Remove rows written during any demo session (only one session runs at a time, so a car row
     * can't fall inside a demo session's time span).
     */
    private suspend fun removeDemoRows() = withContext(Dispatchers.IO) {
        for (session in logStore.sessions().filter { it.id.endsWith("_sim") || it.id.contains("_sim_") }) {
            val first = session.files.first().useLines { lines ->
                lines.firstOrNull { !it.startsWith("#") }?.substringBefore(' ')?.toLongOrNull()
            } ?: continue
            val removed = dtcDao.deleteBetween(first, session.lastModifiedMs) + mode06Dao.deleteBetween(first, session.lastModifiedMs)
            if (removed > 0) android.util.Log.i("Diagnostics", "removed $removed demo rows from ${session.id}")
        }
    }

    private suspend fun waitForPolling() {
        manager.live.first { it.pollState == LivePoller.State.POLLING }
    }

    private suspend fun readAll(reader: DiagnosticsReader) = readLock.withLock {
        _state.update { it.copy(busy = "Reading codes…") }
        try {
            readCodes(reader)
            val readiness = reader.readReadiness()
            val freeze = reader.readFreezeFrame()
            _state.update { it.copy(readiness = readiness, freezeFrame = freeze) }
            freeze?.let { manager.logEvent("diagnostics: freeze frame ${it.ecu} ${it.dtc} ${it.values}") }
            if (_state.value.mode06Support == null) {
                val support = reader.readMode06Support()
                _state.update { it.copy(mode06Support = support) }
                manager.logEvent(
                    "diagnostics: Mode 06 MIDs " + support.entries.joinToString("; ") { (ecu, mids) ->
                        "$ecu ${mids.joinToString(" ") { "%02X".format(it) }}"
                    }.ifEmpty { "none" },
                )
            }
            readMisfires(reader)
        } finally {
            _state.update { it.copy(busy = null) }
        }
    }

    private suspend fun readCodes(reader: DiagnosticsReader) {
        val now = System.currentTimeMillis()
        val reads = DtcType.entries.associateWith { reader.readCodes(it) }
        val freeze = _state.value.freezeFrame
        val fresh = mutableSetOf<String>()
        for ((type, read) in reads) {
            for ((ecu, codes) in read.byEcu) for (code in codes) {
                val key = "${type.name}:$code"
                if (!recorded.add(key)) continue
                if (dtcDao.firstSeen(code, type) == null) fresh += key
                if (!persist) continue
                val freezeJson = freeze?.takeIf { type == DtcType.STORED && it.dtc == code }?.let { ff ->
                    buildJsonObject {
                        put("ecu", ff.ecu)
                        put("dtc", ff.dtc)
                        putJsonObject("values") { ff.values.forEach { (k, v) -> put(k, v) } }
                    }.toString()
                }
                dtcDao.insert(DtcEventEntity(tripId = trips.currentTripId.value, timeMs = now, code = code, type = type, freezeFrameJson = freezeJson, ecu = ecu))
            }
        }
        manager.logEvent(
            "diagnostics: codes " + reads.entries.joinToString(" | ") { (type, read) ->
                "${type.name.lowercase()} ${read.codes.ifEmpty { listOf(if (read.noAnswer) "no answer" else "none") }.joinToString(" ")}" + (read.error?.let { " (error $it)" } ?: "")
            },
        )
        _state.update {
            it.copy(
                stored = reads[DtcType.STORED],
                pending = reads[DtcType.PENDING],
                permanent = reads[DtcType.PERMANENT],
                codesReadAtMs = now,
                newCodes = it.newCodes + fresh,
            )
        }
    }

    private suspend fun readMisfires(reader: DiagnosticsReader) {
        val support = _state.value.mode06Support ?: return
        val read = reader.readMisfires(support) ?: return
        val now = System.currentTimeMillis()
        if (read.results.isNotEmpty() && persist) {
            mode06Dao.insertAll(
                read.results.map { r ->
                    Mode06ResultEntity(
                        tripId = trips.currentTripId.value, timeMs = now, ecu = read.ecu, mid = r.mid, tid = r.tid,
                        uasid = r.uasid, value = r.value, min = r.min, max = r.max,
                    )
                },
            )
        }
        manager.logEvent(
            "diagnostics: misfires " + read.counts.joinToString(" ") { "cyl${it.cylinder} ${it.currentCycle ?: "-"}/${it.ewma10 ?: "-"}" } +
                " (this cycle / 10-cycle EWMA)",
        )
        _state.update { it.copy(misfires = read, misfiresReadAtMs = now) }
    }

    companion object {
        const val MODE06_PERIOD_MS = 45_000L
        const val CODES_PERIOD_MS = 5 * 60_000L
    }
}
