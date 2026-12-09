package com.example.obd_aqua.obd.dtc

/** Decodes the 2-byte trouble code format of services 03, 07 and 0A. */
object DtcDecoder {

    /**
     * Codes in a reply to [type] (`43 …`, `47 …`, `4A …`), or null if the payload is not that reply.
     * On CAN the first byte after the service is the number of codes; older protocols pack three
     * codes per frame and pad with `00 00`. Both are handled; `P0000` padding is dropped.
     */
    fun decode(payload: ByteArray, type: DtcType): List<String>? {
        if (payload.isEmpty() || (payload[0].toInt() and 0xFF) != type.service + 0x40) return null
        var rest = payload.drop(1).map { it.toInt() and 0xFF }
        if (rest.size % 2 == 1) rest = rest.drop(1) // CAN: count byte first
        return rest.chunked(2)
            .filter { it.size == 2 && (it[0] != 0 || it[1] != 0) }
            .map { (a, b) -> format(a, b) }
    }

    /** `01 33` → `P0133`, `C1 23` → `U0123`. */
    fun format(a: Int, b: Int): String {
        val letter = "PCBU"[a shr 6]
        val first = (a shr 4) and 0x3
        return "%c%d%X%X%X".format(letter, first, a and 0xF, b shr 4, b and 0xF)
    }

    /** The two bytes for a code like `P0303` (used by the demo adapter and tests). */
    fun encode(code: String): Pair<Int, Int> {
        require(code.length == 5 && code[0] in "PCBU") { "Not a DTC: $code" }
        val a = ("PCBU".indexOf(code[0]) shl 6) or (code[1].digitToInt() shl 4) or code[2].digitToInt(16)
        val b = (code[3].digitToInt(16) shl 4) or code[4].digitToInt(16)
        return a to b
    }
}
