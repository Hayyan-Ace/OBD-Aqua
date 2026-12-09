package com.example.obd_aqua.health.export

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Small CSV helpers: RFC 4180 quoting, and the wide one-row-per-second trip table. */
object Csv {

    data class Column(val signalId: String, val label: String, val unit: String) {
        val heading: String get() = if (unit.isBlank()) label else "$label ($unit)"
    }

    data class Value(val timeMs: Long, val signalId: String, val value: Double)

    fun field(text: String?): String {
        val t = text ?: return ""
        return if (t.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + t.replace("\"", "\"\"") + "\"" else t
    }

    fun row(fields: List<String?>): String = fields.joinToString(",") { field(it) }

    fun number(value: Double?, decimals: Int = 4): String {
        if (value == null || value.isNaN()) return ""
        val factor = Math.pow(10.0, decimals.toDouble())
        val rounded = Math.round(value * factor) / factor
        return if (rounded == Math.rint(rounded)) rounded.toLong().toString() else rounded.toString()
    }

    /**
     * One row per second that has data, one column per signal (units in the heading). A cell holds
     * the signal's last value in that second, empty when it wasn't read that second.
     * [values] must be in time order.
     */
    fun wide(values: Sequence<Value>, columns: List<Column>, zone: ZoneId, out: Appendable) {
        val index = columns.withIndex().associate { it.value.signalId to it.index }
        out.append(row(listOf("time", "elapsed_s") + columns.map { it.heading })).append("\r\n")
        var second: Long? = null
        var firstSecond: Long? = null
        val cells = arrayOfNulls<Double>(columns.size)
        fun flush() {
            val s = second ?: return
            val time = TIME.withZone(zone).format(Instant.ofEpochMilli(s * 1000))
            out.append(row(listOf(time, (s - firstSecond!!).toString()) + cells.map { number(it) })).append("\r\n")
            cells.fill(null)
        }
        for (v in values) {
            val col = index[v.signalId] ?: continue
            val s = Math.floorDiv(v.timeMs, 1000L)
            if (firstSecond == null) firstSecond = s
            if (s != second) {
                flush()
                second = s
            }
            cells[col] = v.value
        }
        flush()
    }

    private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
}
