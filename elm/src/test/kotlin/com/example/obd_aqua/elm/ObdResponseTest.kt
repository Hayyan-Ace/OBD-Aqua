package com.example.obd_aqua.elm

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class ObdResponseTest {

    private fun messages(lines: List<String>, headersOn: Boolean = true): ObdResult.Messages {
        val result = ObdResponse.parseLines(lines, headersOn)
        assertTrue(result is ObdResult.Messages, "expected messages, got $result")
        return result as ObdResult.Messages
    }

    @Test
    fun `single frame with header, spaces and padding`() {
        val m = messages(listOf("7E8 04 41 0C 1A F8 00 00 00")).messages.single()
        assertEquals("7E8", m.ecu)
        assertEquals("41 0C 1A F8", m.hex())
    }

    @Test
    fun `spaces off parses the same`() {
        val m = messages(listOf("7E804410C1AF8000000")).messages.single()
        assertEquals("7E8", m.ecu)
        assertEquals("41 0C 1A F8", m.hex())
    }

    @Test
    fun `stray spaces with ATS0 are tolerated`() {
        val m = messages(listOf("7E8 04410C 1AF8 000000 ")).messages.single()
        assertEquals("41 0C 1A F8", m.hex())
    }

    @Test
    fun `broadcast answered by two ECUs`() {
        val r = messages(listOf("7E8 06 41 00 BE 3E A8 13 00", "7EA 06 41 00 80 00 00 01 00"))
        assertEquals(listOf("7E8", "7EA"), r.messages.map { it.ecu })
        assertEquals("41 00 80 00 00 01", r.messages[1].hex())
    }

    @Test
    fun `29-bit header`() {
        val m = messages(listOf("18 DA F1 10 03 41 0D 32 00 00 00 00")).messages.single()
        assertEquals("18DAF110", m.ecu)
        assertEquals("41 0D 32", m.hex())
    }

    @Test
    fun `multi-frame VIN with headers on is reassembled`() {
        val m = messages(
            listOf(
                "7E8 10 14 49 02 01 4A 54 44",
                "7E8 21 4B 42 33 44 33 30 30",
                "7E8 22 31 32 33 34 35 36 37",
            ),
        ).messages.single()
        assertEquals(0x14, m.payload.size)
        assertEquals("JTDKB3D3001234567", String(m.payload.copyOfRange(3, 20), Charsets.US_ASCII))
    }

    @Test
    fun `interleaved multi-frame replies from two ECUs`() {
        val r = messages(
            listOf(
                "7E8 10 09 61 81 01 02 03 04",
                "7EA 10 08 61 81 0A 0B 0C 0D",
                "7E8 21 05 06 07 00 00 00 00",
                "7EA 21 0E 0F 00 00 00 00 00",
            ),
        )
        assertEquals("61 81 01 02 03 04 05 06 07", r.messages.first { it.ecu == "7E8" }.hex())
        assertEquals("61 81 0A 0B 0C 0D 0E 0F", r.messages.first { it.ecu == "7EA" }.hex())
    }

    @Test
    fun `missing consecutive frame drops the message with a warning`() {
        val result = ObdResponse.parseLines(
            listOf("7E8 10 14 49 02 01 4A 54 44", "7E8 22 31 32 33 34 35 36 37"),
            headersOn = true,
        )
        assertTrue(result is ObdResult.Unparsed, "got $result")
        assertTrue((result as ObdResult.Unparsed).lines.any { "missing frame" in it })
    }

    @Test
    fun `headers off multi-frame format`() {
        val m = messages(
            listOf("014", "0: 49 02 01 4A 54 44", "1: 4B 42 33 44 33 30 30", "2: 31 32 33 34 35 36 37"),
            headersOn = false,
        ).messages.single()
        assertEquals(null, m.ecu)
        assertEquals(20, m.payload.size)
    }

    @Test
    fun `headers off single frame`() {
        assertEquals("41 0D 32", messages(listOf("41 0D 32"), headersOn = false).messages.single().hex())
    }

    @ParameterizedTest
    @CsvSource(
        "NO DATA, NO_DATA",
        "?, UNKNOWN_COMMAND",
        "CAN ERROR, CAN_ERROR",
        "BUFFER FULL, BUFFER_FULL",
        "STOPPED, STOPPED",
        "UNABLE TO CONNECT, UNABLE_TO_CONNECT",
        "BUS INIT: ...ERROR, BUS_INIT_ERROR",
        "<RX ERROR, RX_ERROR",
        "ERR94, ERROR",
    )
    fun `error lines are typed`(line: String, expected: ElmError) {
        assertEquals(ObdResult.Error(expected, line), ObdResponse.parseLines(listOf(line), headersOn = true))
    }

    @Test
    fun `data line with an error tail keeps the data`() {
        val r = messages(listOf("7E8 03 41 0D 32 00 00 00 00 <DATA ERROR"))
        assertEquals("41 0D 32", r.messages.single().hex())
        assertTrue(r.warnings.isNotEmpty())
    }

    @Test
    fun `negative and response-pending replies are recognised`() {
        val m = messages(listOf("7E8 03 7F 21 78 00 00 00 00")).messages.single()
        assertTrue(m.isNegative)
        assertTrue(m.isResponsePending)
        assertEquals(0x78, m.nrc)
    }

    @Test
    fun `timeout becomes a link failure`() {
        val reply = ElmReply("010C", ElmReply.Outcome.TimedOut, "", emptyList(), 1500)
        assertEquals(ObdResult.LinkFailure(ElmReply.Outcome.TimedOut), ObdResponse.parse(reply, headersOn = true))
    }

    @Test
    fun `empty reply means no data`() {
        assertEquals(ObdResult.Error(ElmError.NO_DATA, ""), ObdResponse.parseLines(emptyList(), headersOn = true))
    }

    @Test
    fun `text that is neither data nor error is unparsed`() {
        assertTrue(ObdResponse.parseLines(listOf("ELM327 v2.1"), headersOn = true) is ObdResult.Unparsed)
    }
}
