package com.example.obd_aqua.obd.replay

import com.example.obd_aqua.elm.ElmLink
import com.example.obd_aqua.elm.ElmSession
import com.example.obd_aqua.elm.sim.SimulatedCar
import com.example.obd_aqua.elm.sim.SimulatedElm327
import com.example.obd_aqua.obd.catalog.SignalCatalog
import com.example.obd_aqua.obd.poll.LivePoller
import com.example.obd_aqua.obd.poll.Reading
import com.example.obd_aqua.transport.TransportState
import com.example.obd_aqua.transport.log.LoggingTransport
import com.example.obd_aqua.transport.log.SessionLogStore
import com.example.obd_aqua.transport.replay.RecordedSession
import com.example.obd_aqua.transport.replay.ReplayTransport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.ZoneOffset

/**
 * Replay through the whole stack below the UI, and the recorded-log fixtures.
 *
 * Fixtures: every `src/test/resources/fixtures/<name>.log` must decode ([LogDecoder]) to exactly
 * `<name>.expected.tsv`, and must replay to live readings. After a deliberate decode change, review
 * the diff and regenerate with `REGEN_FIXTURES=1 ./gradlew :obd:test --tests '*ReplayTest*'`.
 * Set `REGEN_SIM_FIXTURE=1` as well to record the demo fixture again.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReplayTest {

    private val catalog = SignalCatalog.fromResources()

    @Test
    fun `a recorded demo session replays to the same decoded values`(@TempDir dir: File) = runTest {
        val log = record(dir, 45_000)
        val recording = RecordedSession.read(log)
        val decoded = LogDecoder.decode(recording, catalog)
        assertTrue(decoded.size > 200, "decoded ${decoded.size}")
        val recordedValues = decoded.groupBy({ it.signalId }, { LogDecoder.format(it.value) }).mapValues { it.value.toSet() }

        val readings = replay(recording, speed = 3.0)
        assertTrue(readings.map { it.signalId }.toSet().containsAll(listOf("rpm", "speed", "coolant_temp", "hv_soc")))
        for (r in readings) {
            assertTrue(
                LogDecoder.format(r.value) in recordedValues.getValue(r.signalId),
                "${r.signalId} ${r.value} never decoded from the recording",
            )
            assertTrue(r.timestampMs in recording.startMs!!..recording.endMs!! + 1_000, "timestamps follow the recording")
        }
    }

    @TestFactory
    fun `recorded fixtures decode to their expected values`(): List<DynamicTest> {
        val dir = File("src/test/resources/fixtures")
        if (System.getenv("REGEN_SIM_FIXTURE") == "1") {
            dir.listFiles { f -> f.name.startsWith("sim_drive") }?.forEach { it.delete() }
            val tmp = kotlin.io.path.createTempDirectory().toFile()
            runTest { record(tmp, 60_000) }.let { }
            tmp.listFiles()!!.filter { it.name.endsWith(".log") }.forEach { it.copyTo(File(dir, "sim_drive_60s.log"), overwrite = true) }
        }
        val logs = dir.listFiles { f -> f.name.endsWith(".log") }.orEmpty().sortedBy { it.name }
        assertTrue(logs.isNotEmpty(), "no fixtures in $dir")
        return logs.map { log ->
            DynamicTest.dynamicTest(log.name) {
                val recording = RecordedSession.read(listOf(log))
                val actual = LogDecoder.decode(recording, catalog).joinToString("\n") { it.line() } + "\n"
                val expectedFile = File(dir, log.name.removeSuffix(".log") + ".expected.tsv")
                if (System.getenv("REGEN_FIXTURES") == "1" || !expectedFile.exists()) {
                    expectedFile.writeText(actual)
                    assertTrue(System.getenv("REGEN_FIXTURES") == "1", "wrote ${expectedFile.name}: review it and commit")
                }
                assertEquals(expectedFile.readText(), actual, "decode of ${log.name} changed")

                val readings = runReplay(recording)
                assertTrue(readings.isNotEmpty(), "${log.name} replays to no readings")
            }
        }
    }

    private fun runReplay(recording: RecordedSession): List<Reading> {
        var out: List<Reading> = emptyList()
        runTest { out = replay(recording, speed = 4.0) }
        return out
    }

    /** Runs the demo adapter for [durationMs] of virtual time with every byte logged; returns the log files. */
    private suspend fun TestScope.record(dir: File, durationMs: Long): List<File> {
        val base = 1_796_830_000_000L
        val clock = { base + testScheduler.currentTime }
        val store = SessionLogStore(dir, clock = clock, zone = ZoneOffset.UTC)
        val log = store.open(listOf("adapter" to "${SimulatedElm327.NAME}: SIMULATED, every value is invented, not from a car"), tag = "sim")
        val sim = SimulatedElm327(backgroundScope, SimulatedCar(clock))
        val logging = LoggingTransport(sim, log, backgroundScope)
        logging.connect()
        val link = ElmLink(logging, backgroundScope, onEvent = log::event, clock = clock)
        val session = ElmSession(link, null, onEvent = log::event, clock = clock)
        val poller = LivePoller(session, catalog, clock, onEvent = log::event)
        val job = backgroundScope.launch { poller.run() }
        advanceTimeBy(durationMs)
        job.cancel()
        log.close()
        return store.sessions().single().files
    }

    /** Replays [recording] through a fresh session and poller until it ends; returns every reading published. */
    private suspend fun TestScope.replay(recording: RecordedSession, speed: Double): List<Reading> {
        val replay = ReplayTransport(recording, backgroundScope, speed, clock = { testScheduler.currentTime })
        replay.connect()
        val link = ElmLink(replay, backgroundScope, clock = replay::recordedNow)
        val session = ElmSession(link, null, clock = replay::recordedNow)
        val poller = LivePoller(session, catalog, replay::recordedNow)
        val seen = mutableListOf<Reading>()
        backgroundScope.launch { poller.run() }
        backgroundScope.launch { poller.readings.collect { m -> seen += m.values.filter { r -> seen.none { it === r } } } }
        replay.state.first { it is TransportState.Failed }
        assertEquals(LivePoller.State.POLLING, poller.state.value)
        return seen.distinctBy { it.signalId to it.timestampMs }
    }
}
