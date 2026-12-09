package com.example.obd_aqua.transport.log

import kotlinx.coroutines.ExperimentalCoroutinesApi
import com.example.obd_aqua.transport.FakeTransport
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class LoggingTransportTest {

    @TempDir
    lateinit var dir: File

    @Test
    fun `logs TX before the write and RX even with no listener`() = runTest(UnconfinedTestDispatcher()) {
        val store = SessionLogStore(dir, clock = { 42L }, zone = ZoneOffset.UTC)
        val log = store.open(emptyList())
        val linesAtWrite = mutableListOf<Int>()
        val fake = FakeTransport { _ ->
            linesAtWrite += eventLines(log).size
            receive("ELM327 v2.1\r\r>")
        }
        val logging = LoggingTransport(fake, log, backgroundScope)

        logging.connect()
        logging.write("ATZ\r".toByteArray())
        log.close()

        val lines = eventLines(log)
        assertEquals(listOf(2), linesAtWrite, "TX must already be on disk when the adapter sees the bytes")
        assertEquals(
            listOf(
                "42 EV transport connected (fake)",
                "42 TX ATZ\\r",
                "42 RX ELM327 v2.1\\r\\r>",
            ),
            lines,
        )
    }

    private fun eventLines(log: RawFrameLog) =
        File(dir, "${log.sessionId}.log").readLines().filterNot { it.startsWith("#") }
}
