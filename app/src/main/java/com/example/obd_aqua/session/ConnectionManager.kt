package com.example.obd_aqua.session

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.obd_aqua.bluetooth.AdapterPrefs
import com.example.obd_aqua.bluetooth.AdapterProfileStore
import com.example.obd_aqua.bluetooth.BluetoothSppTransport
import com.example.obd_aqua.bluetooth.SavedAdapter
import com.example.obd_aqua.bluetooth.SocketMethod
import com.example.obd_aqua.data.db.TripSource
import com.example.obd_aqua.di.ApplicationScope
import com.example.obd_aqua.elm.AdapterProfile
import com.example.obd_aqua.elm.ElmLink
import com.example.obd_aqua.elm.ElmReply
import com.example.obd_aqua.elm.ElmSession
import com.example.obd_aqua.elm.PolicyDecision
import com.example.obd_aqua.elm.ServicePolicy
import com.example.obd_aqua.elm.sim.SimulatedCar
import com.example.obd_aqua.elm.sim.SimulatedElm327
import com.example.obd_aqua.obd.catalog.SignalCatalog
import com.example.obd_aqua.obd.mode01.PidSupport
import com.example.obd_aqua.obd.poll.LivePoller
import com.example.obd_aqua.obd.poll.PollStats
import com.example.obd_aqua.obd.poll.Reading
import com.example.obd_aqua.transport.ObdTransport
import com.example.obd_aqua.transport.TransportState
import com.example.obd_aqua.transport.log.LoggingTransport
import com.example.obd_aqua.transport.log.RawFrameLog
import com.example.obd_aqua.transport.log.SessionLogStore
import com.example.obd_aqua.transport.replay.RecordedSession
import com.example.obd_aqua.transport.replay.ReplayTransport
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Owns the adapter connection for the whole app: one session log per Connect press, reconnects
 * with backoff (1, 2, 5, 10 s) until Disconnect, the initialised [ElmSession], the [LivePoller]
 * and a terminal that borrows the adapter from the poller.
 *
 * [SessionService] keeps the process in the foreground while [sessionActive] is true.
 */
