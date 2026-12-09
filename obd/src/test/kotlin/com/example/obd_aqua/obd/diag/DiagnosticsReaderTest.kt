package com.example.obd_aqua.obd.diag

import com.example.obd_aqua.elm.ElmLink
import com.example.obd_aqua.elm.ElmReply
import com.example.obd_aqua.elm.ElmSession
import com.example.obd_aqua.elm.ObdResult
import com.example.obd_aqua.elm.sim.SimulatedCar
import com.example.obd_aqua.elm.sim.SimulatedElm327
import com.example.obd_aqua.obd.catalog.SignalCatalog
import com.example.obd_aqua.obd.dtc.DtcType
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Codes, readiness, freeze frame, Mode 06 and clear, end to end against the demo car. */
class DiagnosticsReaderTest {

    private class Rig(val car: SimulatedCar, val session: ElmSession, val reader: DiagnosticsReader)

    private suspend fun TestScope.rig(): Rig {
        val clock = { testScheduler.currentTime }
        val car = SimulatedCar(clock)
        val sim = SimulatedElm327(backgroundScope, car)
        sim.connect()
        val session = ElmSession(ElmLink(sim, backgroundScope, clock = clock), null, clock = clock)
        assertTrue(session.ensureReady())
        return Rig(car, session, DiagnosticsReader(session, SignalCatalog.fromResources()))
    }

    @Test
    fun `pending code from the engine ECU, none stored`() = runTest {
        val r = rig()
        assertEquals(listOf("P0303"), r.reader.readCodes(DtcType.PENDING).byEcu["7E8"])
        val stored = r.reader.readCodes(DtcType.STORED)
        assertEquals(emptyList<String>(), stored.codes)
        assertEquals(setOf("7E8", "7EA"), stored.byEcu.keys)
        assertNull(stored.error)
    }

    @Test
    fun `many stored codes come back as a multi-frame reply`() = runTest {
        val r = rig()
        listOf("P0303", "P0171", "P0420", "P0A80").forEach(r.car::storeCode)
        assertEquals(listOf("P0303", "P0171", "P0420", "P0A80"), r.reader.readCodes(DtcType.STORED).byEcu["7E8"])
        val readiness = r.reader.readReadiness().getValue("7E8")
        assertTrue(readiness.milOn)
        assertEquals(4, readiness.dtcCount)
    }

    @Test
    fun `freeze frame names its code and holds decoded values`() = runTest {
        val r = rig()
        assertNull(r.reader.readFreezeFrame())
        r.car.storeCode("P0171")
        val ff = r.reader.readFreezeFrame()!!
        assertEquals("7E8", ff.ecu)
        assertEquals("P0171", ff.dtc)
        assertTrue(ff.values.keys.containsAll(listOf("coolant_temp", "rpm", "speed", "stft_b1")), "got ${ff.values.keys}")
        assertEquals("7E0", r.session.currentHeader, "freeze frame values are read from the ECU that stored it")
        r.reader.readCodes(DtcType.STORED)
        assertEquals("7DF", r.session.currentHeader)
    }

    @Test
    fun `mode 06 support and misfire counts per cylinder`() = runTest {
        val r = rig()
        val support = r.reader.readMode06Support()
        assertEquals(setOf(0x20, 0x40, 0x60, 0x80, 0xA0, 0xA1, 0xA2, 0xA3, 0xA4, 0xA5), support.getValue("7E8"))
        val misfires = r.reader.readMisfires(support)!!
        assertEquals("7E8", misfires.ecu)
        assertEquals(listOf(1, 2, 3, 4), misfires.counts.map { it.cylinder })
        assertEquals(2, misfires.counts[2].ewma10)
        assertEquals(0, misfires.counts[0].ewma10)
    }

    @Test
    fun `no misfire MIDs means no misfire read`() = runTest {
        val r = rig()
        assertNull(r.reader.readMisfires(mapOf("7E8" to setOf(0x01, 0x21))))
    }

    @Test
    fun `clear codes needs confirmation, then clears all but permanent codes`() = runTest {
        val r = rig()
        r.car.storeCode("P0171")
        r.car.permanentCodes += "P0171"
        val refused = r.session.clearCodes(userConfirmed = false)
        assertTrue(refused is ObdResult.LinkFailure && refused.outcome is ElmReply.Outcome.Rejected)
        assertEquals(listOf("P0171"), r.reader.readCodes(DtcType.STORED).codes)

        val cleared = r.session.clearCodes(userConfirmed = true)
        assertTrue(cleared is ObdResult.Messages, "got $cleared")
        assertEquals(emptyList<String>(), r.reader.readCodes(DtcType.STORED).codes)
        assertEquals(emptyList<String>(), r.reader.readCodes(DtcType.PENDING).codes)
        assertEquals(listOf("P0171"), r.reader.readCodes(DtcType.PERMANENT).codes)
        val readiness = r.reader.readReadiness().getValue("7E8")
        assertTrue(readiness.incomplete.size > 3, "monitors restart after a clear")
        assertNull(r.reader.readFreezeFrame())
    }

    @Test
    fun `physical header for an ECU`() {
        assertEquals("7E0", DiagnosticsReader.physicalHeaderFor("7E8"))
        assertEquals("7E2", DiagnosticsReader.physicalHeaderFor("7EA"))
        assertEquals("7DF", DiagnosticsReader.physicalHeaderFor("?"))
        assertNotNull(DiagnosticsReader.BROADCAST)
    }
}
