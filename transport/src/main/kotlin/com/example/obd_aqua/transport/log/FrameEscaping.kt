package com.example.obd_aqua.transport.log

/**
 * Turns raw bytes into one log-safe line and back. Printable ASCII stays as is, `\` becomes `\\`,
 * CR and LF become `\r` and `\n`, and every other byte becomes `\xHH`. The round trip is exact,
 * so ReplayTransport can feed the original bytes back.
 */
object FrameEscaping {

    fun escape(bytes: ByteArray): String = buildString(bytes.size + 8) {
        for (b in bytes) {
            val c = b.toInt() and 0xFF
            when {
                c == '\\'.code -> append("\\\\")
                c == '\r'.code -> append("\\r")
                c == '\n'.code -> append("\\n")
                c in 0x20..0x7E -> append(c.toChar())
                else -> append("\\x").append(HEX[c shr 4]).append(HEX[c and 0x0F])
            }
        }
    }

    fun unescape(text: String): ByteArray {
        val out = java.io.ByteArrayOutputStream(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c != '\\') {
                out.write(c.code)
                i++
                continue
            }
            require(i + 1 < text.length) { "Dangling escape at $i" }
            when (text[i + 1]) {
                '\\' -> { out.write('\\'.code); i += 2 }
                'r' -> { out.write('\r'.code); i += 2 }
                'n' -> { out.write('\n'.code); i += 2 }
                'x' -> {
                    require(i + 3 < text.length) { "Short \\x escape at $i" }
                    out.write(text.substring(i + 2, i + 4).toInt(16))
                    i += 4
                }
                else -> throw IllegalArgumentException("Unknown escape \\${text[i + 1]} at $i")
            }
        }
        return out.toByteArray()
    }

    private const val HEX = "0123456789ABCDEF"
}
