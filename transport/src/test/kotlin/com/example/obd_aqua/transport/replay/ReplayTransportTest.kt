package com.example.obd_aqua.transport.replay

import com.example.obd_aqua.transport.TransportState
import com.example.obd_aqua.transport.log.SessionLogStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class ReplayTransportTest {

    private val log = """
        # aqua-obd raw frame log v1
        # session: session_20261209_191502
        # adapter: OBDII 01:23:45:67:89:BA
        # format: <epoch_ms> <TX|RX|EV> <payload>; TX/RX escaped (\r \n \\ \xHH)
        1000 EV transport connected (secure SPP)
        1000 TX ATZ\r
        1001 RX ATZ\r
        1400 RX \r\rELM327 v2.1\r\r>
        1500 TX ATH1\r
        1510 RX OK\r\r>
        2000 TX 010D\r
        2040 RX 7E8 03 41 0D 10 \r\r>
        2100 TX ATSH7E0\r
        2110 RX OK\r\r>
        2200 TX 010D\r
        2240 RX 7E8 03 41 0D 99 \r\r>
        2300 TX ATSH7DF\r
        2310 RX OK\r\r>
        5000 TX 010D\r
        5050 RX 7E8 03 41 0D 20 \r\r>
        9000 TX 010D\r
        9050 RX 7E8 03 41 0D 30 \r\r>
        9100 TX 2181\r
        9101 RX \x00weird\r
    """.trimIndent()

    @Test
    fun `reads exchanges with the header and headers-on state in force`() {
        val rec = RecordedSession.parse(log)
        assertEquals("OBDII 01:23:45:67:89:BA", rec.header["adapter"])
        assertEquals(9, rec.exchanges.size)
        val speeds = rec.exchanges.filter { it.command == "010D" }
        assertEquals(listOf("7DF", "7E0", "7DF", "7DF"), speeds.map { it.canHeader })
        assertEquals(listOf(false, false, false, false), rec.exchanges.take(2).map { it.headersOn } + listOf(false, false))
        assertTrue(speeds.all { it.headersOn })
        assertEquals("7E8 03 41 0D 10 \r\r>", speeds[0].replyText)
        assertEquals(40, speeds[0].replyAfterMs)
        assertEquals(400, rec.exchanges[0].replyAfterMs)
        // Bytes survive the escape round trip, and a reply without a prompt is kept as is.
        val last = rec.exchanges.last()
        assertEquals(0.toByte(), last.reply[0])
        assertFalse(last.hasPrompt)
        assertEquals(1000L, rec.startMs)
        assertEquals(9101L, rec.endMs)
        assertEquals(1, rec.events.size)
    }

    @Test
    fun `reads every part of a rotated session`(@TempDir dir: File) {
        val store = SessionLogStore(dir, maxBytesPerFile = 300, clock = { 1_765_307_702_000 }, zone = ZoneOffset.UTC)
        val w = store.open(listOf("adapter" to "test"))
        repeat(20) { i ->
            w.tx("010C\r".toByteArray())
            w.rx("7E8 04 41 0C 0B ${"%02X".format(i)} \r\r>".toByteArray())
        }
        w.close()
        val session = store.sessions().single()
        assertTrue(session.files.size > 1, "expected rotation")
        val rec = RecordedSession.read(session.files)
        assertEquals(20, rec.exchanges.size)
        assertEquals((0 until 20).map { "%02X".format(it) }, rec.exchanges.map { it.replyText.substring(16, 18) })
    }

    @Test
    fun `answers each command with the recorded reply nearest the replay clock`() = runTest {
        val replay = start()
        assertEquals("\r\rELM327 v2.1\r\r>", ask(replay, "ATZ").removePrefix("ATZ\r"))
        assertEquals("OK\r\r>", ask(replay, "ATH1"))
        // Replay clock is at 1000 + elapsed; the 010D at 2000 is still in the future: take the next one.
        assertEquals("7E8 03 41 0D 10 \r\r>", ask(replay, "010D"))
        advanceTimeBy(5_000) // clock ≈ 6400: latest past answer is the one at 5000
        assertEquals("7E8 03 41 0D 20 \r\r>", ask(replay, "010D"))
        backgroundScope.cancel()
    }

    @Test
    fun `follows the live CAN header`() = runTest {
        val replay = start()
        advanceTimeBy(1_300) // clock ≈ 2300
        ask(replay, "ATSH7E0")
        assertEquals("7E8 03 41 0D 99 \r\r>", ask(replay, "010D"))
        ask(replay, "ATSH7DF")
        assertEquals("7E8 03 41 0D 10 \r\r>", ask(replay, "010D"))
    }

    @Test
    fun `gaps, unknown commands and the interrupt get stand-in answers`() = runTest {
        val replay = start(maxGapMs = 1_000)
        advanceTimeBy(2_500) // clock ≈ 3500: nearest 010D answers are 1.3 s and 1.5 s away
        assertEquals("NO DATA\r\r>", ask(replay, "010D"))
        assertEquals("OK\r\r>", ask(replay, "ATCRA7E8"))
        assertEquals("NO DATA\r\r>", ask(replay, "0105"))
        assertEquals("STOPPED\r\r>", ask(replay, ""))
        assertEquals(3, replay.missing)
    }

    @Test
    fun `replies come after the recorded delay divided by the speed`() = runTest {
        val replay = start(speed = 4.0)
        val reply = async { replay.incoming.first() }
        replay.write("ATZ\r".toByteArray())
        advanceTimeBy(99)
        runCurrent()
        assertFalse(reply.isCompleted)
        advanceTimeBy(2)
        assertTrue(reply.await().decodeToString().contains("ELM327"))
    }

    @Test
    fun `ends at the end of the recording`() = runTest {
        val replay = start(speed = 2.0)
        advanceTimeBy(4_000) // 8 s of recording played
        assertTrue(replay.state.value is TransportState.Connected)
        assertTrue(replay.progress.value in 0.85..0.95)
        advanceTimeBy(1_000)
        assertEquals(TransportState.Failed(ReplayTransport.END_REASON), replay.state.value)
        assertEquals(1.0, replay.progress.value)
    }

    private suspend fun TestScope.start(speed: Double = 1.0, maxGapMs: Long = 30_000): ReplayTransport {
        val replay = ReplayTransport(
            RecordedSession.parse(log), backgroundScope, speed,
            clock = { testScheduler.currentTime }, maxGapMs = maxGapMs,
        )
        replay.connect()
        return replay
    }

    private suspend fun TestScope.ask(replay: ReplayTransport, command: String): String {
        val reply = async { replay.incoming.first() }
        runCurrent()
        replay.write("$command\r".toByteArray())
        return reply.await().decodeToString()
    }
}
