package com.example.obd_aqua.transport.replay

import com.example.obd_aqua.transport.ObdTransport
import com.example.obd_aqua.transport.TransportState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Plays a [RecordedSession] back as if it were the adapter.
 *
 * The app's requests won't come in the recorded order (the scheduler runs on its own timing), so
 * each command is answered by time, not by position: a replay clock runs through the recording at
 * [speed] times real time, and a command gets the recorded reply to the same command (under the same
 * CAN header) nearest that moment, preferring the latest one already past. That keeps the values
 * the app sees in step with what the car did at that point of the drive.
 *
 * - An OBD request with no recorded answer within [maxGapMs] of the replay clock gets `NO DATA`,
 *   so a gap in the recording (adapter dropped out) shows as a gap.
 * - An AT command never recorded gets `OK`, like most ELM327 settings commands.
 * - A lone CR (the timeout interrupt) gets `STOPPED` and a prompt.
 * - Replies come after the recorded delay divided by [speed].
 *
 * When the replay clock passes the end of the recording, [state] turns to
 * [TransportState.Failed] with [END_REASON]. [recordedNow] is the replay clock, for timestamps.
 */
class ReplayTransport(
    private val recording: RecordedSession,
    private val scope: CoroutineScope,
    val speed: Double = 1.0,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxGapMs: Long = 30_000,
    private val onEvent: (String) -> Unit = {},
) : ObdTransport {

    private val _state = MutableStateFlow<TransportState>(TransportState.Disconnected)
    override val state: StateFlow<TransportState> = _state.asStateFlow()

    private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 1024)
    override val incoming: Flow<ByteArray> = _incoming.asSharedFlow()

    private val _progress = MutableStateFlow(0.0)
    /** Share of the recording played, 0 to 1. */
    val progress: StateFlow<Double> = _progress.asStateFlow()

    private val byKey: Map<String, List<RecordedSession.Exchange>> =
        recording.exchanges.filter { it.command.isNotEmpty() }.groupBy { keyOf(it.canHeader, it.command) }
    private val recStart = recording.startMs ?: 0L
    private val recEnd = recording.endMs ?: recStart

    private var startedAt = 0L
    private var canHeader = RecordedSession.DEFAULT_HEADER
    private val input = StringBuilder()
    private var replyJob: Job? = null
    private var endJob: Job? = null
    private val reported = mutableSetOf<String>()

    /** Matches by kind, for the log and tests. */
    var answered = 0; private set
    var missing = 0; private set

    init {
        require(speed > 0) { "speed must be positive" }
    }

    /** The moment of the recording being played now (epoch ms of the original drive). */
    fun recordedNow(): Long = recStart + ((clock() - startedAt) * speed).toLong()

    override suspend fun connect() {
        _state.value = TransportState.Connecting
        if (recording.exchanges.isEmpty()) {
            _state.value = TransportState.Failed("the log has no commands to replay")
            return
        }
        startedAt = clock()
        canHeader = RecordedSession.DEFAULT_HEADER
        _state.value = TransportState.Connected("replay at ${formatSpeed(speed)}")
        endJob = scope.launch {
            while (true) {
                val now = recordedNow()
                _progress.value = ((now - recStart).toDouble() / (recEnd - recStart).coerceAtLeast(1)).coerceIn(0.0, 1.0)
                if (now >= recEnd) break
                delay(PROGRESS_STEP_MS)
            }
            onEvent("replay reached the end of the recording ($answered answered, $missing without a recorded answer)")
            replyJob?.cancel()
            _state.value = TransportState.Failed(END_REASON)
        }
    }

    override suspend fun write(bytes: ByteArray) {
        if (_state.value !is TransportState.Connected) throw IOException("replay not connected")
        for (b in bytes) {
            val c = (b.toInt() and 0xFF).toChar()
            if (c == '\r') {
                val command = input.toString().filterNot { it.isWhitespace() }.uppercase()
                input.clear()
                respond(command)
            } else {
                input.append(c)
            }
        }
    }

    override suspend fun disconnect() {
        replyJob?.cancel()
        endJob?.cancel()
        if (_state.value is TransportState.Connected || _state.value == TransportState.Connecting) {
            _state.value = TransportState.Disconnected
        }
    }

    private fun respond(command: String) {
        replyJob?.cancel()
        if (command.isEmpty()) {
            emitLater(0, "STOPPED\r\r>".toByteArray(Charsets.ISO_8859_1))
            return
        }
        val match = find(command)
        val reply: ByteArray
        val afterMs: Long
        if (match != null) {
            answered++
            reply = match.reply
            afterMs = (match.replyAfterMs / speed).toLong()
        } else {
            missing++
            val key = keyOf(canHeader, command)
            if (reported.add(key)) onEvent("replay: no recorded answer for $canHeader $command near this point; answering ${fallback(command).trim('\r', '>')}")
            reply = fallback(command).toByteArray(Charsets.ISO_8859_1)
            afterMs = 0
        }
        // The live app's own header follows its own ATSH commands.
        when {
            command == "ATZ" || command == "ATD" || command == "ATWS" -> canHeader = RecordedSession.DEFAULT_HEADER
            command.startsWith("ATSH") && String(reply, Charsets.ISO_8859_1).contains("OK") -> canHeader = command.removePrefix("ATSH")
        }
        emitLater(afterMs, reply)
    }

    private fun emitLater(afterMs: Long, bytes: ByteArray) {
        replyJob = scope.launch {
            if (afterMs > 0) delay(afterMs)
            _incoming.emit(bytes)
        }
    }

    /** The recorded exchange for [command] nearest the replay clock: the latest one already past, else the next. */
    private fun find(command: String): RecordedSession.Exchange? {
        val list = byKey[keyOf(canHeader, command)] ?: return null
        val now = recordedNow()
        var lo = 0
        var hi = list.size - 1
        var before = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (list[mid].txMs <= now) { before = mid; lo = mid + 1 } else hi = mid - 1
        }
        val past = list.getOrNull(before)
        val next = list.getOrNull(before + 1)
        // AT replies and the supported-PID bitmaps (0100, 0120 …) don't change during a drive.
        if (command.startsWith("AT") || isStatic(RecordedSession.requestOf(command))) return past ?: next
        return when {
            past != null && now - past.txMs <= maxGapMs -> past
            next != null && next.txMs - now <= maxGapMs -> next
            else -> null
        }
    }

    private fun isStatic(request: String): Boolean {
        if (request.length != 4 || !request.startsWith("01") && !request.startsWith("06") && !request.startsWith("09")) return false
        val pid = request.substring(2).toIntOrNull(16) ?: return false
        return pid % 0x20 == 0
    }

    private fun keyOf(header: String?, command: String) =
        if (command.startsWith("AT")) command else "$header ${RecordedSession.requestOf(command)}"

    private fun fallback(command: String) = if (command.startsWith("AT")) "OK\r\r>" else "NO DATA\r\r>"

    companion object {
        const val END_REASON = "end of the recording"
        const val PROGRESS_STEP_MS = 250L

        fun formatSpeed(speed: Double) = if (speed % 1.0 == 0.0) "${speed.toLong()}×" else "$speed×"
    }
}
