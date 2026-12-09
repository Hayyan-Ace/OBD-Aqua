package com.example.obd_aqua.obd.diag

/** One on-board test result from service 06 (CAN format). */
data class TestResult(
    val mid: Int,
    val tid: Int,
    /** Unit and scaling id; 0x24 means counts. Ids from 0x80 up are signed. */
    val uasid: Int,
    val value: Int,
    val min: Int,
    val max: Int,
) {
    val passed: Boolean get() = value in min..max
}

/** Misfire counters of one cylinder (MID A2 = cylinder 1 … A5 = cylinder 4). */
data class MisfireCounts(
    val cylinder: Int,
    /** TID 0B: EWMA of misfires over the last 10 drive cycles. */
    val ewma10: Int?,
    /** TID 0C: misfires in the last or current drive cycle. */
    val currentCycle: Int?,
)

object Mode06 {
    const val MID_MISFIRE_GENERAL = 0xA1
    const val MID_MISFIRE_CYL1 = 0xA2
    const val TID_EWMA = 0x0B
    const val TID_CURRENT = 0x0C
    const val CYLINDERS = 4
    const val RECORD_SIZE = 9

    /** Bitmap ranges for supported MIDs: `0600`, `0620` … `06E0`. */
    val RANGES = (0x00..0xE0 step 0x20).toList()

    /**
     * Test records in a `46 …` reply: each is MID, TID, unit/scaling id, value, min, max (2 bytes each).
     * Null if the payload is not a service 06 reply or is a supported-MID bitmap.
     */
    fun parse(payload: ByteArray): List<TestResult>? {
        if (payload.isEmpty() || payload[0] != 0x46.toByte()) return null
        val rest = payload.drop(1).map { it.toInt() and 0xFF }
        if (rest.size < RECORD_SIZE || rest.size % RECORD_SIZE != 0) return null
        return rest.chunked(RECORD_SIZE).map { r ->
            val signed = r[2] >= 0x80
            fun word(i: Int): Int {
                val w = (r[i] shl 8) or r[i + 1]
                return if (signed) w.toShort().toInt() else w
            }
            TestResult(mid = r[0], tid = r[1], uasid = r[2], value = word(3), min = word(5), max = word(7))
        }
    }

    /** Per-cylinder counts from test results (any order, any MIDs). Cylinders without data are left out. */
    fun misfires(results: List<TestResult>): List<MisfireCounts> =
        (1..CYLINDERS).mapNotNull { cyl ->
            val mid = MID_MISFIRE_CYL1 + cyl - 1
            val ewma = results.firstOrNull { it.mid == mid && it.tid == TID_EWMA }?.value
            val current = results.firstOrNull { it.mid == mid && it.tid == TID_CURRENT }?.value
            if (ewma == null && current == null) null else MisfireCounts(cyl, ewma, current)
        }

    fun misfireMids(): List<Int> = (0 until CYLINDERS).map { MID_MISFIRE_CYL1 + it }
}
