package com.example.obd_aqua.obd.poll

import com.example.obd_aqua.elm.ElmLink
import com.example.obd_aqua.elm.ElmSession
import com.example.obd_aqua.elm.sim.SimulatedCar
import com.example.obd_aqua.elm.sim.SimulatedElm327
import com.example.obd_aqua.obd.catalog.SignalCatalog
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The whole stack below the UI, against the simulated adapter, in virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class LivePollerTest {

    private val events = mutableListOf<String>()

    private class Rig(val sim: SimulatedElm327, val session: ElmSession, val poller: LivePoller)

    private suspend fun TestScope.rig(config: SimulatedElm327.Config = SimulatedElm327.Config()): Rig {
        val clock = { testScheduler.currentTime }
        val sim = SimulatedElm327(backgroundScope, SimulatedCar(clock), config)
        sim.connect()
        val link = ElmLink(sim, backgroundScope, onEvent = { events += it }, clock = clock)
        val session = ElmSession(link, null, onEvent = { events += it }, clock = clock)
        val poller = LivePoller(session, SignalCatalog.fromResources(), clock, onEvent = { events += it })
        backgroundScope.launch { poller.run() }
        return Rig(sim, session, poller)
    }

    @Test
    fun `discovers supported PIDs and polls only those`() = runTest {
        val r = rig()
        advanceTimeBy(10_000)
        val support = r.poller.support.value!!
        assertEquals(setOf("7E8", "7EA"), support.byEcu.keys)
        assertTrue(support.isSupported(0x5B))
        assertFalse(support.isSupported(0x0B))
        assertEquals(LivePoller.State.POLLING, r.poller.state.value)
        val readings = r.poller.readings.value
        assertTrue(readings.keys.containsAll(listOf("rpm", "speed", "coolant_temp", "module_voltage", "hv_soc")), "got ${readings.keys}")
        assertEquals("7EA", readings.getValue("hv_soc").ecu)
        assertFalse("mil_on" in readings, "on-demand signals are not polled")
    }

    @Test
    fun `fast signals are polled faster than medium ones and stats are measured`() = runTest {
        val r = rig()
        advanceTimeBy(40_000)
        val stats = r.poller.stats.value
        assertTrue(stats.requestsPerSecond > 5, "rps ${stats.requestsPerSecond}")
        val rates = stats.ratesHz
        assertTrue(rates.getValue("7DF:010C") > rates.getValue("7DF:0105"), "rates $rates")
        assertEquals(0, stats.timeouts)
    }

    @Test
    fun `engine-only signals are gated while the engine is stopped`() = runTest {
        val r = rig()
        // The simulated car starts cold, so its engine runs to warm up first; by the second loop
        // (240 s) it is warm and stops at standstill (15 s into each loop).
        advanceTimeBy(240_000 + 12_000)
        val readings = r.poller.readings.value
        assertEquals(false, r.poller.engineRunning.value, "rpm ${readings["rpm"]?.value}")
        val load = readings.getValue("engine_load")
        assertTrue(load.engineGated)
        assertFalse(readings.getValue("coolant_temp").engineGated)
    }

    @Test
    fun `values decode in range`() = runTest {
        val r = rig()
        advanceTimeBy(30_000)
        val readings = r.poller.readings.value
        readings.values.forEach { assertTrue(it.inRange, "out of range: $it") }
        assertEquals(14.1, readings.getValue("module_voltage").value, 0.2)
    }

    @Test
    fun `car switched off then on waits, then resumes`() = runTest {
        val r = rig()
        advanceTimeBy(5_000)
        r.sim.car.ignitionOn = false
        advanceTimeBy(20_000)
        assertEquals(LivePoller.State.WAITING_FOR_CAR, r.poller.state.value)
        r.sim.car.ignitionOn = true
        val before = r.poller.stats.value.ok
        advanceTimeBy(20_000)
        assertEquals(LivePoller.State.POLLING, r.poller.state.value)
        assertTrue(r.poller.stats.value.ok > before)
    }

    @Test
    fun `pause stops polling and resume continues`() = runTest {
        val r = rig()
        advanceTimeBy(5_000)
        r.poller.setPaused(true)
        advanceTimeBy(2_000)
        assertEquals(LivePoller.State.PAUSED, r.poller.state.value)
        val total = r.poller.stats.value.total
        advanceTimeBy(5_000)
        assertEquals(total, r.poller.stats.value.total)
        r.poller.setPaused(false)
        advanceTimeBy(2_000)
        assertTrue(r.poller.stats.value.total > total)
    }

    @Test
    fun `flaky clone with timeouts and pending replies keeps polling`() = runTest {
        val r = rig(SimulatedElm327.Config(silentEvery = 37, responsePendingEvery = 23))
        advanceTimeBy(60_000)
        val stats = r.poller.stats.value
        assertTrue(stats.timeouts > 0)
        assertTrue(stats.ok > 200, "ok ${stats.ok}")
        assertEquals(LivePoller.State.POLLING, r.poller.state.value)
    }
}
