package com.example.obd_aqua.session

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.obd_aqua.bluetooth.AdapterPrefs
import com.example.obd_aqua.bluetooth.BluetoothSppTransport
import com.example.obd_aqua.bluetooth.SavedAdapter
import com.example.obd_aqua.bluetooth.SocketMethod
import com.example.obd_aqua.di.ApplicationScope
import com.example.obd_aqua.elm.ElmLink
import com.example.obd_aqua.elm.ElmReply
import com.example.obd_aqua.elm.PolicyDecision
import com.example.obd_aqua.elm.ServicePolicy
import com.example.obd_aqua.transport.TransportState
import com.example.obd_aqua.transport.log.LoggingTransport
import com.example.obd_aqua.transport.log.RawFrameLog
import com.example.obd_aqua.transport.log.SessionLogStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
 * Owns the adapter connection for the whole app: one session log per Connect press,
 * reconnects with backoff (1, 2, 5, 10 s) until Disconnect, and a terminal on top of [ElmLink].
 */
@Singleton
class ConnectionManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefs: AdapterPrefs,
    private val logStore: SessionLogStore,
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

    private val _frames = MutableStateFlow<List<String>>(emptyList())
    /** The newest raw log lines of the current session, oldest first. */
    val frames: StateFlow<List<String>> = _frames.asStateFlow()

    private val _terminal = MutableStateFlow<List<TerminalEntry>>(emptyList())
    val terminal: StateFlow<List<TerminalEntry>> = _terminal.asStateFlow()

    @Volatile private var link: ElmLink? = null
    @Volatile private var log: RawFrameLog? = null
    @Volatile private var transport: BluetoothSppTransport? = null
    private var sessionJob: Job? = null
    private val terminalOrder = Mutex()
    private val entryIds = AtomicLong()

    fun hasConnectPermission(): Boolean = granted(Manifest.permission.BLUETOOTH_CONNECT)

    fun connect() {
        if (sessionJob?.isActive == true) return
        sessionJob = appScope.launch { runSession() }
    }

    fun disconnect() {
        // Closing the socket from here aborts a blocking connect() right away.
        transport?.let { t -> appScope.launch(Dispatchers.IO) { t.disconnect() } }
        sessionJob?.cancel()
    }

    /** Sends one terminal command. Commands run in the order given, one at a time. */
    fun runTerminal(command: String) = runSequence(listOf(command))

    fun runSequence(commands: List<String>, label: String? = null) {
        val cmds = commands.map { it.trim() }.filter { it.isNotEmpty() }
        if (cmds.isEmpty()) return
        appScope.launch {
            terminalOrder.withLock {
                label?.let { log?.event("terminal sequence start: $it") }
                for (cmd in cmds) sendFromTerminal(cmd)
                label?.let { log?.event("terminal sequence end: $it") }
            }
        }
    }

    fun clearTerminal() {
        _terminal.value = emptyList()
    }

    private suspend fun sendFromTerminal(command: String) {
        val id = entryIds.incrementAndGet()
        _terminal.update { (it + TerminalEntry(id, command)).takeLast(MAX_TERMINAL) }
        val elm = link
        val entry = when {
            elm != null -> elm.send(command, terminalTimeoutMs(command)).toEntry(id)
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
        val saved = prefs.current()
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        val problem = when {
            saved == null -> "Pick an adapter first"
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
        val device = adapter!!.getRemoteDevice(saved.address)
        val sessionLog = logStore.open(header(saved))
        log = sessionLog
        _frames.value = emptyList()
        sessionLog.listener = { line -> _frames.update { (it + line).takeLast(MAX_FRAMES) } }
        _status.value = Status(Phase.CONNECTING, saved.name, sessionId = sessionLog.sessionId)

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
                val bt = BluetoothSppTransport(
                    adapter, device, order, granted(Manifest.permission.BLUETOOTH_SCAN), attemptScope, sessionLog::event,
                )
                transport = bt
                try {
                    val logging = LoggingTransport(bt, sessionLog, attemptScope)
                    val elm = ElmLink(logging, attemptScope, onEvent = sessionLog::event)
                    sessionLog.event("connect attempt $attempt: ${saved.name} ${saved.address}, order ${order.joinToString(",")}")
                    logging.connect()
                    val method = bt.connectedWith
                    if (logging.state.value is TransportState.Connected && method != null) {
                        preferred = method
                        prefs.rememberMethod(saved.address, method)
                        failuresInRow = 0
                        link = elm
                        _status.update { it.copy(phase = Phase.CONNECTED, method = method.label, lastError = null) }
                        val end = logging.state.first { it !is TransportState.Connected }
                        _status.update { it.copy(lastError = (end as? TransportState.Failed)?.reason ?: "Disconnected") }
                    } else {
                        val reason = (logging.state.value as? TransportState.Failed)?.reason ?: "Connect failed"
                        _status.update { it.copy(lastError = reason) }
                    }
                } finally {
                    link = null
                    transport = null
                    withContext(NonCancellable) { runCatching { bt.disconnect() } }
                    attemptJob.cancel()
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
            sessionLog.event("session closed")
            sessionLog.close()
            log = null
            _status.update {
                Status(
                    adapterName = it.adapterName,
                    lastError = if (it.phase == Phase.CONNECTED) null else it.lastError,
                    sessionId = it.sessionId,
                )
            }
        }
    }

    private fun header(saved: SavedAdapter): List<Pair<String, String>> {
        val pkg = context.packageManager.getPackageInfo(context.packageName, 0)
        return listOf(
            "app" to "${pkg.packageName} ${pkg.versionName} (${pkg.longVersionCode})",
            "phone" to "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})",
            "android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), build ${Build.DISPLAY}",
            "adapter" to "${saved.name} ${saved.address}",
            "adapter profile" to "not probed (probe arrives in M2)",
            "protocol" to "unknown (see ATDPN in this log)",
        )
    }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    companion object {
        val BACKOFF_S = intArrayOf(1, 2, 5, 10)
        const val MAX_FRAMES = 500
        const val MAX_TERMINAL = 300

        /** The M1 car test, in order. */
        val M1_TEST = listOf("ATZ", "ATI", "AT@1", "ATRV", "ATSP0", "0100", "ATDPN")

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
