package com.example.obd_aqua.elm

/** Error lines an ELM327 prints instead of (or after) data. */
enum class ElmError(val text: String) {
    NO_DATA("NO DATA"),
    UNKNOWN_COMMAND("?"),
    CAN_ERROR("CAN ERROR"),
    BUFFER_FULL("BUFFER FULL"),
    STOPPED("STOPPED"),
    UNABLE_TO_CONNECT("UNABLE TO CONNECT"),
    BUS_INIT_ERROR("BUS INIT: ERROR"),
    BUS_BUSY("BUS BUSY"),
    BUS_ERROR("BUS ERROR"),
    FB_ERROR("FB ERROR"),
    DATA_ERROR("DATA ERROR"),
    RX_ERROR("<RX ERROR"),
    LV_RESET("LV RESET"),
    ACT_ALERT("ACT ALERT"),
    ERROR("ERROR"),
    ;

    companion object {
        /** The error a reply line stands for, or null if the line is not an error. */
        fun of(line: String): ElmError? {
            val l = line.trim().uppercase()
            return when {
                l == "?" -> UNKNOWN_COMMAND
                l.startsWith("NO DATA") || l == "NODATA" -> NO_DATA
                l.startsWith("CAN ERROR") -> CAN_ERROR
                l.startsWith("BUFFER FULL") -> BUFFER_FULL
                l.startsWith("STOPPED") -> STOPPED
                l.startsWith("UNABLE TO CONNECT") -> UNABLE_TO_CONNECT
                l.startsWith("BUS INIT") && "ERROR" in l -> BUS_INIT_ERROR
                l.startsWith("BUS BUSY") -> BUS_BUSY
                l.startsWith("BUS ERROR") -> BUS_ERROR
                l.startsWith("FB ERROR") -> FB_ERROR
                l.startsWith("<RX ERROR") -> RX_ERROR
                l.startsWith("<DATA ERROR") || l.startsWith("DATA ERROR") -> DATA_ERROR
                l.startsWith("LV RESET") -> LV_RESET
                l.startsWith("ACT ALERT") -> ACT_ALERT
                l.startsWith("ERR") -> ERROR
                else -> null
            }
        }
    }
}

/**
 * One complete answer from one ECU after multi-frame reassembly: `41 0C 1A F8` (no header, no PCI byte).
 * [ecu] is the CAN id that answered (`7E8`), or null when headers are off.
 */
class EcuMessage(val ecu: String?, val payload: ByteArray) {
    val isNegative: Boolean get() = payload.size >= 3 && payload[0] == NEGATIVE
    /** Negative response code (byte 3 of `7F sid nrc`), or null for a positive reply. */
    val nrc: Int? get() = if (isNegative) payload[2].toInt() and 0xFF else null
    /** `7F xx 78`: the ECU needs more time and will answer later. */
    val isResponsePending: Boolean get() = nrc == NRC_RESPONSE_PENDING

    fun hex(): String = payload.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }

    override fun toString(): String = "${ecu ?: "?"}: ${hex()}"
    override fun equals(other: Any?) = other is EcuMessage && other.ecu == ecu && other.payload.contentEquals(payload)
    override fun hashCode() = 31 * (ecu?.hashCode() ?: 0) + payload.contentHashCode()

    companion object {
        const val NEGATIVE: Byte = 0x7F
        const val NRC_RESPONSE_PENDING = 0x78
    }
}

/** What an OBD request produced, from the link up to decoded ECU messages. */
sealed interface ObdResult {
    /** At least one ECU answered. [warnings] lists lines that could not be used (bad frames, error tails). */
    data class Messages(val messages: List<EcuMessage>, val warnings: List<String> = emptyList()) : ObdResult

    /** The adapter answered with an error line such as `NO DATA` or `CAN ERROR`. */
    data class Error(val error: ElmError, val line: String) : ObdResult

    /** Nothing usable came back: timeout, not connected, rejected by policy, write failed. */
    data class LinkFailure(val outcome: ElmReply.Outcome) : ObdResult

