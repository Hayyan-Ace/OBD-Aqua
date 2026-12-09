package com.example.obd_aqua.elm

import com.example.obd_aqua.transport.ObdTransport
import com.example.obd_aqua.transport.TransportState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One command in flight at a time over an ELM327: write `CMD\r`, read until the `>` prompt.
 *
 * Every command passes [ServicePolicy] first; a rejected command is never written.
 * On timeout it sends a lone `\r` to interrupt the adapter, waits briefly for `>`, and
 * reports [ElmReply.Outcome.TimedOut]. Bytes that arrive between commands are discarded
 * before the next write (the raw log below this layer already holds them).
 *
 * Collection of [transport] bytes runs in [scope] for as long as the scope lives.
 */
class ElmLink(
    private val transport: ObdTransport,
    scope: CoroutineScope,
    private val onEvent: (String) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val rx = Channel<ByteArray>(Channel.UNLIMITED)
    private val mutex = Mutex()

    init {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            transport.incoming.collect { rx.send(it) }
        }
    }

    suspend fun send(
        command: String,
        timeoutMs: Long = defaultTimeoutMs(command),
        clearCodesConfirmed: Boolean = false,
    ): ElmReply = mutex.withLock {
        val cmd = command.trim()
        val started = clock()
        fun reply(outcome: ElmReply.Outcome, raw: String = "") =
            ElmReply(cmd, outcome, raw, cleanLines(cmd, raw), clock() - started)

        when (val decision = ServicePolicy.check(cmd, clearCodesConfirmed)) {
            is PolicyDecision.Rejected -> {
                onEvent("rejected '$cmd': ${decision.reason}")
                return@withLock reply(ElmReply.Outcome.Rejected(decision.reason))
            }
            PolicyDecision.Allowed -> Unit
        }
        if (transport.state.value !is TransportState.Connected) {
            return@withLock reply(ElmReply.Outcome.NotConnected)
        }

        drainStale()
        try {
            transport.write("$cmd\r".toByteArray(Charsets.ISO_8859_1))
        } catch (e: Exception) {
            onEvent("write failed for '$cmd': ${e.message}")
            return@withLock reply(ElmReply.Outcome.WriteFailed(e.message ?: e.toString()))
        }

        val buffer = StringBuilder()
        val gotPrompt = withTimeoutOrNull(timeoutMs) { readUntilPrompt(buffer) } != null
        if (gotPrompt) return@withLock reply(ElmReply.Outcome.Ok, buffer.toString())

        onEvent("timeout after $timeoutMs ms for '$cmd'; sending CR to interrupt")
        runCatching { transport.write(byteArrayOf('\r'.code.toByte())) }
        val recovered = withTimeoutOrNull(INTERRUPT_WAIT_MS) { readUntilPrompt(buffer) } != null
        if (!recovered) onEvent("no prompt after interrupt")
        reply(ElmReply.Outcome.TimedOut, buffer.toString())
    }

    private suspend fun readUntilPrompt(buffer: StringBuilder) {
        while (true) {
            val chunk = String(rx.receive(), Charsets.ISO_8859_1)
            val prompt = chunk.indexOf('>')
            if (prompt >= 0) {
                buffer.append(chunk, 0, prompt)
                return
            }
            buffer.append(chunk)
        }
    }

    private fun drainStale() {
        while (true) {
            if (rx.tryReceive().isFailure) return
        }
    }

    companion object {
        const val OBD_TIMEOUT_MS = 1_500L
        const val RESET_TIMEOUT_MS = 5_000L
        const val INTERRUPT_WAIT_MS = 1_000L

        fun defaultTimeoutMs(command: String): Long {
            val c = command.filterNot { it.isWhitespace() }.uppercase()
            return if (c == "ATZ" || c == "ATWS") RESET_TIMEOUT_MS else OBD_TIMEOUT_MS
        }

        /** Reply text as lines: no CR/LF, NUL, echo of the command, or SEARCHING... */
        fun cleanLines(command: String, raw: String): List<String> {
            val echo = command.filterNot { it.isWhitespace() }.uppercase()
            return raw.replace("\u0000", "")
                .split('\r', '\n')
                .map { it.trim() }
                .map { it.removePrefix("SEARCHING...").trim() }
                .filter { it.isNotEmpty() }
                .filterIndexed { i, line -> !(i == 0 && line.filterNot { it.isWhitespace() }.uppercase() == echo) }
        }
    }
}

data class ElmReply(
    val command: String,
    val outcome: Outcome,
    /** Everything received before the prompt, unmodified. */
    val raw: String,
    val lines: List<String>,
    val elapsedMs: Long,
) {
    sealed interface Outcome {
        data object Ok : Outcome
        data object TimedOut : Outcome
        data object NotConnected : Outcome
        data class Rejected(val reason: String) : Outcome
        data class WriteFailed(val reason: String) : Outcome
    }
}
