package com.example.obd_aqua.obd.poll

import com.example.obd_aqua.obd.catalog.PollTier
import com.example.obd_aqua.obd.catalog.SignalDefinition
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PollSchedulerTest {

    private fun def(id: String, request: String, tier: PollTier, header: String = "7DF", engineOnly: Boolean = false) =
        SignalDefinition(
            id = id, name = id, unit = "", header = header, request = request, formula = "A",
            tier = tier, verified = false, engineRunningOnly = engineOnly,
        )

    private val rpm = def("rpm", "010C", PollTier.FAST)
    private val speed = def("speed", "010D", PollTier.FAST)
    private val coolant = def("coolant", "0105", PollTier.MEDIUM)
    private val trim = def("stft", "0106", PollTier.MEDIUM, engineOnly = true)
    private val blocks = def("blocks", "2181", PollTier.SLOW, header = "7E2")
    private val mil = def("mil", "0101", PollTier.ON_DEMAND)

    /** Runs the scheduler for [durationMs] with each request taking [requestMs]; counts per request. */
    private fun simulate(s: PollScheduler, durationMs: Long, requestMs: Long, switchMs: Long = 0): Map<String, Int> {
        val counts = mutableMapOf<String, Int>()
        var now = 0L
        var header: String? = "7DF"
        while (now < durationMs) {
            val item = s.next(now, header)
            if (item == null) {
                now = s.nextDueAt()!!.coerceAtLeast(now + 1)
                continue
            }
            if (item.header != header) now += switchMs
            header = item.header
            s.markPolled(item, now)
            counts.merge(item.request, 1, Int::plus)
            now += requestMs
        }
        return counts
    }

    @Test
    fun `items group signals by request and skip on-demand`() {
        val both = def("load", "010C", PollTier.MEDIUM)
        val items = PollScheduler.itemsFor(listOf(rpm, both, mil)) { true }
        assertEquals(1, items.size)
        assertEquals(listOf("rpm", "load"), items.single().signals.map { it.id })
    }

    @Test
    fun `with spare bandwidth every tier gets its rate`() {
        val s = PollScheduler().apply { setItems(PollScheduler.itemsFor(listOf(rpm, coolant, blocks)) { true }) }
        val counts = simulate(s, durationMs = 60_000, requestMs = 50)
        assertEquals(180.0, counts.getValue("010C").toDouble(), 5.0) // 3 Hz
        assertEquals(60.0, counts.getValue("0105").toDouble(), 3.0) // 1 Hz
        assertEquals(4.0, counts.getValue("2181").toDouble(), 1.0) // every 15 s
    }

    @Test
    fun `overloaded link slows everything down but starves nothing`() {
        val many = (0 until 10).map { def("m$it", "01%02X".format(0x20 + it), PollTier.MEDIUM) }
        val s = PollScheduler().apply { setItems(PollScheduler.itemsFor(listOf(rpm, speed, blocks) + many) { true }) }
        // 200 ms per request = 5 requests/s for a demand of 6 + 10 + 0.07 per second.
        val counts = simulate(s, durationMs = 120_000, requestMs = 200)
        // Proportional shares: at ~3x overload a 15 s request comes round about every 45 s.
        assertTrue(counts.getValue("2181") >= 2, "slow tier starved: $counts")
        many.forEach { assertTrue(counts.getValue(it.request) >= 20, "medium starved: $counts") }
        assertTrue(counts.getValue("010C") > counts.getValue("0120"), "fast should still beat medium: $counts")
    }

    @Test
    fun `overloaded link keeps fast signals about three times fresher than medium`() {
        // The car log of 2026-12-09: after a stray frame the adapter took ~335 ms per request.
        val medium = (0 until 6).map { def("m$it", "01%02X".format(0x20 + it), PollTier.MEDIUM) }
        val load = def("load", "0104", PollTier.FAST)
        val s = PollScheduler().apply { setItems(PollScheduler.itemsFor(listOf(rpm, speed, load) + medium) { true }) }
        val counts = simulate(s, durationMs = 60_000, requestMs = 335)
        val fast = counts.getValue("010D").toDouble()
        val slow = counts.getValue("0120").toDouble()
        assertEquals(3.0, fast / slow, 0.5, "fast/medium ratio: $counts")
        // 60 s / 335 ms = 179 requests; speed's share is 3/15 of them, about one every 1.7 s.
        assertTrue(fast >= 33, "speed polled too rarely: $counts")
    }

    @Test
    fun `due requests on the current header go first`() {
        val other = def("other", "2181", PollTier.FAST, header = "7E2")
        val s = PollScheduler().apply { setItems(PollScheduler.itemsFor(listOf(other, rpm)) { true }) }
        assertEquals("7E2", s.next(0, "7E2")!!.header)
        assertEquals("7DF", s.next(0, "7DF")!!.header)
    }

    @Test
    fun `boost raises a medium signal to the fast rate`() {
        val s = PollScheduler().apply { setItems(PollScheduler.itemsFor(listOf(coolant)) { true }) }
        val item = s.items.single()
        assertEquals(1_000L, s.periodOf(item))
        s.setBoost(setOf("coolant"))
        assertEquals(333L, s.periodOf(item))
    }

    @Test
    fun `engine-only requests slow down while the engine is stopped`() {
        val s = PollScheduler().apply { setItems(PollScheduler.itemsFor(listOf(trim, coolant)) { true }) }
        val trimItem = s.items.first { it.request == "0106" }
        val coolantItem = s.items.first { it.request == "0105" }
        s.setEngineRunning(false)
        assertEquals(PollScheduler.ENGINE_OFF_PERIOD_MS, s.periodOf(trimItem))
        assertEquals(1_000L, s.periodOf(coolantItem))
        s.setEngineRunning(true)
        assertEquals(1_000L, s.periodOf(trimItem))
    }

    @Test
    fun `nothing due returns null until the next due time`() {
        val s = PollScheduler().apply { setItems(PollScheduler.itemsFor(listOf(coolant)) { true }) }
        val item = s.next(0, "7DF")!!
        s.markPolled(item, 0)
        assertNull(s.next(500, "7DF"))
        assertEquals(1_000L, s.nextDueAt())
        assertEquals(item, s.next(1_000, "7DF"))
    }
}
