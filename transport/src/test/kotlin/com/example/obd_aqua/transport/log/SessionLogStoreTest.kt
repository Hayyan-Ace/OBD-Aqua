package com.example.obd_aqua.transport.log

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.ZoneOffset
import java.util.zip.ZipInputStream

class SessionLogStoreTest {

    @TempDir
    lateinit var dir: File

    private var now = 1_765_000_000_000L // 2025-12-06T05:46:40Z

    private fun store(maxBytes: Long = 1_000_000, keep: Int = 50) =
        SessionLogStore(dir, maxBytes, keep, clock = { now }, zone = ZoneOffset.UTC)

    private val header = listOf("app" to "0.1.0", "phone" to "OnePlus IN2013")

    @Test
    fun `writes header and one line per event`() {
        val log = store().open(header)
        log.tx("ATZ\r".toByteArray())
        now += 5
        log.rx("ELM327 v2.1\r\r>".toByteArray())
        log.event("socket secure ok")
        log.close()

        assertEquals("session_20251206_054640", log.sessionId)
        val lines = File(dir, "session_20251206_054640.log").readLines()
        assertTrue(lines.first().startsWith("# aqua-obd raw frame log"))
        assertTrue("# app: 0.1.0" in lines)
        assertTrue("# phone: OnePlus IN2013" in lines)
        val events = lines.filterNot { it.startsWith("#") }
        assertEquals(
            listOf(
                "1765000000000 TX ATZ\\r",
                "1765000000005 RX ELM327 v2.1\\r\\r>",
                "1765000000005 EV socket secure ok",
            ),
            events,
        )
    }

    @Test
    fun `listener sees event lines`() {
        val seen = mutableListOf<String>()
        val log = store().open(header)
        log.listener = { seen += it }
        log.tx("0100\r".toByteArray())
        log.close()
        assertEquals(listOf("1765000000000 TX 0100\\r"), seen)
    }

    @Test
    fun `nothing is written after close`() {
        val log = store().open(header)
        log.close()
        log.tx("ATZ\r".toByteArray())
        assertTrue(File(dir, "${log.sessionId}.log").readLines().all { it.startsWith("#") })
    }

    @Test
    fun `rotates into parts and each part repeats the header`() {
        val s = store(maxBytes = 600)
        val log = s.open(header)
        repeat(40) { log.rx("41 0C 1A F8 \r\r>".toByteArray()) }
        log.close()

        val session = s.sessions().single()
        assertTrue(session.files.size > 1, "expected several parts, got ${session.files.map { it.name }}")
        assertEquals("session_20251206_054640.log", session.files.first().name)
        assertEquals("session_20251206_054640_part2.log", session.files[1].name)
        session.files.forEach { f ->
            assertTrue(f.readLines().first().startsWith("# aqua-obd"))
            assertTrue(f.length() <= 600 + 100, "${f.name} is ${f.length()} bytes")
        }
        val total = session.files.flatMap { it.readLines() }.count { it.contains(" RX ") }
        assertEquals(40, total)
    }

    @Test
    fun `two sessions in the same second get distinct ids`() {
        val s = store()
        val a = s.open(header).also { it.close() }
        val b = s.open(header).also { it.close() }
        assertEquals("session_20251206_054640", a.sessionId)
        assertEquals("session_20251206_054640_2", b.sessionId)
    }

    @Test
    fun `keeps only the newest sessions`() {
        val s = store(keep = 3)
        repeat(5) {
            s.open(header).close()
            now += 1_000
        }
        val ids = s.sessions().map { it.id }
        assertEquals(listOf("session_20251206_054644", "session_20251206_054643", "session_20251206_054642"), ids)
    }

    @Test
    fun `zip holds every part`() {
        val s = store(maxBytes = 600)
        val log = s.open(header)
        repeat(40) { log.rx("41 0C 1A F8 \r\r>".toByteArray()) }
        log.close()

        val out = ByteArrayOutputStream()
        s.zip(log.sessionId, out)
        val names = mutableListOf<String>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
            while (true) names += (zip.nextEntry ?: break).name
        }
        assertEquals(s.sessions().single().files.map { it.name }, names)
    }
}
