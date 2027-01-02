package dev.kpui.examples.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * [Decimal] has to give what Java's `BigDecimal` gives, digit for digit and scale for scale, on
 * every system, or the calculator would show other numbers on a Linux phone or in a browser than
 * on Android: [JVM_DECIMALS] is what the JVM printed for the same operations. On the JVM the
 * decimal is Java's own, and the test then says that the list is right.
 */
class DecimalTest {
    private val decimal128 = DecimalContext(34, Rounding.HALF_EVEN)

    @Test
    fun decimalsAreJavas() {
        val wrong = ArrayList<String>()
        var checked = 0
        for (line in JVM_DECIMALS) {
            val (operation, a, b, expected) = line.split('|')
            val actual = try {
                compute(operation, a, b) ?: continue
            } catch (e: ArithmeticException) {
                "ArithmeticException"
            }
            val same = if (operation == "double") expected.toDouble() == actual.toDouble() else expected == actual
            if (!same) wrong += "$operation($a, $b) is $expected on the JVM and $actual here"
            checked++
        }
        assertTrue(checked > 1000, "only $checked lines read")
        assertEquals(emptyList(), wrong.take(20), "${wrong.size} of $checked differ")
    }

    /** The decimal written in Kotlin, which is the one above only where there is no JVM, with all it can do. */
    @Test
    fun theDecimalInKotlinIsJavas() {
        val wrong = ArrayList<String>()
        var checked = 0
        for (line in JVM_DECIMALS) {
            val (operation, a, b, expected) = line.split('|')
            val actual = try {
                computePlain(operation, a, b)
            } catch (e: ArithmeticException) {
                "ArithmeticException"
            }
            val same = if (operation == "double") expected.toDouble() == actual.toDouble() else expected == actual
            if (!same) wrong += "$operation($a, $b) is $expected on the JVM and $actual here"
            checked++
        }
        assertEquals(JVM_DECIMALS.size, checked)
        assertEquals(emptyList(), wrong.take(20), "${wrong.size} of $checked differ")
    }

    @Test
    fun textThatIsNoNumberIsRefused() {
        for (text in listOf("", "-", "1.2.3", "abc", "1e", "0x10", " 1", "1 ", "1e5e5")) {
            assertFailsWith<NumberFormatException>("\"$text\" was read as a number") { Decimal(text) }
            assertFailsWith<NumberFormatException>("\"$text\" was read as a number") { PlainDecimal(text) }
        }
        assertEquals("1500", Decimal("1.5e3").toPlainString())
        assertEquals("0.0015", Decimal("+1.5E-3").toPlainString())
    }

    @Test
    fun aDivisionWithoutAnEndSaysSo() {
        assertFailsWith<ArithmeticException> { Decimal(1).divide(Decimal(3), DecimalContext(0, Rounding.HALF_UP)) }
        assertFailsWith<ArithmeticException> { Decimal(1).divide(Decimal(0), decimal128) }
        assertFailsWith<ArithmeticException> { Decimal("1.25").setScale(1, Rounding.UNNECESSARY) }
        assertEquals("0.125", Decimal(1).divide(Decimal(8), DecimalContext(0, Rounding.HALF_UP)).toPlainString())
        assertEquals("0.3333333333333333333333333333333333", Decimal(1).divide(Decimal(3), decimal128).toPlainString())
    }

    @Test
    fun aNumberOfThousandsOfDigitsIsCounted() {
        // 400!, which the calculator shows: 869 digits, with 99 zeros at its end.
        var product = Decimal(1)
        for (factor in 2..400) product = product.multiply(Decimal(factor))
        val text = product.toPlainString()
        assertEquals(869, text.length)
        assertTrue(text.startsWith("64034522846623895262347970319503005850702583026002959458684445942802397169186831"), text)
        assertTrue(text.trimEnd('0').endsWith("1399560145595206127211192918105032491008"), text)
        assertTrue(text.endsWith("0".repeat(99)) && !text.endsWith("0".repeat(100)), text)
        // And taken apart again, down to one.
        for (factor in 2..400) product = product.divide(Decimal(factor), Rounding.UNNECESSARY)
        assertEquals("1", product.toPlainString())
    }

    private fun compute(operation: String, a: String, b: String): String? {
        if (operation.startsWith("exact")) {
            val exact = Decimal(a.toDouble())
            return (if (operation == "exact15") exact.round(DecimalContext(15, Rounding.HALF_EVEN)) else exact).toString()
        }
        val x = Decimal(a)
        val y = if (b.isEmpty()) Decimal(0) else Decimal(b)
        return when (operation) {
            "text" -> x.toString()
            "plain" -> x.toPlainString()
            "shape" -> "${x.precision()} ${x.scale()} ${x.signum()}"
            "strip" -> x.stripTrailingZeros().toString()
            "round3" -> x.round(DecimalContext(3, Rounding.HALF_UP)).toString()
            "round5even" -> x.round(DecimalContext(5, Rounding.HALF_EVEN)).toString()
            "left3" -> x.movePointLeft(3).toString()
            "pow7" -> x.pow(7, decimal128).toString()
            "pow40" -> x.pow(40, decimal128).toString()
            "double" -> x.toDouble().toString()
            "negate" -> x.negate().abs().toString()
            "add" -> x.add(y).toString()
            "subtract" -> x.subtract(y).toString()
            "multiply" -> x.multiply(y).toString()
            "multiply128" -> x.multiply(y, decimal128).toString()
            "divide128" -> x.divide(y, decimal128).toString()
            "compare" -> x.compareTo(y).toString()
            // What only the JVM's own class and the one in Kotlin have, each in its way.
            "long", "div", "remainder" -> null
            else -> throw IllegalArgumentException(operation)
        }
    }

    private fun computePlain(operation: String, a: String, b: String): String {
        if (operation.startsWith("exact")) {
            val exact = PlainDecimal(a.toDouble())
            return (if (operation == "exact15") exact.round(PlainContext(15, PlainRounding.HALF_EVEN)) else exact).toString()
        }
        val x = PlainDecimal(a)
        val y = if (b.isEmpty()) PlainDecimal.ZERO else PlainDecimal(b)
        return when (operation) {
            "text" -> x.toString()
            "plain" -> x.toPlainString()
            "shape" -> "${x.precision()} ${x.scale()} ${x.signum()}"
            "strip" -> x.stripTrailingZeros().toString()
            "round3" -> x.round(PlainContext(3, PlainRounding.HALF_UP)).toString()
            "round5even" -> x.round(PlainContext(5, PlainRounding.HALF_EVEN)).toString()
            "left3" -> x.movePointLeft(3).toString()
            "pow7" -> x.pow(7, PlainContext.DECIMAL128).toString()
            "pow40" -> x.pow(40, PlainContext.DECIMAL128).toString()
            "long" -> x.toLong().toString()
            "double" -> x.toDouble().toString()
            "negate" -> x.negate().abs().toString()
            "add" -> x.add(y).toString()
            "subtract" -> x.subtract(y).toString()
            "multiply" -> x.multiply(y).toString()
            "multiply128" -> x.multiply(y, PlainContext.DECIMAL128).toString()
            "divide128" -> x.divide(y, PlainContext.DECIMAL128).toString()
            "div" -> (x / y).toString()
            "remainder" -> x.remainder(y).toString()
            "compare" -> x.compareTo(y).toString()
            else -> throw IllegalArgumentException(operation)
        }
    }
}
