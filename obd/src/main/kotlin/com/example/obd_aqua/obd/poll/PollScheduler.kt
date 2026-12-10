package com.example.obd_aqua.obd.poll

import com.example.obd_aqua.obd.catalog.PollTier
import com.example.obd_aqua.obd.catalog.SignalDefinition

/**
 * Decides which request to send next. Each request (one header + request, which may feed several
 * signals) has a period from its fastest signal's tier and is due one period after it was last sent.
 *
 * The next request is the one most overdue *relative to its period* (time since last sent ÷
 * period), preferring the current header so header switches (a round trip each) are grouped, until
 * a request on another header is [HEADER_GRACE_MS] late. When the link is too slow for every period,
 * each request keeps a share proportional to its rate: fast signals stay about three times as fresh
 * as medium ones, and nothing starves because every ratio keeps growing while it waits.
 *
 * (Before v0.5 it picked the oldest due time. On the car, when the adapter slowed to ~3 requests/s,
 * that degraded to a plain round robin and speed and RPM refreshed only every 4 s.)
 */
class PollScheduler(private val periods: Map<PollTier, Long> = DEFAULT_PERIODS_MS) {

    data class Item(val header: String, val request: String, val signals: List<SignalDefinition>) {
        val key: String get() = "$header:$request"
    }

    private class Entry(val item: Item, var lastPolledMs: Long?) {
        /** When [next] first saw this request waiting, for requests never sent yet. */
        var waitingSinceMs: Long? = null
    }

    private var entries: List<Entry> = emptyList()
    private var boosted: Set<String> = emptySet()
    private var engineRunning: Boolean? = null

    val items: List<Item> get() = entries.map { it.item }

    /** Replaces the polled set. Requests that stay keep their timing. */
    fun setItems(items: List<Item>) {
        val old = entries.associateBy { it.item.key }
        entries = items.map { Entry(it, old[it.key]?.lastPolledMs) }
    }

    /** Signals on the visible screen are polled at the fast rate. */
    fun setBoost(signalIds: Set<String>) {
        boosted = signalIds
    }

    /** With the engine stopped, requests that only feed engine-only signals drop to [ENGINE_OFF_PERIOD_MS]. */
    fun setEngineRunning(running: Boolean?) {
        engineRunning = running
    }

    fun periodOf(item: Item): Long? {
        val polled = item.signals.filter { it.tier != PollTier.ON_DEMAND }
        if (polled.isEmpty()) return null
        var period = polled.minOf { periods.getValue(it.tier) }
        if (polled.any { it.id in boosted }) period = minOf(period, periods.getValue(PollTier.FAST))
        if (engineRunning == false && polled.all { it.engineRunningOnly }) period = maxOf(period, ENGINE_OFF_PERIOD_MS)
        return period
    }

    private fun dueAt(e: Entry): Long? {
        val period = periodOf(e.item) ?: return null
        return e.lastPolledMs?.plus(period) ?: NEVER_POLLED
    }

    /** The request to send at [nowMs], or null if nothing is due yet. */
    fun next(nowMs: Long, currentHeader: String?): Item? {
        val due = entries.mapNotNull { e -> dueAt(e)?.takeIf { it <= nowMs }?.let { e to it } }
        if (due.isEmpty()) return null
        due.forEach { (e, _) -> if (e.lastPolledMs == null && e.waitingSinceMs == null) e.waitingSinceMs = nowMs }
        // Never-polled requests first (in the order they were listed), then by lateness ratio.
        fun urgency(e: Entry): Double {
            val last = e.lastPolledMs ?: return Double.MAX_VALUE
            return (nowMs - last).toDouble() / periodOf(e.item)!!
        }
        val best = due.maxBy { urgency(it.first) }
        // Stay on the current header unless a request elsewhere has waited too long.
        val waited = nowMs - if (best.second == NEVER_POLLED) best.first.waitingSinceMs!! else best.second
        if (best.first.item.header == currentHeader || waited > HEADER_GRACE_MS) return best.first.item
        return due.filter { it.first.item.header == currentHeader }.maxByOrNull { urgency(it.first) }?.first?.item
            ?: best.first.item
    }

    /** When the next request becomes due, or null if nothing is polled. */
    fun nextDueAt(): Long? = entries.mapNotNull { dueAt(it) }.minOrNull()

    fun markPolled(item: Item, nowMs: Long) {
        entries.firstOrNull { it.item.key == item.key }?.lastPolledMs = nowMs
    }

    companion object {
        val DEFAULT_PERIODS_MS: Map<PollTier, Long> = mapOf(
            PollTier.FAST to 333L, // 3 Hz
            PollTier.MEDIUM to 1_000L, // 1 Hz
            PollTier.SLOW to 15_000L,
            PollTier.ON_DEMAND to Long.MAX_VALUE,
        )
        const val ENGINE_OFF_PERIOD_MS = 5_000L
        const val HEADER_GRACE_MS = 1_000L
        /** Due time of a request never sent: before everything else, with room for subtraction. */
        private const val NEVER_POLLED = Long.MIN_VALUE / 4

        /** One item per (header, request), skipping Mode 01 PIDs no ECU reports. */
        fun itemsFor(signals: List<SignalDefinition>, isSupported: (SignalDefinition) -> Boolean): List<Item> =
            signals.filter { it.tier != PollTier.ON_DEMAND && isSupported(it) }
                .groupBy { it.header to it.request }
                .map { (key, defs) -> Item(key.first, key.second, defs) }
    }
}
