package com.example.obd_aqua.transport.replay

import com.example.obd_aqua.transport.log.FrameEscaping
import java.io.File

/**
 * A session log read back: the header block and every command with the bytes that came back
 * before the next command ([Exchange]). EV lines are kept as [events].
 *
 * The adapter state that changes how a reply looks is tracked while reading: the CAN header set
 * with `ATSH` and whether headers are on (`ATH0`/`ATH1`), both reset by `ATZ`, `ATD` and `ATWS`.
 */
class RecordedSession(
    val header: Map<String, String>,
    val exchanges: List<Exchange>,
    val events: List<Event>,
) {
    class Exchange(
        val txMs: Long,
        /** The command as sent, without the CR, upper case, no spaces. Empty for a lone CR (interrupt). */
        val command: String,
        /** CAN header in force when the command was sent (`7DF` after a reset). */
        val canHeader: String,
        val headersOn: Boolean,
        /** Every byte received after the command and before the next one, in order. */
        val reply: ByteArray,
        /** From the command to the last byte of the reply. */
        val replyAfterMs: Long,
    ) {
        val isAt: Boolean get() = command.startsWith("AT")
        /** [command] without an ELM327 response count (`01042` → `0104`). */
        val request: String get() = requestOf(command)
        val hasPrompt: Boolean get() = reply.contains('>'.code.toByte())
        val replyText: String get() = String(reply, Charsets.ISO_8859_1)
        override fun toString() = "Exchange($txMs $canHeader $command -> ${FrameEscaping.escape(reply)})"
    }

    data class Event(val timeMs: Long, val text: String)

    val startMs: Long? get() = exchanges.firstOrNull()?.txMs
    val endMs: Long? get() = exchanges.lastOrNull()?.let { it.txMs + it.replyAfterMs }

    /** True when the log came from the demo adapter: its values are invented. */
    val simulated: Boolean get() = header["adapter"]?.contains("SIMULATED") == true

    companion object {
        const val DEFAULT_HEADER = "7DF"

        /**
         * An OBD request with an odd number of hex digits ends in an ELM327 response count
         * (`01042`: return after 2 answers); the request itself is the even part.
         */
        fun requestOf(command: String): String =
            if (!command.startsWith("AT") && command.length % 2 == 1 && command.length >= 3 &&
                command.all { it in "0123456789ABCDEF" }
            ) command.dropLast(1) else command

        fun read(files: List<File>): RecordedSession =
            parse(files.asSequence().flatMap { f -> f.bufferedReader(Charsets.UTF_8).useLines { it.toList() } })

        fun parse(text: String): RecordedSession = parse(text.lineSequence())

        fun parse(lines: Sequence<String>): RecordedSession {
            val header = linkedMapOf<String, String>()
            val exchanges = mutableListOf<Exchange>()
            val events = mutableListOf<Event>()

            var canHeader = DEFAULT_HEADER
            var headersOn = false
            var pending: Pending? = null

            fun finish() {
                val p = pending ?: return
                exchanges += Exchange(p.txMs, p.command, p.canHeader, p.headersOn, p.reply.toByteArray(), p.lastRxMs - p.txMs)
                // Track the adapter state the reply confirms (a rejected ATSH leaves the header alone).
                val ok = p.reply.toByteArray().toString(Charsets.ISO_8859_1).contains("OK")
                val c = p.command
                when {
                    c == "ATZ" || c == "ATD" || c == "ATWS" -> {
                        canHeader = DEFAULT_HEADER; headersOn = false
                    }
                    c.startsWith("ATSH") && ok -> canHeader = c.removePrefix("ATSH")
                    c == "ATH1" && ok -> headersOn = true
                    c == "ATH0" && ok -> headersOn = false
                }
                pending = null
            }

            for (line in lines) {
                if (line.startsWith("# ")) {
                    val colon = line.indexOf(": ")
                    if (colon > 2) header.putIfAbsent(line.substring(2, colon), line.substring(colon + 2))
                    continue
                }
                val first = line.indexOf(' ')
                if (first <= 0) continue
                val time = line.substring(0, first).toLongOrNull() ?: continue
                val second = line.indexOf(' ', first + 1)
                val kind = if (second < 0) line.substring(first + 1) else line.substring(first + 1, second)
                val payload = if (second < 0) "" else line.substring(second + 1)
                when (kind) {
                    "TX" -> {
                        finish()
                        val bytes = FrameEscaping.unescape(payload)
                        val command = String(bytes, Charsets.ISO_8859_1).filterNot { it.isWhitespace() }.uppercase()
                        pending = Pending(time, command, canHeader, headersOn)
                    }
                    "RX" -> pending?.let { p ->
                        p.reply.write(FrameEscaping.unescape(payload))
                        p.lastRxMs = time
                    }
                    "EV" -> events += Event(time, payload)
                }
            }
            finish()
            return RecordedSession(header, exchanges, events)
        }
    }

    private class Pending(val txMs: Long, val command: String, val canHeader: String, val headersOn: Boolean) {
        val reply = java.io.ByteArrayOutputStream()
        var lastRxMs = txMs
    }
}
