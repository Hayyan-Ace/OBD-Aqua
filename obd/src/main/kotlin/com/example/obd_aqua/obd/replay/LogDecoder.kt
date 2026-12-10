package com.example.obd_aqua.obd.replay

import com.example.obd_aqua.elm.ElmLink
import com.example.obd_aqua.elm.ElmSession
import com.example.obd_aqua.elm.ObdResponse
import com.example.obd_aqua.elm.ObdResult
import com.example.obd_aqua.obd.catalog.SignalCatalog
import com.example.obd_aqua.transport.replay.RecordedSession

/**
 * Decodes every catalog signal straight out of a session log, request by request, without running
 * a session: the same parser and formulas the live poller uses, but no scheduler and no timing.
 *
 * Its output is deterministic for a given log and catalog, which makes it the regression check for
 * recorded fixtures: a parser or formula change that alters a decoded value shows up as a diff.
 */
object LogDecoder {

    data class Decoded(val timeMs: Long, val signalId: String, val ecu: String?, val value: Double) {
        /** One tab-separated line: time, signal, ECU (or `-`), value rounded to 4 decimals. */
        fun line() = "$timeMs\t$signalId\t${ecu ?: "-"}\t${format(value)}"
    }

    fun decode(recording: RecordedSession, catalog: SignalCatalog): List<Decoded> {
        val byRequest = catalog.byRequest()
        val anyHeader = catalog.signals.groupBy { it.request }
        val out = mutableListOf<Decoded>()
        for (ex in recording.exchanges) {
            if (ex.command.isEmpty() || ex.isAt) continue
            // An adapter that ignores ATSH (the session then skips it) sends every request broadcast,
            // so a 7E2 signal's request is logged under 7DF: match it by request and keep only replies
            // from the ECU that signal belongs to, as the live session does.
            val defs = byRequest[ex.canHeader to ex.request]
                ?: anyHeader[ex.request]?.takeIf { ex.canHeader == ElmSession.DEFAULT_HEADER }
                ?: continue
            val raw = ex.replyText.substringBefore('>')
            val result = ObdResponse.parseLines(ElmLink.cleanLines(ex.command, raw), ex.headersOn) as? ObdResult.Messages ?: continue
            val messages = result.messages.filterNot { it.isNegative }.sortedBy { it.ecu ?: "~" }
            for (def in defs) {
                val want = ElmSession.responseIdFor(if (def.header == ex.canHeader) ex.canHeader else def.header)
                for (m in messages) {
                    if (want != null && m.ecu != null && m.ecu != want) continue
                    val value = catalog.decode(def.id, m.payload) ?: continue
                    out += Decoded(ex.txMs, def.id, m.ecu, value)
                }
            }
        }
        return out
    }

    fun format(value: Double): String {
        val rounded = Math.round(value * 10_000.0) / 10_000.0
        return if (rounded == Math.rint(rounded)) rounded.toLong().toString() else rounded.toString()
    }
}
