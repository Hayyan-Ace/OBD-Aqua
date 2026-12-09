package com.example.obd_aqua.obd.catalog

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class FormulaTest {

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    private fun eval(formula: String, vararg data: Int) = Formula.parse(formula).evaluate(bytes(*data))

    @Test
    fun `operator precedence and parentheses`() {
        assertEquals(7.0, eval("1+2*3"))
        assertEquals(9.0, eval("(1+2)*3"))
        assertEquals(2.0, eval("8/2/2"))
        assertEquals(-5.0, eval("-(2+3)"))
        assertEquals(1.0, eval("3-2"))
    }

    @Test
    fun `byte variables are unsigned`() {
        assertEquals(1726.0, eval("(A*256+B)/4", 0x1A, 0xF8))
        assertEquals(255.0, eval("A", 0xFF))
    }

    @Test
    fun `offset shifts where A starts`() {
        assertEquals(0x12.toDouble(), Formula.parse("A").evaluate(bytes(0x41, 0x0D, 0x12), offset = 2))
    }

    @Test
    fun `bit functions`() {
        assertEquals(1.0, eval("bit(A, 7)", 0x83))
        assertEquals(3.0, eval("bits(A, 0, 7)", 0x83))
        assertEquals(0.0, eval("bit(A, 7)", 0x03))
        assertEquals(5.0, eval("bits(A, 4, 3)", 0b0101_0000))
    }

    @Test
    fun `signed helpers`() {
        assertEquals(-1.0, eval("s8(A)", 0xFF))
        assertEquals(127.0, eval("s8(A)", 0x7F))
        assertEquals(-2.0, eval("s16(A, B)", 0xFF, 0xFE))
        assertEquals(-327.68, eval("(A*256+B-32768)/100", 0x00, 0x00), 1e-9)
    }

    @Test
    fun `bytesNeeded follows the highest letter`() {
        assertEquals(2, Formula.parse("(A*256+B)/4").bytesNeeded)
        assertEquals(4, Formula.parse("D").bytesNeeded)
        assertEquals(0, Formula.parse("42").bytesNeeded)
    }

    @Test
    fun `too few bytes is an error`() {
        assertThrows<IllegalArgumentException> { eval("(A*256+B)/4", 0x1A) }
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "A+", "(A", "A)", "foo(A)", "bit(A)", "a", "A $ B", "AB"])
    fun `malformed formulas are rejected`(source: String) {
        assertThrows<IllegalArgumentException> { Formula.parse(source) }
    }
}
