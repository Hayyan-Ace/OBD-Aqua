package com.example.obd_aqua.elm.sim

import com.example.obd_aqua.transport.ObdTransport
import com.example.obd_aqua.transport.TransportState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.Locale

/**
 * A pretend ELM327 v2.1 clone on a CAN car ([SimulatedCar]), speaking the same byte protocol as the
 * real adapter: echo, prompts, `SEARCHING...`, headers on or off, spaces on or off, ISO-TP
 * multi-frame output, `STOPPED` when interrupted, and a repeat of the last command on a lone CR.
 *
 * It is the "Demo adapter" in the app and a scriptable bad clone in tests ([Config]).
 * **Its answers are invented.** It shows the app works end to end; it says nothing about the real car.
 */
class SimulatedElm327(
    private val scope: CoroutineScope,
    val car: SimulatedCar = SimulatedCar(),
    private val config: Config = Config(),
) : ObdTransport {

    data class Config(
        val banner: String = "ELM327 v2.1",
        val identity: String = "OBDII to RS232 Interpreter",
        /** AT commands (without the `AT`) this clone answers with `?`, matched by prefix: `CRA`, `AT1`. */
        val rejected: Set<String> = emptySet(),
        val atDelayMs: Long = 8,
        val obdDelayMs: Long = 45,
        val resetDelayMs: Long = 400,
        val searchDelayMs: Long = 1_500,
        val connectDelayMs: Long = 400,
        /** Every Nth OBD request gets no answer and no prompt, like a hung clone (0 = never). */
        val silentEvery: Int = 0,
        /** Every Nth multi-frame reply loses a consecutive frame (0 = never). */
        val dropFrameEvery: Int = 0,
        /** Every Nth OBD request gets only `7F xx 78` (response pending); asking again works (0 = never). */
        val responsePendingEvery: Int = 0,
        /** Byte that fills CAN frames up to 8 bytes. */
        val padding: Int = 0x00,
        /**
         * Answers `OK` to `ATSH` and `ATCRA` but goes on broadcasting to every ECU and passing every
         * reply, like the developer's v1.5 clone (car log 2026-12-09).
         */
        val ignoresHeaderAndFilter: Boolean = false,
        /** Understands a trailing response count (`010C2`: return after 2 answers). */
        val responseCount: Boolean = true,
    )

    private val _state = MutableStateFlow<TransportState>(TransportState.Disconnected)
    override val state: StateFlow<TransportState> = _state

    private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 4096)
    override val incoming: Flow<ByteArray> = _incoming.asSharedFlow()

    private val lock = Mutex()
    private val input = StringBuilder()
    private var busy: Job? = null
    /** True from the CR until just before the prompt goes out; a byte arriving meanwhile interrupts. */
    @Volatile private var processing = false

    // Adapter settings (reset by ATZ / ATD).
    private var echo = true
    private var linefeeds = false
    private var spaces = true
    private var headers = false
    private var autoProtocol = true
    private var protocol = "6"
    private var protocolFound = false
    private var header = "7DF"
    private var receiveFilter: String? = null
    private var lastCommand: String? = null
    private var obdCount = 0
    private var multiFrameCount = 0

    override suspend fun connect() {
        _state.value = TransportState.Connecting
        delay(config.connectDelayMs)
        lock.withLock { reset() }
        _state.value = TransportState.Connected(DESCRIPTION)
    }

    override suspend fun disconnect() {
        busy?.cancel()
        _state.value = TransportState.Disconnected
    }

    override suspend fun write(bytes: ByteArray) {
        if (_state.value !is TransportState.Connected) throw IOException("Simulated adapter is not connected")
        for (b in bytes) {
            val c = (b.toInt() and 0xFF).toChar()
            val running = busy
            if (processing && running != null) {
                // Any character interrupts a command in progress.
                running.cancelAndJoin()
                processing = false
                emit("STOPPED${eol()}${eol()}>")
                input.clear()
                continue
            }
            when (c) {
                '\r' -> {
                    val line = input.toString()
                    input.clear()
                    processing = true
                    busy = scope.launch {
                        try {
                            lock.withLock { handle(line) }
                        } finally {
                            processing = false
                        }
                    }
                }
                '\n', ' ', '\u0000' -> Unit
                else -> input.append(c.uppercaseChar())
            }
        }
    }

    private suspend fun handle(typed: String) {
        val command = typed.ifEmpty { lastCommand ?: run { prompt(">"); return } }
        lastCommand = command
        val echoText = if (echo) "$typed${eol()}" else ""
        if (echoText.isNotEmpty()) emit(echoText)
        val lines = if (command.startsWith("AT")) at(command.removePrefix("AT")) else obd(command) ?: return
        val chunks = (lines.joinToString("") { it + eol() } + eol() + ">").chunked(CHUNK)
        chunks.dropLast(1).forEach { emit(it) }
        prompt(chunks.last())
    }

    /** Emits the chunk holding the prompt; from here on the adapter is idle again. */
    private suspend fun prompt(text: String) {
        processing = false
        emit(text)
    }

    private suspend fun at(a: String): List<String> {
        delay(config.atDelayMs)
        if (config.rejected.any { a.startsWith(it) }) return listOf("?")
        return when {
            a == "Z" || a == "WS" -> {
                delay(config.resetDelayMs)
                reset()
                listOf("", config.banner)
            }
            a == "D" -> { reset(); listOf("OK") }
            a == "I" -> listOf(config.banner)
            a == "@1" -> listOf(config.identity)
            a == "RV" -> listOf(String.format(Locale.US, "%.1fV", car.snapshot().moduleV))
            a == "E0" || a == "E1" -> { echo = a == "E1"; listOf("OK") }
            a == "L0" || a == "L1" -> { linefeeds = a == "L1"; listOf("OK") }
            a == "S0" || a == "S1" -> { spaces = a == "S1"; listOf("OK") }
            a == "H0" || a == "H1" -> { headers = a == "H1"; listOf("OK") }
            a in SIMPLE_OK || ST.matches(a) -> listOf("OK")
            a.startsWith("SP") || a.startsWith("TP") -> setProtocol(a.drop(2))
            a == "DPN" -> listOf(if (autoProtocol) "A${if (protocolFound) protocol else "0"}" else protocol)
            a == "DP" -> listOf((if (autoProtocol) "AUTO, " else "") + if (protocol == "6") "ISO 15765-4 (CAN 11/500)" else "protocol $protocol")
            a.startsWith("SH") && HEADER.matches(a.drop(2)) -> {
                if (!config.ignoresHeaderAndFilter) header = a.drop(2)
                listOf("OK")
            }
            a == "CRA" -> { receiveFilter = null; listOf("OK") }
            a.startsWith("CRA") && HEADER.matches(a.drop(3)) -> {
                if (!config.ignoresHeaderAndFilter) receiveFilter = a.drop(3)
                listOf("OK")
            }
            else -> listOf("?")
        }
    }

    private fun setProtocol(arg: String): List<String> {
        val auto = arg.startsWith("A") || arg == "0"
        val number = arg.removePrefix("A")
        if (number.length != 1 || number[0] !in "0123456789ABC") return listOf("?")
        autoProtocol = auto
        protocol = if (number == "0") "6" else number
        protocolFound = !auto
        return listOf("OK")
    }

    /** Lines for an OBD request, or null when the adapter stays silent (no prompt until interrupted). */
    private suspend fun obd(typed: String): List<String>? {
        if (typed.any { it !in HEX }) return listOf("?")
        // An odd last digit is the ELM327 response count: stop after that many answers.
        var maxAnswers = Int.MAX_VALUE
        var command = typed
        if (typed.length % 2 != 0) {
            if (!config.responseCount || typed.length < 3 || typed.last() == '0') return listOf("?")
            maxAnswers = typed.last().digitToInt(16)
            command = typed.dropLast(1)
        }
        val request = ByteArray(command.length / 2) { command.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
        obdCount++
        val out = mutableListOf<String>()
        if (autoProtocol && !protocolFound) {
            out += "SEARCHING..."
            delay(config.searchDelayMs)
            if (!car.ignitionOn) return out + "UNABLE TO CONNECT"
            protocolFound = true
            protocol = "6"
        }
        delay(config.obdDelayMs)
        if (protocol != "6") return out + "UNABLE TO CONNECT"
        if (!car.ignitionOn) return out + "NO DATA"
        if (config.silentEvery > 0 && obdCount % config.silentEvery == 0) {
            if (out.isNotEmpty()) emit(out.joinToString("") { it + eol() })
            awaitCancellation()
        }

        val physical = header != "7DF"
        val targets = when {
            !physical -> car.ecus
            else -> listOfNotNull(responseIdFor(header)?.takeIf { it in car.ecus })
        }
        var answers = targets.mapNotNull { ecu -> car.respond(ecu, request, physical)?.let { ecu to it } }
        receiveFilter?.let { f -> answers = answers.filter { it.first == f } }
        if (config.responsePendingEvery > 0 && obdCount % config.responsePendingEvery == 0 && answers.isNotEmpty()) {
            answers = listOf(answers.first().first to byteArrayOf(0x7F, request[0], 0x78))
        }
        if (answers.isEmpty()) return out + "NO DATA"
        for ((ecu, payload) in answers.take(maxAnswers)) out += format(ecu, payload)
        delay(5L * (out.size - 1))
        return out
    }

    private fun format(ecu: String, payload: ByteArray): List<String> {
        val data = payload.map { it.toInt() and 0xFF }
        val frames = mutableListOf<List<Int>>()
        if (data.size <= 7) {
            frames += pad(listOf(data.size) + data)
        } else {
            frames += listOf(0x10 or (data.size shr 8), data.size and 0xFF) + data.take(6)
            var seq = 1
            data.drop(6).chunked(7).forEach { chunk ->
                frames += pad(listOf(0x20 or (seq and 0x0F)) + chunk)
                seq++
            }
            multiFrameCount++
            if (config.dropFrameEvery > 0 && multiFrameCount % config.dropFrameEvery == 0) frames.removeAt(1)
        }
        if (headers) return frames.map { frame -> ecu + sep() + hex(frame) }
        if (data.size <= 7) return listOf(hex(data))
        // Headers off: a length line, then numbered segments without the PCI bytes.
        val lines = mutableListOf("%03X".format(data.size))
        frames.forEachIndexed { i, frame ->
            val body = if (frame[0] shr 4 == 1) frame.drop(2) else frame.drop(1)
            val index = if (frame[0] shr 4 == 1) 0 else frame[0] and 0x0F
            lines += "%X:".format(index) + sep() + hex(body)
        }
        return lines
    }

    private fun pad(frame: List<Int>) = frame + List(8 - frame.size) { config.padding }

    private fun hex(bytes: List<Int>) = bytes.joinToString(sep()) { "%02X".format(it) }

    private fun sep() = if (spaces) " " else ""

    private fun eol() = if (linefeeds) "\r\n" else "\r"

    private fun reset() {
        echo = true
        linefeeds = false
        spaces = true
        headers = false
        autoProtocol = true
        protocol = "6"
        protocolFound = false
        header = "7DF"
        receiveFilter = null
    }

    private suspend fun emit(text: String) {
        _incoming.emit(text.toByteArray(Charsets.ISO_8859_1))
    }

    private fun responseIdFor(h: String): String? {
        val id = h.toIntOrNull(16) ?: return null
        return if (h.length == 3 && id in 0x7E0..0x7E7) "%03X".format(id + 8) else null
    }

    companion object {
        /** The adapter address the app stores when the demo adapter is picked. */
        const val ADDRESS = "SIMULATED"
        const val NAME = "Demo adapter (simulated)"
        const val DESCRIPTION = "simulated ELM327 (demo data, not a real car)"

        private const val CHUNK = 20
        private const val HEX = "0123456789ABCDEF"
        private val HEADER = Regex("^[0-9A-F]{3}$|^[0-9A-F]{6}$")
        private val ST = Regex("^ST[0-9A-F]{2}$")
        private val SIMPLE_OK = setOf(
            "CAF0", "CAF1", "AT0", "AT1", "AT2", "M0", "M1", "R0", "R1", "PC", "AL", "NL", "CFC0", "CFC1", "V0", "V1",
        )
    }
}