    /** The adapter answered with text that is neither data nor a known error. */
    data class Unparsed(val lines: List<String>) : ObdResult

    /** The session must re-initialise the adapter first (e.g. after a terminal command changed its settings). */
    data object NotReady : ObdResult
}

/**
 * Turns the lines of an OBD reply into per-ECU messages.
 *
 * Assumes CAN with auto-formatting on (`ATCAF1`), which is what the Aqua uses:
 * - headers on (`ATH1`): `7E8 06 41 00 BE 3E A8 13 00`: header, PCI byte, data, padding.
 *   11-bit headers give an odd number of hex digits per line, 29-bit ones an even number.
 * - headers off: single frames print as data only (`41 0C 1A F8`); multi-frame replies print a
 *   length line (`014`) and numbered segments (`0: 49 02 01 …`).
 * Spaces are ignored either way, so `ATS0` and `ATS1` both parse.
 */
object ObdResponse {

    fun parse(reply: ElmReply, headersOn: Boolean): ObdResult {
        if (reply.outcome != ElmReply.Outcome.Ok) return ObdResult.LinkFailure(reply.outcome)
        return parseLines(reply.lines, headersOn)
    }

    fun parseLines(lines: List<String>, headersOn: Boolean): ObdResult {
        val warnings = mutableListOf<String>()
        val errors = mutableListOf<Pair<ElmError, String>>()
        val assembler = IsoTpAssembler(warnings)
        val unknown = mutableListOf<String>()
        val segmented = SegmentedReply(warnings)

        for (raw in lines) {
            var line = raw.trim()
            // Some clones append an error marker to a data line: "7E8 03 41 0D 00 <DATA ERROR".
            val marker = line.indexOf('<')
            if (marker > 0) {
                warnings += "error tail on line: $line"
                line = line.substring(0, marker).trim()
            }
            ElmError.of(line)?.let { errors += it to raw; continue }
            val compact = line.filterNot { it.isWhitespace() }.uppercase()
            if (compact.isEmpty()) continue
            when {
                !headersOn && SegmentedReply.LENGTH.matches(compact) -> segmented.length(compact.toInt(16))
                !headersOn && SegmentedReply.SEGMENT.matches(compact) -> segmented.segment(compact)
                !compact.all { it in HEX } -> unknown += raw
                headersOn -> parseHeaderLine(compact, raw, assembler, warnings)
                compact.length % 2 != 0 -> warnings += "odd number of hex digits: $raw"
                else -> assembler.complete += EcuMessage(null, hexToBytes(compact))
            }
        }
        assembler.finish()
        segmented.finish()?.let { assembler.complete += it }

        val messages = assembler.complete
        return when {
            messages.isNotEmpty() -> ObdResult.Messages(messages, warnings + errors.map { it.second } + unknown)
            errors.isNotEmpty() -> ObdResult.Error(errors.first().first, errors.first().second)
            unknown.isNotEmpty() || warnings.isNotEmpty() -> ObdResult.Unparsed(unknown + warnings)
            else -> ObdResult.Error(ElmError.NO_DATA, "")
        }
    }

    private fun parseHeaderLine(compact: String, raw: String, assembler: IsoTpAssembler, warnings: MutableList<String>) {
        val headerLength = if (compact.length % 2 == 1) 3 else 8
        if (compact.length < headerLength + 2) {
            warnings += "line too short for a CAN frame: $raw"
            return
        }
        val ecu = compact.substring(0, headerLength)
        assembler.accept(ecu, hexToBytes(compact.substring(headerLength)), raw)
    }

    internal fun hexToBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { i -> hex.substring(2 * i, 2 * i + 2).toInt(16).toByte() }

    private const val HEX = "0123456789ABCDEF"
}

/**
 * ISO 15765-2 reassembly of CAN frames printed with headers on. One partial message per ECU.
 * A frame out of sequence drops that ECU's message; the reason goes to [warnings].
 */
