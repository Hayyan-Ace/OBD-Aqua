package com.example.obd_aqua.health.export

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.ZoneOffset

class CsvTest {

    @Test
    fun `fields are quoted only when needed`() {
        assertEquals("a,\"b,c\",\"say \"\"hi\"\"\",", Csv.row(listOf("a", "b,c", "say \"hi\"", null)))
        assertEquals("12", Csv.number(12.0))
        assertEquals("0.3333", Csv.number(1.0 / 3))
        assertEquals("", Csv.number(null))
    }

    @Test
    fun `wide table has one row per second with the last value of each signal`() {
        val cols = listOf(Csv.Column("speed", "Speed", "km/h"), Csv.Column("rpm", "Engine speed", "rpm"), Csv.Column("mil_on", "MIL", ""))
        val base = 1_765_307_700_000L
        val values = sequenceOf(
            Csv.Value(base + 100, "speed", 10.0),
            Csv.Value(base + 400, "rpm", 900.0),
            Csv.Value(base + 900, "speed", 12.0),
            Csv.Value(base + 3_200, "rpm", 0.0),
            Csv.Value(base + 3_300, "unknown", 1.0),
        )
        val out = StringBuilder()
        Csv.wide(values, cols, ZoneOffset.UTC, out)
        assertEquals(
            "time,elapsed_s,Speed (km/h),Engine speed (rpm),MIL\r\n" +
                "2025-12-09 19:15:00,0,12,900,\r\n" +
                "2025-12-09 19:15:03,3,,0,\r\n",
            out.toString(),
        )
    }
}
