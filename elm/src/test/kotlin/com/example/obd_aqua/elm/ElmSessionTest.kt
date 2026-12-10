package com.example.obd_aqua.elm

import com.example.obd_aqua.elm.sim.SimulatedCar
import com.example.obd_aqua.elm.sim.SimulatedElm327
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The session against the simulated clone, including scripted bad-clone behaviour. */
class ElmSessionTest {

    private val events = mutableListOf<String>()
    private val saved = mutableListOf<AdapterProfile>()

    private class Rig(val sim: SimulatedElm327, val link: ElmLink, val session: ElmSession)

    private suspend fun TestScope.rig(
        config: SimulatedElm327.Config = SimulatedElm327.Config(),
        profile: AdapterProfile? = null,
    ): Rig {
        val clock = { testScheduler.currentTime }
        val sim = SimulatedElm327(backgroundScope, SimulatedCar(clock), config)
        sim.connect()
        val link = ElmLink(sim, backgroundScope, onEvent = { events += it }, clock = clock)
        val session = ElmSession(link, profile, onProfile = { saved += it }, onEvent = { events += it }, clock = clock)
        return Rig(sim, link, session)
    }

    private fun ObdResult.messages(): List<EcuMessage> {
        assertTrue(this is ObdResult.Messages, "expected messages, got $this")
        return (this as ObdResult.Messages).messages
    }

    @Test
    fun `init, bus wake and probe against a good clone`() = runTest {
        val r = rig()
        assertTrue(r.session.ensureReady())
        assertEquals(ElmSession.State.READY, r.session.state.value)
        assertTrue(r.session.headersOn)
        val profile = saved.last()
        assertEquals("ELM327 v2.1", profile.firmware)
        assertEquals("OBDII to RS232 Interpreter", profile.firmwareDetail)
        assertEquals("A6", profile.protocol)
        assertEquals("6", profile.pinnableProtocol)
        assertTrue(profile.craSupported)
        assertEquals(ElmSession.PROBE, profile.entries.take(ElmSession.PROBE.size).map { it.command })
        assertEquals(ProbeOutcome.OK, profile.outcome(AdapterProfile.HEADER_TEST))
        assertEquals(ProbeOutcome.OK, profile.outcome(AdapterProfile.FILTER_TEST))
        assertEquals(ProbeOutcome.OK, profile.outcome(AdapterProfile.COUNT_TEST))
        assertTrue(profile.headerSwitchWorks)
        assertTrue(profile.responseCountWorks)
        assertEquals(AdapterProfile.VERSION, profile.version)
        assertEquals(ElmSession.DEFAULT_HEADER, r.session.currentHeader)
    }

    @Test
    fun `clone that says OK to ATSH and ATCRA but ignores them is caught by the probe`() = runTest {
        // The developer's v1.5 clone, car log 2026-12-09.
        val r = rig(SimulatedElm327.Config(ignoresHeaderAndFilter = true))
        assertTrue(r.session.ensureReady())
        val profile = saved.last()
        assertEquals(ProbeOutcome.OK, profile.outcome("ATCRA7EA"))
        assertEquals(ProbeOutcome.IGNORED, profile.outcome(AdapterProfile.HEADER_TEST))
        assertEquals(ProbeOutcome.IGNORED, profile.outcome(AdapterProfile.FILTER_TEST))
        assertFalse(profile.headerSwitchWorks)
        assertFalse(profile.craSupported)
        assertTrue("ATSH ignored" in profile.summary())
        // A physical request still gets only its ECU, filtered in software, without an ATSH round trip.
        events.clear()
        assertEquals(listOf("7EA"), r.session.request("7E2", "0100").messages().map { it.ecu })
        assertTrue(events.any { "adapter ignores ATSH" in it })
    }

    @Test
    fun `response count stops after the expected number of answers`() = runTest {
        val r = rig()
        r.session.ensureReady()
        val both = r.session.request("7DF", "0100", expectedResponses = 2).messages()
        assertEquals(listOf("7E8", "7EA"), both.map { it.ecu })
        val first = r.session.request("7DF", "0100", expectedResponses = 1).messages()
        assertEquals(1, first.size)
    }

