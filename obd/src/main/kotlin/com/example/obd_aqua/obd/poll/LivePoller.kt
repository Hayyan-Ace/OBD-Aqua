package com.example.obd_aqua.obd.poll

import com.example.obd_aqua.elm.ElmError
import com.example.obd_aqua.elm.ElmReply
import com.example.obd_aqua.elm.ObdRequester
import com.example.obd_aqua.elm.ObdResult
import com.example.obd_aqua.obd.catalog.SignalCatalog
import com.example.obd_aqua.obd.catalog.SignalDefinition
import com.example.obd_aqua.obd.mode01.PidSupport
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first

/** One decoded value. */
data class Reading(
    val signalId: String,
    val value: Double,
    val unit: String,
    val timestampMs: Long,
    /** CAN id that answered, or null with headers off. */
    val ecu: String?,
    /** Engine state when read (RPM > 0), or null before the first RPM reading. */
    val engineRunning: Boolean?,
    /** An engine-only signal read while the engine was not known to run: show it, never baseline it. */
    val engineGated: Boolean,
    /** Inside the catalog's min/max. */
    val inRange: Boolean,
)

data class PollStats(
    val requestsPerSecond: Double = 0.0,
    val total: Long = 0,
    val ok: Long = 0,
    val noData: Long = 0,
    val timeouts: Long = 0,
    val errors: Long = 0,
    val averageLatencyMs: Double = 0.0,
    /** Achieved rate per request (`7DF:010C` → 2.9 Hz) over the last [LivePoller.RATE_WINDOW_MS]. */
    val ratesHz: Map<String, Double> = emptyMap(),
    val lastError: String? = null,
)

/**
 * The live data loop: makes the session ready, reads the supported-PID bitmaps, then polls the
 * catalog's signals through [PollScheduler] and publishes [readings]. Runs until cancelled.
 */