internal class IsoTpAssembler(private val warnings: MutableList<String>) {
    val complete = mutableListOf<EcuMessage>()

    private class Partial(val length: Int, val data: MutableList<Byte>, var nextSeq: Int)

    private val partials = linkedMapOf<String, Partial>()

    fun accept(ecu: String, frame: ByteArray, raw: String) {
        val pci = frame[0].toInt() and 0xFF
        when (pci shr 4) {
            0x0 -> {
                var length = pci and 0x0F
                var start = 1
                if (length == 0 && frame.size > 1) { // CAN FD escape: length in the next byte
                    length = frame[1].toInt() and 0xFF
                    start = 2
                }
                if (length == 0 || frame.size < start + length) {
                    warnings += "bad single frame: $raw"
                    return
                }
                partials.remove(ecu)?.let { warnings += "incomplete multi-frame from $ecu replaced by a single frame" }
                complete += EcuMessage(ecu, frame.copyOfRange(start, start + length))
            }
            0x1 -> {
                if (frame.size < 2) {
                    warnings += "bad first frame: $raw"
                    return
                }
                val length = ((pci and 0x0F) shl 8) or (frame[1].toInt() and 0xFF)
                partials[ecu] = Partial(length, frame.drop(2).toMutableList(), nextSeq = 1)
                completeIfDone(ecu)
            }
            0x2 -> {
                val partial = partials[ecu]
                val seq = pci and 0x0F
                when {
                    partial == null -> warnings += "consecutive frame without a first frame: $raw"
                    seq != partial.nextSeq -> {
                        warnings += "missing frame from $ecu: expected sequence ${partial.nextSeq}, got $seq; message dropped"
                        partials.remove(ecu)
                    }
                    else -> {
                        partial.data += frame.drop(1)
                        partial.nextSeq = (partial.nextSeq + 1) and 0x0F
                        completeIfDone(ecu)
                    }
                }
            }
            0x3 -> Unit // flow control from the tester side; not part of the answer
            else -> warnings += "unknown frame type: $raw"
        }
    }

    private fun completeIfDone(ecu: String) {
        val partial = partials[ecu] ?: return
        if (partial.data.size >= partial.length) {
            partials.remove(ecu)
            complete += EcuMessage(ecu, partial.data.take(partial.length).toByteArray())
        }
    }

    fun finish() {
        partials.forEach { (ecu, p) ->
            warnings += "incomplete multi-frame from $ecu: ${p.data.size} of ${p.length} bytes; message dropped"
        }
        partials.clear()
    }
}

/** Headers-off multi-frame format: `014`, `0: 49 02 01 31 44 34`, `1: …`. One ECU only (unknown id). */
internal class SegmentedReply(private val warnings: MutableList<String>) {
    private var length: Int? = null
    private val data = mutableListOf<Byte>()
    private var nextIndex = 0
    private var broken = false

    fun length(value: Int) {
        if (length != null) warnings += "second length line in one reply; only the first message is kept"
        else length = value
    }

    fun segment(compact: String) {
        val colon = compact.indexOf(':')
        val index = compact.substring(0, colon).toInt(16)
        if (index != nextIndex) {
            warnings += "missing segment: expected $nextIndex, got $index"
            broken = true
        }
        nextIndex = (index + 1) and 0x0F
        val hex = compact.substring(colon + 1)
        if (hex.length % 2 == 0) data += ObdResponse.hexToBytes(hex).toList()
        else broken = true
    }

    fun finish(): EcuMessage? {
        val total = length ?: return null
        if (broken || data.size < total) {
            warnings += "incomplete multi-frame: ${data.size} of $total bytes; message dropped"
            return null
        }
        return EcuMessage(null, data.take(total).toByteArray())
    }

    companion object {
        val LENGTH = Regex("^[0-9A-F]{3}$")
        val SEGMENT = Regex("^[0-9A-F]:[0-9A-F]*$")
    }
}
