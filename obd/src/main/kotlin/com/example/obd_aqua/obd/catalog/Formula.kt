package com.example.obd_aqua.obd.catalog

/**
 * A decode formula from the signal catalog, e.g. `(A*256+B)/4`.
 *
 * Letters A to Z are data bytes, counted from the signal's offset (A = first byte).
 * Supported: numbers, + - * /, unary minus, parentheses, and the functions
 * `bits(x, start, count)` (unsigned bit field, start 0 = least significant bit),
 * `bit(x, n)` (shorthand for `bits(x, n, 1)`), `s8(x)` and `s16(hi, lo)` (two's complement).
 */
class Formula private constructor(val source: String, private val root: Node) {

    /** Highest byte letter used, as a count: `(A*256+B)/4` needs 2 bytes. */
    val bytesNeeded: Int = root.maxVariable() + 1

    fun evaluate(data: ByteArray, offset: Int = 0): Double {
        require(offset >= 0 && data.size >= offset + bytesNeeded) {
            "Formula '$source' needs $bytesNeeded bytes from offset $offset, got ${data.size}"
        }
        return root.eval { index -> (data[offset + index].toInt() and 0xFF).toDouble() }
    }

    override fun toString(): String = source

    companion object {
        fun parse(source: String): Formula = Formula(source, Parser(source).parseAll())
    }

    private sealed interface Node {
        fun eval(byte: (Int) -> Double): Double
        fun maxVariable(): Int

        class Num(val value: Double) : Node {
            override fun eval(byte: (Int) -> Double) = value
            override fun maxVariable() = -1
        }

        class Var(val index: Int) : Node {
            override fun eval(byte: (Int) -> Double) = byte(index)
            override fun maxVariable() = index
        }

        class Neg(val inner: Node) : Node {
            override fun eval(byte: (Int) -> Double) = -inner.eval(byte)
            override fun maxVariable() = inner.maxVariable()
        }

        class Bin(val op: Char, val left: Node, val right: Node) : Node {
            override fun eval(byte: (Int) -> Double): Double {
                val l = left.eval(byte)
                val r = right.eval(byte)
                return when (op) {
                    '+' -> l + r
                    '-' -> l - r
                    '*' -> l * r
                    '/' -> l / r
                    else -> error("Unknown operator $op")
                }
            }
            override fun maxVariable() = maxOf(left.maxVariable(), right.maxVariable())
        }

        class Call(val name: String, val args: List<Node>) : Node {
            override fun eval(byte: (Int) -> Double): Double {
                val v = args.map { it.eval(byte).toLong() }
                return when (name) {
                    "bits" -> ((v[0] shr v[1].toInt()) and ((1L shl v[2].toInt()) - 1)).toDouble()
                    "bit" -> ((v[0] shr v[1].toInt()) and 1L).toDouble()
                    "s8" -> v[0].toByte().toDouble()
                    "s16" -> ((v[0] shl 8) or v[1]).toInt().toShort().toDouble()
                    else -> error("Unknown function $name")
                }
            }
            override fun maxVariable() = args.maxOf { it.maxVariable() }
        }
    }

    private class Parser(private val text: String) {
        private var pos = 0

        fun parseAll(): Node {
            val node = expression()
            skipSpaces()
            if (pos != text.length) fail("Unexpected '${text[pos]}'")
            return node
        }

        private fun expression(): Node {
            var node = term()
            while (true) {
                skipSpaces()
                val c = peek() ?: return node
                if (c != '+' && c != '-') return node
                pos++
                node = Node.Bin(c, node, term())
            }
        }

        private fun term(): Node {
            var node = unary()
            while (true) {
                skipSpaces()
                val c = peek() ?: return node
                if (c != '*' && c != '/') return node
                pos++
                node = Node.Bin(c, node, unary())
            }
        }

        private fun unary(): Node {
            skipSpaces()
            if (peek() == '-') {
                pos++
                return Node.Neg(unary())
            }
            return primary()
        }

        private fun primary(): Node {
            skipSpaces()
            val c = peek() ?: fail("Unexpected end of formula")
            return when {
                c == '(' -> {
                    pos++
                    val inner = expression()
                    expect(')')
                    inner
                }
                c.isDigit() || c == '.' -> number()
                c.isLetter() -> identifier()
                else -> fail("Unexpected '$c'")
            }
        }

        private fun number(): Node {
            val start = pos
            while (peek()?.let { it.isDigit() || it == '.' } == true) pos++
            val value = text.substring(start, pos).toDoubleOrNull() ?: fail("Bad number at $start")
            return Node.Num(value)
        }

        private fun identifier(): Node {
            val start = pos
            while (peek()?.let { it.isLetterOrDigit() } == true) pos++
            val name = text.substring(start, pos)
            if (name.length == 1 && name[0] in 'A'..'Z') return Node.Var(name[0] - 'A')

            val arity = FUNCTIONS[name] ?: fail("Unknown name '$name'")
            expect('(')
            val args = mutableListOf(expression())
            while (true) {
                skipSpaces()
                if (peek() == ',') {
                    pos++
                    args += expression()
                } else {
                    break
                }
            }
            expect(')')
            if (args.size != arity) fail("$name takes $arity arguments, got ${args.size}")
            return Node.Call(name, args)
        }

        private fun expect(c: Char) {
            skipSpaces()
            if (peek() != c) fail("Expected '$c'")
            pos++
        }

        private fun peek(): Char? = text.getOrNull(pos)

        private fun skipSpaces() {
            while (peek()?.isWhitespace() == true) pos++
        }

        private fun fail(message: String): Nothing =
            throw IllegalArgumentException("$message in formula '$text' at position $pos")

        companion object {
            val FUNCTIONS = mapOf("bits" to 3, "bit" to 2, "s8" to 1, "s16" to 2)
        }
    }
}