class LivePoller(
    private val requester: ObdRequester,
    private val catalog: SignalCatalog,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onEvent: (String) -> Unit = {},
    private val scheduler: PollScheduler = PollScheduler(),
) {
    enum class State { STARTING, WAITING_FOR_CAR, DISCOVERING, POLLING, PAUSED }

    private val _state = MutableStateFlow(State.STARTING)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _readings = MutableStateFlow<Map<String, Reading>>(emptyMap())
    val readings: StateFlow<Map<String, Reading>> = _readings.asStateFlow()

    private val _fresh = MutableSharedFlow<List<Reading>>(extraBufferCapacity = FRESH_BUFFER)
    /** Every batch of new readings as decoded, for recording (unlike [readings], never conflated). */
    val fresh: SharedFlow<List<Reading>> = _fresh.asSharedFlow()

    private val _support = MutableStateFlow<PidSupport?>(null)
    val support: StateFlow<PidSupport?> = _support.asStateFlow()

    private val _stats = MutableStateFlow(PollStats())
    val stats: StateFlow<PollStats> = _stats.asStateFlow()

    private val _engineRunning = MutableStateFlow<Boolean?>(null)
    val engineRunning: StateFlow<Boolean?> = _engineRunning.asStateFlow()

    private val paused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = paused.asStateFlow()

    private val completions = ArrayDeque<Long>()
    private val perRequest = mutableMapOf<String, ArrayDeque<Long>>()
    private var latencyTotalMs = 0L

    fun setPaused(value: Boolean) {
        paused.value = value
    }

    fun setBoost(signalIds: Set<String>) = scheduler.setBoost(signalIds)

    suspend fun run() {
        var generation = -1
        var failuresInRow = 0
        while (true) {
            if (paused.value) {
                _state.value = State.PAUSED
                paused.first { !it }
                continue
            }
            if (!requester.ensureReady()) {
                _state.value = State.WAITING_FOR_CAR
                delay(WAIT_FOR_CAR_MS)
                continue
            }
            if (generation != requester.generation || _support.value == null) {
                _state.value = State.DISCOVERING
                val support = PidSupport.discover(requester)
                if (support == null) {
                    onEvent("supported-PID discovery got no answer; waking the bus again")
                    requester.markBusLost()
                    continue
                }
                _support.value = support
                generation = requester.generation
                scheduler.setItems(PollScheduler.itemsFor(catalog.signals) { isSupported(it, support) })
                failuresInRow = 0
                onEvent(
                    "supported PIDs: " + support.byEcu.entries.joinToString("; ") { (ecu, pids) ->
                        "$ecu ${pids.joinToString(" ") { "%02X".format(it) }}"
                    } + " | polling " + scheduler.items.joinToString(" ") { it.request },
                )
            }

            _state.value = State.POLLING
            val now = clock()
            val item = scheduler.next(now, requester.currentHeader)
            if (item == null) {
                val due = scheduler.nextDueAt() ?: (now + IDLE_WAIT_MS)
                delay((due - now).coerceIn(MIN_WAIT_MS, IDLE_WAIT_MS))
                continue
            }
            scheduler.markPolled(item, now)
            val result = requester.request(item.header, item.request, expectedResponses = expectedResponses(item))
            val done = clock()
            record(item, result, done - now, done)
            when (result) {
                is ObdResult.Messages -> {
                    failuresInRow = 0
                    publish(item, result, done)
                }
                ObdResult.NotReady -> Unit
                else -> {
                    failuresInRow++
                    if (failuresInRow >= FAILURES_BEFORE_BUS_LOST) {
                        onEvent("$failuresInRow requests in a row failed; waking the bus again")
                        requester.markBusLost()
                        failuresInRow = 0
                    }
                }
            }
        }
    }

    /** How many ECUs said they support a broadcast Mode 01 PID; null when unknown. */
    private fun expectedResponses(item: PollScheduler.Item): Int? {
        if (item.header != "7DF" || item.request.length != 4 || !item.request.startsWith("01")) return null
        val pid = item.request.substring(2).toIntOrNull(16) ?: return null
        return _support.value?.ecusFor(pid)?.size?.takeIf { it > 0 }
    }

    private fun publish(item: PollScheduler.Item, result: ObdResult.Messages, now: Long) {
        val messages = result.messages.filterNot { it.isNegative }.sortedBy { it.ecu ?: "~" }
        val fresh = mutableMapOf<String, Reading>()
        for (def in item.signals) {
            var value: Double? = null
            var ecu: String? = null
            for (m in messages) {
                value = catalog.decode(def.id, m.payload) ?: continue
                ecu = m.ecu
                break
            }
            if (value == null) continue
            if (def.id == RPM_SIGNAL) {
                _engineRunning.value = value > 0
                scheduler.setEngineRunning(value > 0)
            }
            fresh[def.id] = reading(def, value, ecu, now)
        }
        if (fresh.isNotEmpty()) {
            _readings.value = _readings.value + fresh
            if (!_fresh.tryEmit(fresh.values.toList())) onEvent("reading recorder fell behind; a batch was dropped")
        }
    }

    private fun reading(def: SignalDefinition, value: Double, ecu: String?, now: Long): Reading {
        val running = _engineRunning.value
        return Reading(
            signalId = def.id,
            value = value,
            unit = def.unit,
            timestampMs = now,
            ecu = ecu,
            engineRunning = running,
            engineGated = def.engineRunningOnly && running != true,
            inRange = (def.min == null || value >= def.min) && (def.max == null || value <= def.max),
        )
    }

    private fun record(item: PollScheduler.Item, result: ObdResult, latencyMs: Long, now: Long) {
        completions.addLast(now)
        while (completions.isNotEmpty() && completions.first() < now - RATE_WINDOW_MS) completions.removeFirst()
        val times = perRequest.getOrPut(item.key) { ArrayDeque() }
        times.addLast(now)
        while (times.isNotEmpty() && times.first() < now - RATE_WINDOW_MS) times.removeFirst()
        latencyTotalMs += latencyMs

        val s = _stats.value
        val total = s.total + 1
        val error = when (result) {
            is ObdResult.Messages, ObdResult.NotReady -> null
            is ObdResult.Error -> "${item.request}: ${result.error.text}"
            is ObdResult.LinkFailure -> "${item.request}: ${result.outcome}"
            is ObdResult.Unparsed -> "${item.request}: unparsed ${result.lines.take(2)}"
        }
        val window = RATE_WINDOW_MS / 1000.0
        _stats.value = s.copy(
            total = total,
            ok = s.ok + if (result is ObdResult.Messages) 1 else 0,
            noData = s.noData + if (result is ObdResult.Error && result.error == ElmError.NO_DATA) 1 else 0,
            timeouts = s.timeouts + if ((result as? ObdResult.LinkFailure)?.outcome == ElmReply.Outcome.TimedOut) 1 else 0,
            errors = s.errors + if (error != null && !(result is ObdResult.Error && result.error == ElmError.NO_DATA) &&
                (result as? ObdResult.LinkFailure)?.outcome != ElmReply.Outcome.TimedOut) 1 else 0,
            requestsPerSecond = completions.size / window,
            averageLatencyMs = latencyTotalMs.toDouble() / total,
            ratesHz = perRequest.mapValues { it.value.size / window },
            lastError = error ?: s.lastError,
        )
    }

    companion object {
        const val RPM_SIGNAL = "rpm"
        const val WAIT_FOR_CAR_MS = 3_000L
        const val IDLE_WAIT_MS = 1_000L
        const val MIN_WAIT_MS = 5L
        const val FAILURES_BEFORE_BUS_LOST = 10
        const val RATE_WINDOW_MS = 10_000L
        const val FRESH_BUFFER = 512

        /** Mode 01 PIDs on the broadcast header are polled only if an ECU reports them; others always. */
        fun isSupported(def: SignalDefinition, support: PidSupport): Boolean {
            if (def.header != "7DF" || def.request.length != 4 || !def.request.startsWith("01")) return true
            return support.isSupported(def.request.substring(2).toInt(16))
        }
    }
}
