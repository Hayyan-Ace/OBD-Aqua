package com.example.obd_aqua.elm

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the poller needs from a session; [ElmSession] is the real one. */
interface ObdRequester {
    /** The request header the adapter currently uses (`7DF` after init). */
    val currentHeader: String

    /** Goes up each time the adapter is initialised again; supported-PID discovery must be redone. */
    val generation: Int

    /** Initialises the adapter and wakes the bus if needed. False while the car does not answer. */
    suspend fun ensureReady(): Boolean

    suspend fun request(header: String, request: String, timeoutMs: Long = ElmLink.OBD_TIMEOUT_MS): ObdResult

    /** The car stopped answering: wake the bus again before the next request. */
    fun markBusLost()
}

/**
 * An initialised ELM327 on top of [ElmLink]: runs the init sequence, wakes the bus, probes the
 * adapter once ([AdapterProfile]), switches request headers and filters replies by ECU.
 *
 * Everything goes through one lock, so the debug terminal can take the adapter for a while with
 * [exclusive] without the poller interleaving commands.
 */
class ElmSession(
    private val link: ElmLink,
    knownProfile: AdapterProfile?,
    private val onProfile: (AdapterProfile) -> Unit = {},
    private val onEvent: (String) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) : ObdRequester {

    enum class State { INITIALIZING, WAITING_FOR_CAR, PROBING, READY }

    private val lock = Mutex()
    private val _state = MutableStateFlow(State.INITIALIZING)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _profile = MutableStateFlow(knownProfile)
    val profile: StateFlow<AdapterProfile?> = _profile.asStateFlow()

    @Volatile private var needsInit = true
    @Volatile private var busAwake = false
    @Volatile private var probeRequested = false
    @Volatile var headersOn = false
        private set
    @Volatile override var currentHeader = DEFAULT_HEADER
        private set
    @Volatile override var generation = 0
        private set
    private var currentFilter: String? = null
    private var pinnedProtocol: String? = null
    private var wakeFailures = 0
    private var lastDpn: String? = null

    override suspend fun ensureReady(): Boolean = lock.withLock {
        if (needsInit) runInit()
        if (!busAwake && !wakeBus()) {
            _state.value = State.WAITING_FOR_CAR
            return@withLock false
        }
        if (_profile.value?.entries.isNullOrEmpty() || probeRequested) runProbe()
        _state.value = State.READY
        true
    }

    override fun markBusLost() {
        busAwake = false
    }

    /** Re-initialise before the next request, e.g. after the terminal sent `ATZ` or `ATH0`. */
    fun markNeedsInit() {
        needsInit = true
    }

    /** Probe again on the next [ensureReady]. */
    fun requestProbe() {
        probeRequested = true
    }

    /** Runs [block] with the adapter to itself; the poller waits. */
    suspend fun <T> exclusive(block: suspend (ElmLink) -> T): T = lock.withLock { block(link) }

    override suspend fun request(header: String, request: String, timeoutMs: Long): ObdResult =
        lock.withLock { requestLocked(header, request, timeoutMs) }

    private suspend fun requestLocked(header: String, request: String, timeoutMs: Long): ObdResult {
        if (needsInit) return ObdResult.NotReady
        if (!selectHeader(header)) return ObdResult.Error(ElmError.UNKNOWN_COMMAND, "ATSH$header")
        var pendingRetries = 0
        while (true) {
            val result = filterByEcu(header, ObdResponse.parse(link.send(request, timeoutMs), headersOn))
            if (result !is ObdResult.Messages) return result
            val rest = result.messages.filterNot { it.isResponsePending }
            if (rest.size == result.messages.size) return result
            if (rest.isNotEmpty()) return result.copy(messages = rest)
            if (pendingRetries >= MAX_PENDING_RETRIES) {
                onEvent("'$request': still 'response pending' after $pendingRetries retries")
                return ObdResult.Error(ElmError.NO_DATA, "7F response pending, no final answer")
            }
            pendingRetries++
            onEvent("'$request': response pending (7F xx 78), asking again ($pendingRetries)")
            delay(PENDING_RETRY_DELAY_MS)
        }
    }

    /**
     * Service 04 to every ECU: clears stored and pending codes, freeze frames and readiness.
     * The only path that sends `04`; call it only from a user action that was confirmed in a dialog.
     */
    suspend fun clearCodes(userConfirmed: Boolean): ObdResult = lock.withLock {
        if (!userConfirmed) return@withLock ObdResult.LinkFailure(ElmReply.Outcome.Rejected("clear codes needs a confirmed user action"))
        if (needsInit) return@withLock ObdResult.NotReady
        if (!selectHeader(DEFAULT_HEADER)) return@withLock ObdResult.Error(ElmError.UNKNOWN_COMMAND, "ATSH$DEFAULT_HEADER")
        onEvent("clear codes (service 04) requested by the user")
        val reply = link.send("04", ElmLink.OBD_TIMEOUT_MS, clearCodesConfirmed = true)
        val result = ObdResponse.parse(reply, headersOn)
        onEvent("clear codes result: ${describe(result)}")
        result
    }

    private suspend fun runInit() {
        _state.value = State.INITIALIZING
        generation++
        busAwake = false
        wakeFailures = 0
        onEvent("init start (generation $generation)")
        val reset = link.send("ATZ")
        val banner = reset.lines.lastOrNull { "ELM" in it.uppercase() }
        onEvent("init: ATZ -> ${banner ?: reset.lines.joinToString(" | ").ifEmpty { reset.outcome.toString() }}")
        for (cmd in listOf("ATE0", "ATL0", "ATS0")) expectOk(cmd)
        headersOn = expectOk("ATH1")
        if (!headersOn) onEvent("init: ATH1 not accepted; replies cannot be attributed to an ECU")
        if (!expectOk("ATAT1")) expectOk("ATST32")

        pinnedProtocol = _profile.value?.pinnableProtocol
        val pinned = pinnedProtocol
        if (pinned != null && !expectOk("ATSP$pinned")) pinnedProtocol = null
        if (pinnedProtocol == null) expectOk("ATSP0")
        expectOk("ATCAF1")
        currentHeader = DEFAULT_HEADER
        currentFilter = null
        needsInit = false
        onEvent("init done: headers ${if (headersOn) "on" else "off"}, protocol ${pinnedProtocol?.let { "pinned $it" } ?: "auto"}")
    }

    private suspend fun wakeBus(): Boolean {
        _state.value = State.WAITING_FOR_CAR
        val result = ObdResponse.parse(link.send("0100", WAKE_TIMEOUT_MS), headersOn)
        val answered = result is ObdResult.Messages && result.messages.any { it.payload.firstOrNull() == 0x41.toByte() }
        if (answered) {
            busAwake = true
            wakeFailures = 0
            val dpn = link.send("ATDPN").lines.firstOrNull()?.trim()
            onEvent("bus awake, protocol ${dpn ?: "unknown"}")
            if (dpn != null && dpn != "?") {
                lastDpn = dpn
                val known = _profile.value
                if (known != null && known.protocol != dpn) updateProfile(known.copy(protocol = dpn))
            }
            return true
        }
        wakeFailures++
        onEvent("bus wake failed ($wakeFailures): ${describe(result)}")
        if (pinnedProtocol != null && wakeFailures >= WAKE_FAILURES_BEFORE_AUTO) {
            onEvent("pinned protocol $pinnedProtocol is not answering; switching to auto-detect")
            expectOk("ATSP0")
            pinnedProtocol = null
        }
        return false
    }

    private suspend fun runProbe() {
        _state.value = State.PROBING
        onEvent("probe start")
        val entries = PROBE.map { cmd ->
            val reply = link.send(cmd)
            val text = reply.lines.joinToString(" | ")
            val outcome = when {
                reply.outcome == ElmReply.Outcome.TimedOut -> ProbeOutcome.TIMED_OUT
                reply.outcome != ElmReply.Outcome.Ok -> ProbeOutcome.FAILED
                reply.lines.any { it.trim() == "?" } -> ProbeOutcome.REJECTED
                reply.lines.any { it.trim().equals("OK", ignoreCase = true) } -> ProbeOutcome.OK
                else -> ProbeOutcome.ANSWERED
            }
            onEvent("probe $cmd -> $outcome${if (text.isNotEmpty()) " ($text)" else ""}")
            ProbeEntry(cmd, outcome, text)
        }
        // The probe changed the header and filter; put them back.
        expectOk("ATSH$DEFAULT_HEADER")
        currentHeader = DEFAULT_HEADER
        currentFilter = null

        fun answer(cmd: String) = entries.firstOrNull { it.command == cmd && it.outcome == ProbeOutcome.ANSWERED }?.reply
        val dpn = answer("ATDPN") ?: lastDpn ?: _profile.value?.protocol
        probeRequested = false
        updateProfile(
            AdapterProfile(
                firmware = answer("ATI"),
                firmwareDetail = answer("AT@1"),
                protocol = dpn,
                entries = entries,
                probedAtMs = clock(),
            ),
        )
    }

    private fun updateProfile(profile: AdapterProfile) {
        _profile.value = profile
        onEvent("adapter profile: ${profile.summary()}")
        onProfile(profile)
    }

    private suspend fun selectHeader(header: String): Boolean {
        if (header == currentHeader) return true
        if (!expectOk("ATSH$header")) return false
        currentHeader = header
        if (_profile.value?.craSupported == true) {
            val want = responseIdFor(header)
            if (want != currentFilter && expectOk(if (want == null) "ATCRA" else "ATCRA$want")) currentFilter = want
        }
        return true
    }

    /** Physical requests (`7E0`–`7E7`) only accept the matching response id; others pass through. */
    private fun filterByEcu(header: String, result: ObdResult): ObdResult {
        val want = responseIdFor(header) ?: return result
        if (result !is ObdResult.Messages) return result
        val mine = result.messages.filter { it.ecu == null || it.ecu == want }
        if (mine.size == result.messages.size) return result
        val others = result.messages.filterNot { it in mine }.map { it.toString() }
        if (mine.isEmpty()) return ObdResult.Error(ElmError.NO_DATA, "only other ECUs answered: $others")
        return result.copy(messages = mine, warnings = result.warnings + others.map { "ignored reply from another ECU: $it" })
    }

    private suspend fun expectOk(command: String): Boolean {
        val reply = link.send(command)
        val ok = reply.outcome == ElmReply.Outcome.Ok && reply.lines.any { it.trim().equals("OK", ignoreCase = true) }
        if (!ok) onEvent("'$command' not accepted: ${reply.lines.joinToString(" | ").ifEmpty { reply.outcome.toString() }}")
        return ok
    }

    private fun describe(result: ObdResult): String = when (result) {
        is ObdResult.Error -> result.error.text
        is ObdResult.LinkFailure -> result.outcome.toString()
        is ObdResult.Messages -> result.messages.joinToString()
        is ObdResult.Unparsed -> "unparsed: ${result.lines}"
        ObdResult.NotReady -> "not ready"
    }

    companion object {
        const val DEFAULT_HEADER = "7DF"
        /** The first `0100` after `ATSP0` runs a protocol search that can take seconds on a clone. */
        const val WAKE_TIMEOUT_MS = 10_000L
        const val MAX_PENDING_RETRIES = 3
        const val PENDING_RETRY_DELAY_MS = 200L
        const val WAKE_FAILURES_BEFORE_AUTO = 3

        /** The capability probe from the spec, in order. */
        val PROBE = listOf("ATI", "AT@1", "ATRV", "ATDPN", "ATSH7E2", "ATCRA7EA", "ATCRA", "ATST32", "ATAT1", "ATS0")

        /** `7E0` → `7E8`; null for broadcast or non-OBD headers (no filter). */
        fun responseIdFor(header: String): String? {
            val id = header.toIntOrNull(16) ?: return null
            return if (header.length == 3 && id in 0x7E0..0x7E7) "%03X".format(id + 8) else null
        }

        private val READ_ONLY_AT = setOf("RV", "I", "@1", "@2", "DP", "DPN", "CS", "RD", "PPS", "IGN", "KW", "BD")

        /** True for AT commands that change adapter settings, after which the session must re-initialise. */
        fun changesAdapterState(command: String): Boolean {
            val c = command.filterNot { it.isWhitespace() }.uppercase()
            return c.startsWith("AT") && c.removePrefix("AT") !in READ_ONLY_AT
        }
    }
}
