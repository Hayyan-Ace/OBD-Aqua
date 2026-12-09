package com.example.obd_aqua.elm

import kotlinx.coroutines.ExperimentalCoroutinesApi
import com.example.obd_aqua.transport.FakeTransport
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ElmLinkTest {

    private val events = mutableListOf<String>()

    private suspend fun TestScope.connectedLink(fake: FakeTransport): ElmLink {
        fake.connect()
        return ElmLink(fake, backgroundScope, onEvent = { events += it }, clock = { testScheduler.currentTime })
    }

    @Test
    fun `reply split across chunks is joined at the prompt`() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeTransport { cmd ->
            if (cmd == "ATZ\r") {
                receive("AT")
                receive("Z\r\r\rELM327 ")
                delay(300)
                receive("v2.1\r\r")
                receive(">")
            }
        }
        val reply = connectedLink(fake).send("ATZ")
        assertEquals(ElmReply.Outcome.Ok, reply.outcome)
        assertEquals(listOf("ELM327 v2.1"), reply.lines)
        assertEquals("ATZ\r\r\rELM327 v2.1\r\r", reply.raw)
    }

    @Test
    fun `echo, NUL bytes and SEARCHING are stripped`() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeTransport { receive("0100\r\u0000SEARCHING...\r41 00 98 3B 80 13 \r\r>") }
        val reply = connectedLink(fake).send("0100")
        assertEquals(listOf("41 00 98 3B 80 13"), reply.lines)
    }

    @Test
    fun `timeout sends CR once and reports TimedOut`() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeTransport { cmd ->
            if (cmd == "\r") receive("STOPPED\r\r>")
        }
        val link = connectedLink(fake)
        val reply = link.send("010C")
        assertEquals(ElmReply.Outcome.TimedOut, reply.outcome)
        assertEquals(listOf("010C\r", "\r"), fake.written)
        assertEquals(listOf("STOPPED"), reply.lines)
        assertEquals(ElmLink.OBD_TIMEOUT_MS, reply.elapsedMs)
    }

    @Test
    fun `ATZ gets the long timeout`() {
        assertEquals(ElmLink.RESET_TIMEOUT_MS, ElmLink.defaultTimeoutMs("AT Z"))
        assertEquals(ElmLink.OBD_TIMEOUT_MS, ElmLink.defaultTimeoutMs("0100"))
    }

    @Test
    fun `rejected commands are never written`() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeTransport()
        val reply = connectedLink(fake).send("2E F1 90 00")
        assertTrue(reply.outcome is ElmReply.Outcome.Rejected)
        assertTrue(fake.written.isEmpty())
        assertTrue(events.single().startsWith("rejected"))
    }

    @Test
    fun `clear codes goes through only when confirmed`() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeTransport { receive("44\r\r>") }
        val link = connectedLink(fake)
        assertTrue(link.send("04").outcome is ElmReply.Outcome.Rejected)
        assertEquals(ElmReply.Outcome.Ok, link.send("04", clearCodesConfirmed = true).outcome)
        assertEquals(listOf("04\r"), fake.written)
    }

    @Test
    fun `not connected means nothing is written`() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeTransport()
        val link = ElmLink(fake, backgroundScope)
        assertEquals(ElmReply.Outcome.NotConnected, link.send("ATI").outcome)
        assertTrue(fake.written.isEmpty())
    }

    @Test
    fun `write failure is reported`() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeTransport()
        val link = connectedLink(fake)
        fake.failWrites = true
        assertTrue(link.send("ATI").outcome is ElmReply.Outcome.WriteFailed)
    }

    @Test
    fun `stale bytes from before the command are dropped`() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeTransport { receive("ELM327 v2.1\r\r>") }
        val link = connectedLink(fake)
        fake.receive("41 0C 00 00\r\r>")
        val reply = link.send("ATI")
        assertEquals(listOf("ELM327 v2.1"), reply.lines)
    }

    @Test
    fun `concurrent sends run one at a time`() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeTransport { cmd ->
            delay(100)
            receive("${cmd.trim()} OK\r\r>")
        }
        val link = connectedLink(fake)
        val a = async { link.send("ATE0") }
        val b = async { link.send("ATL0") }
        assertEquals(listOf("ATE0 OK"), a.await().lines)
        assertEquals(listOf("ATL0 OK"), b.await().lines)
        assertEquals(listOf("ATE0\r", "ATL0\r"), fake.written)
    }
}