    @Test
    fun `adapter without response count gets plain requests`() = runTest {
        val r = rig(SimulatedElm327.Config(responseCount = false))
        r.session.ensureReady()
        assertEquals(ProbeOutcome.REJECTED, saved.last().outcome(AdapterProfile.COUNT_TEST))
        assertEquals(2, r.session.request("7DF", "0100", expectedResponses = 1).messages().size)
    }

    @Test
    fun `profile from an older probe is probed again`() = runTest {
        val old = AdapterProfile(protocol = "A6", entries = listOf(ProbeEntry("ATI", ProbeOutcome.ANSWERED, "x")))
        val r = rig(profile = old)
        assertTrue(r.session.ensureReady())
        assertEquals(AdapterProfile.VERSION, saved.last().version)
        assertTrue(events.any { it == "probe start" })
    }

    @Test
    fun `broadcast request is answered by both ECUs with headers`() = runTest {
        val r = rig()
        r.session.ensureReady()
        val bitmaps = r.session.request("7DF", "0100").messages()
        assertEquals(listOf("7E8", "7EA"), bitmaps.map { it.ecu })
        val speed = r.session.request("7DF", "010D").messages().single()
        assertEquals("7E8", speed.ecu)
        assertEquals(0x41.toByte(), speed.payload[0])
    }

    @Test
    fun `bad clone without ATCRA and adaptive timing is recorded in the profile`() = runTest {
        val r = rig(SimulatedElm327.Config(rejected = setOf("CRA", "AT1")))
        assertTrue(r.session.ensureReady())
        val profile = saved.last()
        assertFalse(profile.craSupported)
        assertFalse(profile.adaptiveTimingSupported)
        assertEquals(ProbeOutcome.REJECTED, profile.outcome("ATCRA7EA"))
        assertTrue("no ATCRA" in profile.summary())
        // Requests still work without the filter.
        assertEquals("7EA", r.session.request("7E2", "0100").messages().single().ecu)
    }

    @Test
    fun `physical header gets only the matching ECU and switches back`() = runTest {
        val r = rig()
        r.session.ensureReady()
        assertEquals(listOf("7EA"), r.session.request("7E2", "0100").messages().map { it.ecu })
        assertEquals("7E2", r.session.currentHeader)
        assertEquals(2, r.session.request("7DF", "0100").messages().size)
        assertEquals("7DF", r.session.currentHeader)
    }

    @Test
    fun `response pending is asked again until the real answer comes`() = runTest {
        // OBD request 1 is the bus wake, 2 is 010D, 3 (010C) gets 7F 01 78 only, its retry is 4.
        val r = rig(SimulatedElm327.Config(responsePendingEvery = 3))
        r.session.ensureReady()
        r.session.request("7DF", "010D").messages()
        val rpm = r.session.request("7DF", "010C").messages().single()
        assertEquals(0x0C.toByte(), rpm.payload[1])
        assertTrue(events.any { "response pending" in it })
    }

    @Test
    fun `pinned protocol that never answers falls back to auto-detect`() = runTest {
        val known = AdapterProfile(
            firmware = "ELM327 v2.1",
            protocol = "8",
            entries = listOf(ProbeEntry("ATI", ProbeOutcome.ANSWERED, "ELM327 v2.1")),
            version = AdapterProfile.VERSION,
        )
        val r = rig(profile = known)
        repeat(ElmSession.WAKE_FAILURES_BEFORE_AUTO) { assertFalse(r.session.ensureReady()) }
        assertTrue(r.session.ensureReady())
        assertEquals("A6", saved.last().protocol)
        assertTrue(events.any { "switching to auto-detect" in it })
    }

    @Test
    fun `saved protocol is pinned on the next connect`() = runTest {
        val known = AdapterProfile(
            protocol = "A6", entries = listOf(ProbeEntry("ATI", ProbeOutcome.ANSWERED, "x")), version = AdapterProfile.VERSION,
        )
        val r = rig(profile = known)
        assertTrue(r.session.ensureReady())
        assertFalse(events.any { it == "probe start" })
        assertTrue(events.any { "protocol pinned 6" in it })
        // ATSP6 means no SEARCHING... on the first request.
        assertEquals("6", saved.last().protocol)
    }

