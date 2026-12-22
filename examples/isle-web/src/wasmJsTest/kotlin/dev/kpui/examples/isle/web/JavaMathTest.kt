package dev.kpui.examples.isle.web

import dev.kpui.examples.apps.calculator.Arithmetic
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The apps count with `java.math.BigDecimal`; in the browser that is the stand-in of
 * `src/commonMain/kotlin/java/math`. It has to give what Java gives, digit for digit and scale
 * for scale, or the calculator would show other numbers in a browser than on a phone:
 * [JVM_RESULTS] is what the JVM printed for the same operations.
 */
class JavaMathTest {
    @Test
    fun decimalsAreJavas() {
        val wrong = ArrayList<String>()
        var checked = 0
        for (line in JVM_RESULTS) {
            val (operation, a, b, expected) = line.split('|')
            if (operation == "calc") continue
            val actual = try {
                compute(operation, a, b)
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

    @Test
    fun theCalculatorCountsAsOnTheJvm() {
        val wrong = ArrayList<String>()
        var checked = 0
        for (line in JVM_RESULTS) {
            val (operation, expression, degrees, expected) = line.split('|')
            if (operation != "calc") continue
            val value = Arithmetic.evaluate(Arithmetic.normalize(expression), degrees.toBoolean())
            val actual = if (value == null) "null" else Arithmetic.format(value)
            if (actual != expected) wrong += "$expression is $expected on the JVM and $actual here"
            checked++
        }
        assertTrue(checked > 80, "only $checked lines read")
        assertEquals(emptyList(), wrong, "${wrong.size} of $checked differ")
    }

    @Test
    fun textThatIsNoNumberIsRefused() {
        for (text in listOf("", "-", "1.2.3", "abc", "1e", "0x10")) {
            val refused = try {
                BigDecimal(text)
                false
            } catch (e: NumberFormatException) {
                true
            }
            assertTrue(refused, "\"$text\" was read as a number")
        }
        assertEquals("1500", BigDecimal("1.5e3").toPlainString())
        assertEquals("0.0015", BigDecimal("+1.5E-3").toPlainString())
    }

    private fun compute(operation: String, a: String, b: String): String {
        if (operation.startsWith("exact")) {
            val exact = BigDecimal(a.toDouble())
            return (if (operation == "exact15") exact.round(MathContext(15, RoundingMode.HALF_EVEN)) else exact).toString()
        }
        val x = BigDecimal(a)
        val y = if (b.isEmpty()) BigDecimal.ZERO else BigDecimal(b)
        return when (operation) {
            "text" -> x.toString()
            "plain" -> x.toPlainString()
            "shape" -> "${x.precision()} ${x.scale()} ${x.signum()}"
            "strip" -> x.stripTrailingZeros().toString()
            "round3" -> x.round(MathContext(3, RoundingMode.HALF_UP)).toString()
            "round5even" -> x.round(MathContext(5, RoundingMode.HALF_EVEN)).toString()
            "left3" -> x.movePointLeft(3).toString()
            "pow7" -> x.pow(7, MathContext.DECIMAL128).toString()
            "pow40" -> x.pow(40, MathContext.DECIMAL128).toString()
            "long" -> x.toLong().toString()
            "double" -> x.toDouble().toString()
            "negate" -> x.negate().abs().toString()
            "add" -> x.add(y).toString()
            "subtract" -> x.subtract(y).toString()
            "multiply" -> x.multiply(y).toString()
            "multiply128" -> x.multiply(y, MathContext.DECIMAL128).toString()
            "divide128" -> x.divide(y, MathContext.DECIMAL128).toString()
            "div" -> (x / y).toString()
            "remainder" -> x.remainder(y).toString()
            "compare" -> x.compareTo(y).toString()
            else -> throw IllegalArgumentException(operation)
        }
    }
}
