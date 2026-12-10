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

    /**
     * [expectedResponses]: how many ECUs are known to answer (from the PID bitmaps). If the adapter
     * understands a response count, a broadcast request returns as soon as that many answered
     * instead of waiting out the reply timeout.
     */
    suspend fun request(
        header: String,
        request: String,
        timeoutMs: Long = ElmLink.OBD_TIMEOUT_MS,
        expectedResponses: Int? = null,
    ): ObdResult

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
    private var headerWarned = false
    private val recentLatency = ArrayDeque<Long>()
    private var slowRecoveries = 0
    private var lastSlowRecoveryMs = Long.MIN_VALUE / 2

    /**
     * Car log 2026-12-09: after a stray frame the clone's adaptive timing settled on waiting ~335 ms
     * after every reply (about 75 ms before) and stayed there. When answered requests stay that slow,
     * first re-send the timing settings, then (if still slow) re-initialise. Each step is logged so
     * the next car log shows which one helps.
     */
    private suspend fun watchLatency(elapsedMs: Long) {
        recentLatency.addLast(elapsedMs)
        if (recentLatency.size > LATENCY_WINDOW) recentLatency.removeFirst()
        if (recentLatency.size < LATENCY_WINDOW) return
        val median = recentLatency.sorted()[LATENCY_WINDOW / 2]
        if (median < SLOW_REPLY_MS) {
            // Fast again: a later slowdown gets the full recovery again, unless it already gave up.
            if (slowRecoveries < 3) slowRecoveries = 0
            return
        }
        if (slowRecoveries >= 3) return
        val now = clock()
        if (now - lastSlowRecoveryMs < SLOW_RECOVERY_INTERVAL_MS) return
        lastSlowRecoveryMs = now
        recentLatency.clear()
        slowRecoveries++
        when (slowRecoveries) {
            1 -> {
                onEvent("replies slow (median $median ms over $LATENCY_WINDOW requests): re-sending ATST32 and ATAT1")
                expectOk("ATST32")
                if (_profile.value?.adaptiveTimingSupported != false) expectOk("ATAT1")
            }
            2 -> {
                onEvent("replies still slow (median $median ms): re-initialising the adapter")
                needsInit = true
            }
            // Neither helped: re-initialising every minute would only cost polling time.
            3 -> onEvent("replies stay slow (median $median ms); leaving the adapter as it is for this session")
            else -> Unit
        }
    }

    override suspend fun ensureReady(): Boolean = lock.withLock {
        if (needsInit) runInit()
        if (!busAwake && !wakeBus()) {
            _state.value = State.WAITING_FOR_CAR
            return@withLock false
        }
        val known = _profile.value
        if (known == null || known.entries.isEmpty() || !known.isCurrent || probeRequested) runProbe()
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

    override suspend fun request(header: String, request: String, timeoutMs: Long, expectedResponses: Int?): ObdResult =
        lock.withLock { requestLocked(header, request, timeoutMs, expectedResponses) }

    private suspend fun requestLocked(header: String, request: String, timeoutMs: Long, expectedResponses: Int? = null): ObdResult {
        if (needsInit) return ObdResult.NotReady
        if (!selectHeader(header)) return ObdResult.Error(ElmError.UNKNOWN_COMMAND, "ATSH$header")
        // The count only makes sense for a broadcast the adapter really sends as one.
        val wire = if (
            expectedResponses != null && expectedResponses in 1..9 && header == DEFAULT_HEADER &&
            _profile.value?.responseCountWorks == true && request.length % 2 == 0
        ) "$request$expectedResponses" else request
        var pendingRetries = 0
        while (true) {
            val reply = link.send(wire, timeoutMs)
            val parsed = ObdResponse.parse(reply, headersOn)
            if (parsed is ObdResult.Messages) watchLatency(reply.elapsedMs)
            val result = filterByEcu(header, parsed)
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
        expectOk("ATCRA")
        currentHeader = DEFAULT_HEADER
        currentFilter = null
        val checks = runEffectChecks()

        fun answer(cmd: String) = entries.firstOrNull { it.command == cmd && it.outcome == ProbeOutcome.ANSWERED }?.reply
        val dpn = answer("ATDPN") ?: lastDpn ?: _profile.value?.protocol
        probeRequested = false
        updateProfile(
            AdapterProfile(
                firmware = answer("ATI"),
                firmwareDetail = answer("AT@1"),
                protocol = dpn,
                entries = entries + checks,
                probedAtMs = clock(),
                version = AdapterProfile.VERSION,
            ),
        )
    }

    /**
     * Checks what header switching, the receive filter and a response count really do, using the
     * ECUs that answer `0100` broadcast. A clone can say OK to `ATSH`/`ATCRA` and change nothing.
     * Needs at least two answering ECUs; with one, header and filter stay [ProbeOutcome.UNTESTED].
     */
    private suspend fun runEffectChecks(): List<ProbeEntry> {
        fun responders(reply: ElmReply): List<String>? =
            (ObdResponse.parse(reply, headersOn) as? ObdResult.Messages)?.messages
                ?.filter { it.payload.size >= 2 && it.payload[0] == 0x41.toByte() && it.payload[1] == 0.toByte() }
                ?.mapNotNull { it.ecu }
        val all = responders(link.send("0100"))
        val entries = mutableListOf<ProbeEntry>()
        fun record(name: String, outcome: ProbeOutcome, detail: String) {
            onEvent("probe $name -> $outcome ($detail)")
            entries += ProbeEntry(name, outcome, detail)
        }
        if (all == null || all.isEmpty() || !headersOn) {
            val why = if (!headersOn) "headers off" else "no answer to 0100"
            record(AdapterProfile.HEADER_TEST, ProbeOutcome.UNTESTED, why)
            record(AdapterProfile.FILTER_TEST, ProbeOutcome.UNTESTED, why)
            record(AdapterProfile.COUNT_TEST, ProbeOutcome.UNTESTED, why)
            return entries
        }
        val engine = "7E8"
        val target = if (engine in all) engine else all.first()
        val physical = "%03X".format(target.toInt(16) - 8)
        if (all.size < 2) {
            record(AdapterProfile.HEADER_TEST, ProbeOutcome.UNTESTED, "only $all answer 0100")
            record(AdapterProfile.FILTER_TEST, ProbeOutcome.UNTESTED, "only $all answer 0100")
        } else {
            val headerOk = expectOk("ATSH$physical")
            val viaHeader = if (headerOk) responders(link.send("0100")) else null
            expectOk("ATSH$DEFAULT_HEADER")
            record(
                AdapterProfile.HEADER_TEST,
                when {
                    !headerOk -> ProbeOutcome.REJECTED
                    viaHeader == null -> ProbeOutcome.FAILED
                    viaHeader.any { it != target } -> ProbeOutcome.IGNORED
                    else -> ProbeOutcome.OK
                },
                "broadcast answered by $all; ATSH$physical answered by ${viaHeader ?: "nothing"}",
            )
            val filterOk = expectOk("ATCRA$target")
            val viaFilter = if (filterOk) responders(link.send("0100")) else null
            expectOk("ATCRA")
            record(
                AdapterProfile.FILTER_TEST,
                when {
                    !filterOk -> ProbeOutcome.REJECTED
                    viaFilter == null -> ProbeOutcome.FAILED
                    viaFilter.any { it != target } -> ProbeOutcome.IGNORED
                    else -> ProbeOutcome.OK
                },
                "ATCRA$target let through ${viaFilter ?: "nothing"}",
            )
        }
        val counted = link.send(AdapterProfile.COUNT_TEST)
        val viaCount = responders(counted)
        record(
            AdapterProfile.COUNT_TEST,
            when {
                counted.lines.any { it.trim() == "?" } -> ProbeOutcome.REJECTED
                viaCount == null -> ProbeOutcome.FAILED
                viaCount.size == 1 && all.size > 1 -> ProbeOutcome.OK
                viaCount.size == 1 -> ProbeOutcome.UNTESTED
                else -> ProbeOutcome.IGNORED
            },
            "answered by ${viaCount ?: counted.lines} in ${counted.elapsedMs} ms",
        )
        return entries
    }

    private fun updateProfile(profile: AdapterProfile) {
        _profile.value = profile
        onEvent("adapter profile: ${profile.summary()}")
        onProfile(profile)
    }

    private suspend fun selectHeader(header: String): Boolean {
        if (header == currentHeader) return true
        if (_profile.value?.headerSwitchWorks == false) {
            // The adapter would say OK and still broadcast: skip the round trip. filterByEcu keeps
            // only the addressed ECU's replies.
            if (!headerWarned) onEvent("adapter ignores ATSH: '$header' requests go out broadcast, replies filtered in software")
            headerWarned = true
            currentHeader = header
            return true
        }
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
        const val LATENCY_WINDOW = 21
        const val SLOW_REPLY_MS = 250L
        const val SLOW_RECOVERY_INTERVAL_MS = 60_000L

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
