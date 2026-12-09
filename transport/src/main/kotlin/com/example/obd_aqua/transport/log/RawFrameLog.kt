package com.example.obd_aqua.transport.log

import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter

/**
 * The raw frame log of one session: every byte sent and received, written before any parsing.
 *
 * File layout: a header block of `# key: value` lines, then one line per event:
 * `<epoch_ms> <TX|RX|EV> <payload>`. TX and RX payloads are escaped with [FrameEscaping];
 * EV payloads are plain text (connects, errors, header switches, probe results).
 *
 * When a file passes [maxBytes] the log continues in `<sessionId>_partN.log`, which repeats
 * the header so each part can be read on its own. Thread-safe.
 */
class RawFrameLog internal constructor(
    val sessionId: String,
    private val dir: File,
    private val header: List<Pair<String, String>>,
    private val maxBytes: Long,
    private val clock: () -> Long,
) : Closeable {

    /** Called with each event line as written (not header lines), for a live view. */
    @Volatile
    var listener: ((String) -> Unit)? = null

    private var part = 1
    private var bytesInPart = 0L
    private var writer: BufferedWriter = openPart()
    private var closed = false

    val currentFile: File get() = fileForPart(part)

    fun tx(bytes: ByteArray) = line(Kind.TX, FrameEscaping.escape(bytes))

    fun rx(bytes: ByteArray) = line(Kind.RX, FrameEscaping.escape(bytes))

    fun event(text: String) = line(Kind.EV, text.replace("\r", "\\r").replace("\n", "\\n"))

    @Synchronized
    private fun line(kind: Kind, payload: String) {
        if (closed) return
        val text = "${clock()} ${kind.name} $payload"
        if (bytesInPart > 0 && bytesInPart + text.length + 1 > maxBytes) {
            writer.close()
            part++
            writer = openPart()
        }
        write(text)
        listener?.invoke(text)
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        writer.close()
    }

    private fun openPart(): BufferedWriter {
        bytesInPart = 0
        val w = BufferedWriter(OutputStreamWriter(FileOutputStream(fileForPart(part), true), Charsets.UTF_8))
        writer = w
        write("# aqua-obd raw frame log v1")
        write("# session: $sessionId${if (part > 1) " part $part" else ""}")
        header.forEach { (k, v) -> write("# $k: ${v.replace("\n", " ")}") }
        write("# format: <epoch_ms> <TX|RX|EV> <payload>; TX/RX escaped (\\r \\n \\\\ \\xHH)")
        return w
    }

    /** Writes and flushes one line, so a crash loses at most the line being written. */
    private fun write(text: String) {
        writer.write(text)
        writer.write("\n")
        writer.flush()
        bytesInPart += text.toByteArray(Charsets.UTF_8).size + 1
    }

    private fun fileForPart(n: Int) = File(dir, if (n == 1) "$sessionId.log" else "${sessionId}_part$n.log")

    private enum class Kind { TX, RX, EV }
}