    @Test
    fun `terminal command that changes settings forces a re-init`() = runTest {
        val r = rig()
        r.session.ensureReady()
        assertEquals(1, r.session.generation)
        r.session.exclusive { it.send("ATZ") }
        assertTrue(ElmSession.changesAdapterState("ATZ"))
        r.session.markNeedsInit()
        assertEquals(ObdResult.NotReady, r.session.request("7DF", "010D"))
        assertTrue(r.session.ensureReady())
        assertEquals(2, r.session.generation)
        r.session.request("7DF", "010D").messages()
    }

    @Test
    fun `read-only AT commands do not force a re-init`() {
        assertFalse(ElmSession.changesAdapterState("ATRV"))
        assertFalse(ElmSession.changesAdapterState("at dpn"))
        assertFalse(ElmSession.changesAdapterState("010C"))
        assertTrue(ElmSession.changesAdapterState("ATH0"))
        assertTrue(ElmSession.changesAdapterState("ATSP0"))
    }

    @Test
    fun `slow replies get timing re-sent, then one re-init, then the session leaves it`() = runTest {
        // Every reply takes ~350 ms, like the clone after its adaptive timing got stuck (car log 2026-12-09).
        val known = AdapterProfile(
            protocol = "A6", entries = listOf(ProbeEntry("ATI", ProbeOutcome.ANSWERED, "x")), version = AdapterProfile.VERSION,
        )
        val r = rig(SimulatedElm327.Config(obdDelayMs = 350), profile = known)
        repeat(1_500) {
            r.session.ensureReady()
            r.session.request("7DF", "010D")
        }
        assertEquals(1, events.count { "re-sending ATST32 and ATAT1" in it })
        assertEquals(1, events.count { "re-initialising the adapter" in it })
        assertEquals(1, events.count { "leaving the adapter as it is" in it })
        assertEquals(2, r.session.generation)
    }

    @Test
    fun `hung request times out, is interrupted, and the next one works`() = runTest {
        // OBD request 1 is the bus wake; request 2 gets no answer at all. A current profile: no probe.
        val known = AdapterProfile(
            protocol = "A6", entries = listOf(ProbeEntry("ATI", ProbeOutcome.ANSWERED, "x")), version = AdapterProfile.VERSION,
        )
        val r = rig(SimulatedElm327.Config(silentEvery = 2), profile = known)
        r.session.ensureReady()
        assertEquals(ObdResult.LinkFailure(ElmReply.Outcome.TimedOut), r.session.request("7DF", "010D"))
        r.session.request("7DF", "010D").messages()
    }

    @Test
    fun `multi-frame VIN is reassembled`() = runTest {
        val r = rig()
        r.session.ensureReady()
        val vin = r.session.request("7DF", "0902").messages().single()
        assertEquals(SimulatedCar.VIN, String(vin.payload.copyOfRange(3, vin.payload.size), Charsets.US_ASCII))
    }

    @Test
    fun `dropped frame in a multi-frame reply is reported, not decoded`() = runTest {
        val r = rig(SimulatedElm327.Config(dropFrameEvery = 1))
        r.session.ensureReady()
        val result = r.session.request("7DF", "0902")
        assertTrue(result is ObdResult.Unparsed && result.lines.any { "missing frame" in it }, "got $result")
    }

    @Test
    fun `clone that refuses headers still works without ECU attribution`() = runTest {
        val r = rig(SimulatedElm327.Config(rejected = setOf("H1")))
        assertTrue(r.session.ensureReady())
        assertFalse(r.session.headersOn)
        val speed = r.session.request("7DF", "010D").messages().single()
        assertEquals(null, speed.ecu)
        val vin = r.session.request("7DF", "0902").messages().single()
        assertEquals(20, vin.payload.size)
    }

    @Test
    fun `car switched off keeps the session waiting until it answers`() = runTest {
        val r = rig()
        r.sim.car.ignitionOn = false
        assertFalse(r.session.ensureReady())
        assertEquals(ElmSession.State.WAITING_FOR_CAR, r.session.state.value)
        r.sim.car.ignitionOn = true
        assertTrue(r.session.ensureReady())
    }

    @Test
    fun `response ids for physical headers`() {
        assertEquals("7E8", ElmSession.responseIdFor("7E0"))
        assertEquals("7EA", ElmSession.responseIdFor("7E2"))
        assertEquals(null, ElmSession.responseIdFor("7DF"))
    }
}
