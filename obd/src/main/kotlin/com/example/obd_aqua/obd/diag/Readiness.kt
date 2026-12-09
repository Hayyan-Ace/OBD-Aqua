package com.example.obd_aqua.obd.diag

/** One OBD monitor from `0101` bytes B–D. Only [available] monitors mean anything. */
data class Monitor(val name: String, val available: Boolean, val complete: Boolean)

/** MIL, stored-code count and readiness monitors from one ECU's `41 01 A B C D`. */
data class Readiness(
    val milOn: Boolean,
    val dtcCount: Int,
    val compressionIgnition: Boolean,
    val monitors: List<Monitor>,
) {
    val incomplete: List<Monitor> get() = monitors.filter { it.available && !it.complete }

    companion object {
        private val CONTINUOUS = listOf("Misfire", "Fuel system", "Comprehensive components")
        private val SPARK = listOf(
            "Catalyst", "Heated catalyst", "Evaporative system", "Secondary air system",
            "A/C refrigerant", "Oxygen sensor", "Oxygen sensor heater", "EGR/VVT system",
        )
        private val COMPRESSION = listOf(
            "NMHC catalyst", "NOx/SCR aftertreatment", "Reserved", "Boost pressure",
            "Reserved", "Exhaust gas sensor", "Particulate filter", "EGR/VVT system",
        )

        fun decode(payload: ByteArray): Readiness? {
            if (payload.size < 6 || payload[0] != 0x41.toByte() || payload[1] != 0x01.toByte()) return null
            val (a, b, c, d) = (2..5).map { payload[it].toInt() and 0xFF }
            val compression = b and 0x08 != 0
            // Byte B: bits 0-2 say a continuous test exists, bits 4-6 that it is NOT complete.
            val continuous = CONTINUOUS.mapIndexed { i, name ->
                Monitor(name, available = b and (1 shl i) != 0, complete = b and (1 shl (i + 4)) == 0)
            }
            // Byte C: test exists; byte D: test NOT complete.
            val names = if (compression) COMPRESSION else SPARK
            val nonContinuous = names.mapIndexed { i, name ->
                Monitor(name, available = c and (1 shl i) != 0, complete = d and (1 shl i) == 0)
            }.filter { it.name != "Reserved" }
            return Readiness(
                milOn = a and 0x80 != 0,
                dtcCount = a and 0x7F,
                compressionIgnition = compression,
                monitors = continuous + nonContinuous,
            )
        }
    }
}
