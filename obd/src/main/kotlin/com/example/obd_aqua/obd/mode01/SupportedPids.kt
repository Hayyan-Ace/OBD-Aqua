package com.example.obd_aqua.obd.mode01

import com.example.obd_aqua.elm.EcuMessage
import com.example.obd_aqua.elm.ObdRequester
import com.example.obd_aqua.elm.ObdResult

/** Mode 01 PIDs each ECU reports as supported (from `0100`, `0120`, `0140`, `0160`). */
data class PidSupport(val byEcu: Map<String, Set<Int>>) {

    fun isSupported(pid: Int): Boolean = byEcu.values.any { pid in it }

    fun ecusFor(pid: Int): List<String> = byEcu.filterValues { pid in it }.keys.sorted()

    val all: Set<Int> get() = byEcu.values.flatten().toSortedSet()

    companion object {
        /** Ranges the spec reads on every connect. */
        val RANGES = listOf(0x00, 0x20, 0x40, 0x60)

        /** Key used when headers are off and the answering ECU is unknown. */
        const val UNKNOWN_ECU = "?"

        /**
         * PIDs announced by one bitmap reply `41 <base> A B C D`. Bit 7 of A is PID base+1 and bit 0
         * of D is PID base+0x20 (which only says the next range exists). Null if it is not such a reply.
         */
        fun decodeBitmap(payload: ByteArray, base: Int): Set<Int>? {
            if (payload.size < 6 || payload[0] != 0x41.toByte() || (payload[1].toInt() and 0xFF) != base) return null
            return decodeBits(payload, 2, base)
        }

        /** The 4 bitmap bytes at [start]: bit 7 of the first is id base+1, bit 0 of the last is base+0x20. */
        fun decodeBits(bytes: ByteArray, start: Int, base: Int): Set<Int> {
            val ids = sortedSetOf<Int>()
            for (byteIndex in 0 until 4) {
                val b = bytes[start + byteIndex].toInt() and 0xFF
                for (bit in 0 until 8) {
                    if (b and (0x80 shr bit) != 0) ids += base + byteIndex * 8 + bit + 1
                }
            }
            return ids
        }

        /**
         * Reads the bitmaps, following each range only while some ECU announces it.
         * Returns null if not even `0100` was answered.
         */
        suspend fun discover(requester: ObdRequester, header: String = "7DF"): PidSupport? {
            val byEcu = linkedMapOf<String, MutableSet<Int>>()
            for (base in RANGES) {
                if (base != 0 && byEcu.values.none { base in it }) break
                val result = requester.request(header, "01%02X".format(base))
                val messages = (result as? ObdResult.Messages)?.messages.orEmpty()
                var any = false
                for (m: EcuMessage in messages) {
                    val pids = decodeBitmap(m.payload, base) ?: continue
                    byEcu.getOrPut(m.ecu ?: UNKNOWN_ECU) { sortedSetOf() } += pids
                    any = true
                }
                if (base == 0 && !any) return null
            }
            return PidSupport(byEcu)
        }
    }
}