@Singleton
class ConnectionManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefs: AdapterPrefs,
    private val profiles: AdapterProfileStore,
    private val logStore: SessionLogStore,
    private val catalog: SignalCatalog,
    @ApplicationScope private val appScope: CoroutineScope,
) {
    enum class Phase { IDLE, CONNECTING, CONNECTED, WAITING_TO_RETRY }

    data class Status(
        val phase: Phase = Phase.IDLE,
        val adapterName: String? = null,
        val method: String? = null,
        val attempt: Int = 0,
        val retryInS: Int? = null,
        val lastError: String? = null,
        val sessionId: String? = null,
        /** The demo adapter, or a replay of a demo log: every value is invented. */
        val simulated: Boolean = false,
        /** Session id of the log being replayed, or null for a live adapter. */
        val replayOf: String? = null,
        /** Share of the replayed log played so far. */
        val replayProgress: Double? = null,
    ) {
        val source: TripSource
            get() = when {
                replayOf != null -> TripSource.REPLAY
                simulated -> TripSource.DEMO
                else -> TripSource.CAR
            }
    }

    /** Everything the dashboard and debug screens show about live data. */
    data class Live(
        val sessionState: ElmSession.State? = null,
        val pollState: LivePoller.State? = null,
        val readings: Map<String, Reading> = emptyMap(),
        val engineRunning: Boolean? = null,
        val stats: PollStats = PollStats(),
        val support: PidSupport? = null,
        val profile: AdapterProfile? = null,
        val paused: Boolean = false,
    )

    data class TerminalEntry(
        val id: Long,
        val command: String,
        val lines: List<String> = emptyList(),
        val result: String? = null,
        val failed: Boolean = false,
        val elapsedMs: Long? = null,
    ) {
        val pending: Boolean get() = result == null
    }

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    private val _live = MutableStateFlow(Live())
    val live: StateFlow<Live> = _live.asStateFlow()

    private val _sessionActive = MutableStateFlow(false)
    /** True from Connect until the session ends (Disconnect or a setup error). */
    val sessionActive: StateFlow<Boolean> = _sessionActive.asStateFlow()

    private val _frames = MutableStateFlow<List<String>>(emptyList())
    /** The newest raw log lines of the current session, oldest first. */
    val frames: StateFlow<List<String>> = _frames.asStateFlow()

    private val _terminal = MutableStateFlow<List<TerminalEntry>>(emptyList())
    val terminal: StateFlow<List<TerminalEntry>> = _terminal.asStateFlow()

    private val _readings = MutableSharedFlow<List<Reading>>(extraBufferCapacity = LivePoller.FRESH_BUFFER)
    /** Every batch of new readings, in order, for the trip recorder. Timestamps are [now]'s clock. */
    val readings: SharedFlow<List<Reading>> = _readings.asSharedFlow()

    private val _activeSession = MutableStateFlow<ElmSession?>(null)
    /** The session of the current connected attempt, or null. Diagnostics read through it. */
    val activeSession: StateFlow<ElmSession?> = _activeSession.asStateFlow()

    @Volatile private var link: ElmLink? = null
    @Volatile private var session: ElmSession? = null
    @Volatile private var poller: LivePoller? = null
    @Volatile private var log: RawFrameLog? = null
    @Volatile private var transport: ObdTransport? = null
    @Volatile private var pausedByUser = false
    @Volatile private var sessionClock: (() -> Long)? = null
    @Volatile private var pendingReplay: ReplayRequest? = null

    private data class ReplayRequest(val sessionId: String, val speed: Double)
    private var sessionJob: Job? = null
    private val terminalOrder = Mutex()
    private val entryIds = AtomicLong()

    fun hasConnectPermission(): Boolean = granted(Manifest.permission.BLUETOOTH_CONNECT)

    /**
     * The session's clock: during a replay, the moment of the original drive being played (so trips
     * and charts keep their real timing at any speed); otherwise the phone's clock.
     */
    fun now(): Long = sessionClock?.invoke() ?: System.currentTimeMillis()

    /** Plays a saved session log back through the whole app instead of an adapter. */
    fun replay(sessionId: String, speed: Double) {
        if (sessionJob?.isActive == true) return
        pendingReplay = ReplayRequest(sessionId, speed)
        connect()
    }

    fun connect() {
        if (sessionJob?.isActive == true) return
        _sessionActive.value = true
        val job = appScope.launch { runSession() }
        sessionJob = job
        job.invokeOnCompletion { if (sessionJob === job) _sessionActive.value = false }
        runCatching { ContextCompat.startForegroundService(context, Intent(context, SessionService::class.java)) }
            .onFailure { e -> log?.event("foreground service not started: ${e.message}") }
    }

    fun disconnect() {
        // Closing the socket from here aborts a blocking connect() right away.
        transport?.let { t -> appScope.launch(Dispatchers.IO) { t.disconnect() } }
        sessionJob?.cancel()
    }

    fun setPollingPaused(paused: Boolean) {
        pausedByUser = paused
        poller?.setPaused(paused)
        log?.event("polling ${if (paused) "paused" else "resumed"} from Debug")
    }

    /** Forgets the saved profile and probes again (now if connected, else on the next connect). */
    fun reprobe() {
        appScope.launch {
            prefs.current()?.let { profiles.clear(it.address) }
            _live.update { it.copy(profile = null) }
            session?.requestProbe()
        }
    }

    /** Signals on the visible screen are polled at the fast rate. */
    fun setVisibleSignals(ids: Set<String>) {
        poller?.setBoost(ids)
    }

    /** Sends one terminal command. Commands run in the order given, one at a time. */
    fun runTerminal(command: String) = runSequence(listOf(command))

    /** Runs [commands] with the adapter to itself; the poller waits and re-initialises afterwards if needed. */
    fun runSequence(commands: List<String>, label: String? = null, timeoutMs: Long? = null) {
        val cmds = commands.map { it.trim() }.filter { it.isNotEmpty() }
        if (cmds.isEmpty()) return
        appScope.launch {
            terminalOrder.withLock {
                label?.let { log?.event("terminal sequence start: $it") }
                val s = session
                val elm = link
                if (s != null && elm != null) {
                    s.exclusive { for (cmd in cmds) sendFromTerminal(cmd, it, timeoutMs) }
                    if (cmds.any(ElmSession::changesAdapterState)) {
                        log?.event("terminal changed adapter settings; the session will re-initialise")
                        s.markNeedsInit()
                    }
                } else {
                    for (cmd in cmds) sendFromTerminal(cmd, null)
                }
                label?.let { log?.event("terminal sequence end: $it") }
            }
        }
    }

    /** Adds an EV line to the current session log (no-op when there is none). */
    fun logEvent(text: String) {
        log?.event(text)
    }

    fun clearTerminal() {
        _terminal.value = emptyList()
    }

    private suspend fun sendFromTerminal(command: String, elm: ElmLink?, timeoutMs: Long? = null) {
        val id = entryIds.incrementAndGet()
        _terminal.update { (it + TerminalEntry(id, command)).takeLast(MAX_TERMINAL) }
        val entry = when {
            elm != null -> elm.send(command, timeoutMs ?: terminalTimeoutMs(command)).toEntry(id)
            else -> when (val d = ServicePolicy.check(command)) {
                is PolicyDecision.Rejected -> TerminalEntry(id, command, result = "Rejected: ${d.reason}", failed = true)
                PolicyDecision.Allowed -> TerminalEntry(id, command, result = "Not connected", failed = true)
            }
        }
        _terminal.update { list -> list.map { if (it.id == id) entry else it } }
    }

    private fun ElmReply.toEntry(id: Long): TerminalEntry = when (val o = outcome) {
        ElmReply.Outcome.Ok -> TerminalEntry(id, command, lines, "OK", false, elapsedMs)
        ElmReply.Outcome.TimedOut -> TerminalEntry(id, command, lines, "Timed out", true, elapsedMs)
        ElmReply.Outcome.NotConnected -> TerminalEntry(id, command, lines, "Not connected", true)
        is ElmReply.Outcome.Rejected -> TerminalEntry(id, command, lines, "Rejected: ${o.reason}", true)
        is ElmReply.Outcome.WriteFailed -> TerminalEntry(id, command, lines, "Write failed: ${o.reason}", true)
    }

    private suspend fun runSession() {
        pendingReplay?.let { request ->
            pendingReplay = null
            runReplay(request)
            return
        }
        val saved = prefs.current()
        val simulated = saved?.address == SimulatedElm327.ADDRESS
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        val problem = when {
            saved == null -> "Pick an adapter first"
            simulated -> null
            adapter == null -> "This phone has no Bluetooth"
            !hasConnectPermission() -> "Bluetooth permission not granted"
            !adapter.isEnabled -> "Bluetooth is off"
            else -> null
        }
        if (problem != null) {
            _status.value = Status(lastError = problem)
            return
        }
        saved!!
        val device = if (simulated) null else adapter!!.getRemoteDevice(saved.address)
        val knownProfile = profiles.get(saved.address)
        val sessionLog = logStore.open(header(saved, simulated, knownProfile), tag = if (simulated) "sim" else null)
        log = sessionLog
        _frames.value = emptyList()
        _live.value = Live(profile = knownProfile, paused = pausedByUser)
        sessionLog.listener = { line -> _frames.update { (it + line).takeLast(MAX_FRAMES) } }
        _status.value = Status(Phase.CONNECTING, saved.name, sessionId = sessionLog.sessionId, simulated = simulated)
        // One pretend car per session, so its state carries over reconnects.
        val car = if (simulated) SimulatedCar() else null

        var preferred = saved.method
        var failuresInRow = 0
        var attempt = 0
        try {
            while (true) {
                attempt++
                _status.update { it.copy(phase = Phase.CONNECTING, attempt = attempt, retryInS = null) }
                val attemptJob = Job(currentCoroutineContext()[Job])
                val attemptScope = CoroutineScope(currentCoroutineContext() + attemptJob)
                val order = SocketMethod.order(preferred)
                val bt = device?.let {
                    BluetoothSppTransport(adapter!!, it, order, granted(Manifest.permission.BLUETOOTH_SCAN), attemptScope, sessionLog::event)
                }
                val raw: ObdTransport = bt ?: SimulatedElm327(attemptScope, car!!)
                transport = raw
                try {
                    val logging = LoggingTransport(raw, sessionLog, attemptScope)
                    val elm = ElmLink(logging, attemptScope, onEvent = sessionLog::event)
                    sessionLog.event(
                        "connect attempt $attempt: ${saved.name} ${saved.address}" +
                            if (bt != null) ", order ${order.joinToString(",")}" else "",
                    )
                    logging.connect()
                    val method = bt?.connectedWith
                    if (logging.state.value is TransportState.Connected && (bt == null || method != null)) {
                        if (method != null) {
                            preferred = method
                            prefs.rememberMethod(saved.address, method)
                        }
                        failuresInRow = 0
                        link = elm
                        startLiveData(elm, saved.address, attemptScope, sessionLog)
                        _status.update {
                            it.copy(phase = Phase.CONNECTED, method = method?.label ?: "simulated", lastError = null)
                        }
                        val end = logging.state.first { it !is TransportState.Connected }
                        _status.update { it.copy(lastError = (end as? TransportState.Failed)?.reason ?: "Disconnected") }
                    } else {
                        val reason = (logging.state.value as? TransportState.Failed)?.reason ?: "Connect failed"
                        _status.update { it.copy(lastError = reason) }
                    }
                } finally {
                    endAttempt(raw, attemptJob)
                }
                failuresInRow++
                val wait = BACKOFF_S[minOf(failuresInRow, BACKOFF_S.size) - 1]
                sessionLog.event("retrying in $wait s")
                for (s in wait downTo 1) {
                    _status.update { it.copy(phase = Phase.WAITING_TO_RETRY, retryInS = s) }
                    delay(1_000)
                }
            }
        } finally {
            closeSession(sessionLog)
        }
    }

    /** One pass through a recorded log; the session ends when the recording does. */
    private suspend fun runReplay(request: ReplayRequest) {
        val source = logStore.sessions().firstOrNull { it.id == request.sessionId }
        if (source == null) {
            _status.value = Status(lastError = "Log ${request.sessionId} not found")
            return
        }
        val recording = withContext(Dispatchers.IO) { runCatching { RecordedSession.read(source.files) } }.getOrElse { e ->
            _status.value = Status(lastError = "Can't read ${request.sessionId}: ${e.message}")
            return
        }
        val speedText = ReplayTransport.formatSpeed(request.speed)
        val sessionLog = logStore.open(replayHeader(request, recording), tag = "replay")
        log = sessionLog
        _frames.value = emptyList()
        _live.value = Live(paused = pausedByUser)
        sessionLog.listener = { line -> _frames.update { (it + line).takeLast(MAX_FRAMES) } }
        _status.value = Status(
            Phase.CONNECTING, "Replay of ${request.sessionId}", sessionId = sessionLog.sessionId,
            simulated = recording.simulated, replayOf = request.sessionId, replayProgress = 0.0, attempt = 1,
        )
        try {
            val attemptJob = Job(currentCoroutineContext()[Job])
            val scope = CoroutineScope(currentCoroutineContext() + attemptJob)
            val replay = ReplayTransport(recording, scope, request.speed, onEvent = sessionLog::event)
            transport = replay
            sessionClock = replay::recordedNow
            try {
                val logging = LoggingTransport(replay, sessionLog, scope)
                val elm = ElmLink(logging, scope, onEvent = sessionLog::event, clock = replay::recordedNow)
                sessionLog.event(
                    "replay of ${request.sessionId} at $speedText: ${recording.exchanges.size} commands, " +
                        "${((recording.endMs ?: 0) - (recording.startMs ?: 0)) / 1000} s recorded" +
                        if (recording.simulated) ", recorded from the demo adapter (invented values)" else "",
                )
                logging.connect()
                if (logging.state.value is TransportState.Connected) {
                    link = elm
                    startLiveData(elm, null, scope, sessionLog, replay::recordedNow)
                    _status.update { it.copy(phase = Phase.CONNECTED, method = "replay $speedText", lastError = null) }
                    scope.launch { replay.progress.collect { p -> _status.update { it.copy(replayProgress = p) } } }
                    val end = logging.state.first { it !is TransportState.Connected }
                    val reason = (end as? TransportState.Failed)?.reason
                    _status.update { it.copy(lastError = if (reason == ReplayTransport.END_REASON) "Replay finished" else reason ?: "Stopped") }
                } else {
                    _status.update { it.copy(lastError = (logging.state.value as? TransportState.Failed)?.reason ?: "Replay failed") }
                }
            } finally {
                endAttempt(replay, attemptJob)
            }
        } finally {
            closeSession(sessionLog, keepError = true)
        }
    }

    private suspend fun endAttempt(raw: ObdTransport, attemptJob: Job) {
        link = null
        session = null
        _activeSession.value = null
        poller = null
        transport = null
        _live.update { it.copy(sessionState = null, pollState = null) }
        withContext(NonCancellable) { runCatching { raw.disconnect() } }
        attemptJob.cancel()
    }

    private fun closeSession(sessionLog: RawFrameLog, keepError: Boolean = false) {
        sessionLog.event("session closed")
        sessionLog.close()
        log = null
        sessionClock = null
        _status.update {
            Status(
                adapterName = it.adapterName,
                lastError = if (it.phase == Phase.CONNECTED && !keepError) null else it.lastError,
                sessionId = it.sessionId,
                simulated = it.simulated,
                replayOf = it.replayOf,
                replayProgress = it.replayProgress,
            )
        }
    }

    /** Builds the session and poller for one connected attempt and mirrors their state into [live]. */
    /** [profileKey] is the adapter address whose saved profile is used and updated; null for a replay. */
    private suspend fun startLiveData(
        elm: ElmLink,
        profileKey: String?,
        scope: CoroutineScope,
        sessionLog: RawFrameLog,
        clock: () -> Long = System::currentTimeMillis,
    ) {
        val elmSession = ElmSession(
            elm,
            knownProfile = profileKey?.let { profiles.get(it) },
            onProfile = { p -> if (profileKey != null) appScope.launch { profiles.save(profileKey, p) } },
            onEvent = sessionLog::event,
            clock = clock,
        )
        val livePoller = LivePoller(elmSession, catalog, clock, onEvent = sessionLog::event)
        livePoller.setPaused(pausedByUser)
        session = elmSession
        poller = livePoller
        _activeSession.value = elmSession

        fun <T> mirror(flow: Flow<T>, apply: Live.(T) -> Live) =
            scope.launch { flow.collect { value -> _live.update { it.apply(value) } } }
        mirror(elmSession.state) { copy(sessionState = it) }
        mirror(elmSession.profile) { copy(profile = it) }
        mirror(livePoller.state) { copy(pollState = it) }
        // Keep the last values across a reconnect; the screens show their age.
        mirror(livePoller.readings) { copy(readings = readings + it) }
        mirror(livePoller.engineRunning) { copy(engineRunning = it ?: engineRunning) }
        mirror(livePoller.stats) { copy(stats = it) }
        mirror(livePoller.support) { copy(support = it ?: support) }
        mirror(livePoller.isPaused) { copy(paused = it) }
        scope.launch(start = CoroutineStart.UNDISPATCHED) { livePoller.fresh.collect { _readings.emit(it) } }
        scope.launch { livePoller.run() }
    }

    private fun header(saved: SavedAdapter, simulated: Boolean, profile: AdapterProfile?): List<Pair<String, String>> {
        val pkg = context.packageManager.getPackageInfo(context.packageName, 0)
        return buildList {
            add("app" to "${pkg.packageName} ${pkg.versionName} (${pkg.longVersionCode})")
            add("phone" to "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
            add("android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), build ${Build.DISPLAY}")
            if (simulated) {
                add("adapter" to "${SimulatedElm327.NAME}: SIMULATED, every value is invented, not from a car")
            } else {
                add("adapter" to "${saved.name} ${saved.address}")
            }
            add("adapter profile" to (profile?.summary() ?: "not probed yet (see the EV probe lines)"))
            add("protocol" to (profile?.protocol?.let { "$it (saved; see ATDPN in this log)" } ?: "unknown (see ATDPN in this log)"))
        }
    }

    private fun replayHeader(request: ReplayRequest, recording: RecordedSession): List<Pair<String, String>> {
        val pkg = context.packageManager.getPackageInfo(context.packageName, 0)
        return buildList {
            add("app" to "${pkg.packageName} ${pkg.versionName} (${pkg.longVersionCode})")
            add("phone" to "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
            add("android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), build ${Build.DISPLAY}")
            add("adapter" to "REPLAY of ${request.sessionId} at ${ReplayTransport.formatSpeed(request.speed)}, not a live adapter")
            add("replayed adapter" to (recording.header["adapter"] ?: "unknown"))
            add("replayed app" to (recording.header["app"] ?: "unknown"))
            add("adapter profile" to "probed again against the recording")
        }
    }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    companion object {
        val BACKOFF_S = intArrayOf(1, 2, 5, 10)
        const val MAX_FRAMES = 500
        const val MAX_TERMINAL = 300

        /**
         * The adapter check, in order. No `ATZ`: the v1.5 clone sometimes doesn't answer it from the
         * terminal (car log 2026-12-09), and `ATI` gives the same banner.
         */
        /**
         * M4 discovery: every Toyota mode 21 local identifier, once. Mode 21 only reads. This clone
         * ignores ATSH, so the requests go out broadcast and each ECU that knows an identifier
         * answers with its own header (7E8 engine, 7EA hybrid); 7F 21 12 means "not supported".
         */
        val MODE21_SWEEP = (0x01..0xFF).map { "21%02X".format(it) }
        const val SWEEP_TIMEOUT_MS = 2_000L

        val M1_TEST = listOf("ATI", "AT@1", "ATRV", "ATDPN", "0100", "0142")

        /**
         * Can this adapter reach one ECU? The clone said OK to ATSH/ATCRA and changed nothing (car log
         * 2026-12-09). Tries the header with and without spaces, the CAN filter and mask instead of
         * ATCRA, then the Toyota service 21 blocks for M4, addressed and broadcast. All read-only;
         * the last `0100` shows both ECUs answer again; the session re-initialises afterwards.
         */
        val ADDRESSING_TEST = listOf(
            "ATSH7E0", "0100",
            "ATSH 7E0", "0100",
            "ATSH7DF", "ATCF7E8", "ATCM7FF", "0100",
            "ATAR", "ATSH7E0", "2101",
            "ATSH7E2", "2181", "2187", "2198",
            "ATSH7DF", "2181", "2101",
            // Open the mask again (it would hide 7EA) and back to defaults before the re-init.
            "ATCM000", "ATD", "0100",
        )

        /**
         * Terminal commands get more room than the spec's 1.5 s: the first OBD request after
         * ATSP0 runs a protocol search, which can take several seconds on a clone.
         */
        fun terminalTimeoutMs(command: String): Long {
            val c = command.filterNot { it.isWhitespace() }.uppercase()
            return if (c.startsWith("AT")) ElmLink.defaultTimeoutMs(c) else 10_000L
        }
    }
}
