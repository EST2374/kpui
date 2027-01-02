package dev.kpui.examples.platform

import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import java.math.RoundingMode
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * [PlainDecimal] is what counts where there is no JVM, and has to give what `java.math.BigDecimal`
 * gives: the same digits, the same scale, and no value where Java has none. Here both are asked the
 * same, some hundred thousand times, with numbers made to be awkward: long ones, ones that end in
 * zeros or in a half, and ones whose parts of nine digits are all nines or all zeros, where a long
 * division guesses wrong first.
 */
class PlainDecimalAgainstJavaTest {
    private val random = Random(20270101)
    private val wrong = ArrayList<String>()
    private var checked = 0

    private val awkward = listOf("999999999", "000000000", "500000000", "499999999", "000000001", "100000000", "999999998")

    private fun digits(most: Int): String {
        val text = StringBuilder()
        val length = 1 + random.nextInt(most)
        while (text.length < length) {
            when (random.nextInt(4)) {
                0 -> text.append(awkward.random(random))
                1 -> text.append("0".repeat(1 + random.nextInt(12)))
                2 -> text.append("9".repeat(1 + random.nextInt(12)))
                else -> repeat(1 + random.nextInt(12)) { text.append('0' + random.nextInt(10)) }
            }
        }
        return text.substring(0, length)
    }

    private fun number(most: Int = 60): String {
        val sign = if (random.nextInt(3) == 0) "-" else ""
        return when (random.nextInt(12)) {
            0 -> "0"
            1 -> sign + "0E" + (random.nextInt(21) - 10)
            2 -> sign + random.nextInt(1000)
            3 -> sign + "1E" + (random.nextInt(61) - 30)
            4 -> sign + random.nextInt(100) + "." + random.nextInt(10) + "5" + "0".repeat(random.nextInt(4))
            5 -> sign + digits(most)
            6 -> sign + digits(12) + "E" + (random.nextInt(41) - 20)
            else -> {
                val all = digits(most)
                val point = random.nextInt(all.length + 1)
                sign + all.substring(0, point) + "." + all.substring(point).ifEmpty { "0" }
            }
        }.let { if (it == "-." || it == ".") "0" else it }
    }

    private fun context(): Pair<PlainContext, MathContext> {
        val digits = when (random.nextInt(6)) {
            0 -> 0
            1 -> 34
            2 -> 1 + random.nextInt(3)
            else -> 1 + random.nextInt(50)
        }
        val mode = PlainRounding.entries.random(random)
        return PlainContext(digits, mode) to MathContext(digits, RoundingMode.valueOf(mode.name))
    }

    /** The answer as text with its scale, or the kind of failure: the messages are Java's own business. */
    private inline fun answer(ask: () -> Any): String = try {
        when (val value = ask()) {
            is BigDecimal -> "$value scale ${value.scale()} digits ${value.precision()} sign ${value.signum()} plain ${value.toPlainString()}"
            is PlainDecimal -> "$value scale ${value.scale()} digits ${value.precision()} sign ${value.signum()} plain ${value.toPlainString()}"
            else -> value.toString()
        }
    } catch (e: ArithmeticException) {
        "ArithmeticException"
    } catch (e: NumberFormatException) {
        "NumberFormatException"
    }

    private inline fun same(what: String, plain: () -> Any, java: () -> Any) {
        val expected = answer(java)
        val actual = answer(plain)
        checked++
        if (expected != actual && wrong.size < 30) wrong += "$what: Java has $expected, here it is $actual"
    }

    private fun done() {
        assertEquals(emptyList(), wrong, "of $checked")
        assertTrue(checked > 1000, "only $checked")
    }

    @Test
    fun wholeNumbersDivideAndMultiplyAsJavas() {
        repeat(40_000) {
            val a = (if (random.nextBoolean()) "-" else "") + digits(if (it % 50 == 0) 900 else 140)
            val b = (if (random.nextBoolean()) "-" else "") + digits(if (it % 7 == 0) 9 else 90)
            val x = Whole.of(a)
            val y = Whole.of(b)
            val i = BigInteger(a)
            val j = BigInteger(b)
            same("$a as text", { x }, { i })
            same("$a + $b", { x + y }, { i + j })
            same("$a - $b", { x - y }, { i - j })
            same("$a * $b", { x * y }, { i * j })
            same("$a / $b", { x / y }, { i / j })
            same("$a % $b", { x % y }, { i % j })
            same("$a ? $b", { x.compareTo(y) }, { i.compareTo(j) })
            same("$a as a long", { x.toLong() }, { i.toLong() })
            same("digits of $a", { x.digits }, { i.abs().toString().length })
            val zeros = random.nextInt(40)
            same("$a with $zeros zeros", { x.timesPowerOfTen(zeros) }, { i * BigInteger.TEN.pow(zeros) })
            same("$a without $zeros digits", { x.dividedByPowerOfTen(zeros).toString() }, { i.divideAndRemainder(BigInteger.TEN.pow(zeros)).let { "(${it[0]}, ${it[1]})" } })
        }
        for (value in listOf(0L, 1L, -1L, 999_999_999L, 1_000_000_000L, -1_000_000_000L, Long.MAX_VALUE, Long.MIN_VALUE, Long.MIN_VALUE + 1)) {
            same("$value", { Whole.of(value) }, { BigInteger.valueOf(value) })
            same("$value back", { Whole.of(value).toLong() }, { value })
        }
        done()
    }

    @Test
    fun numbersAreReadAndWrittenAsJavas() {
        val odd = listOf("", "-", "+", ".", "-.", "1.", ".5", "+.5e1", "1e", "1e+", "1e-", "1E+-3", "0x10", "abc", "1.2.3", "1e5e5", " 1", "1 ", "1E+007", "1E2147483647", "1E2147483648", "1E-2147483648", "-0", "-0.00", "00012", "0.000000", "1E+3", "12E-7", "-1.5e3", "1e0", "1E-0", "+7")
        // As text only: written out plainly, the largest exponents are two thousand million zeros.
        for (text in odd) same("\"$text\"", { PlainDecimal(text).toString() }, { BigDecimal(text).toString() })
        repeat(30_000) {
            val text = number()
            same(text, { PlainDecimal(text) }, { BigDecimal(text) })
            same("$text stripped", { PlainDecimal(text).stripTrailingZeros() }, { BigDecimal(text).stripTrailingZeros() })
            same("$text negated", { PlainDecimal(text).negate().abs() }, { BigDecimal(text).negate().abs() })
            same("$text as a double", { PlainDecimal(text).toDouble() }, { BigDecimal(text).toDouble() })
            same("$text as a long", { PlainDecimal(text).toLong() }, { BigDecimal(text).toLong() })
            same("$text as an int", { PlainDecimal(text).toInt() }, { BigDecimal(text).toInt() })
            same("hash of $text twice", { PlainDecimal(text).hashCode() == PlainDecimal(text).hashCode() && PlainDecimal(text) == PlainDecimal(text) }, { true })
            val n = random.nextInt(41) - 20
            same("$text moved $n", { PlainDecimal(text).movePointLeft(n) }, { BigDecimal(text).movePointLeft(n) })
        }
        for (value in listOf(0.0, -0.0, 0.1, 0.5, 1.0, -2.5, 1e22, 1e23, 1e-7, 123456.789, Double.MAX_VALUE, Double.MIN_VALUE, 4.9e-324, 2.2250738585072014E-308, Double.NaN, Double.POSITIVE_INFINITY, Math.PI, 1.0 / 3)) {
            same("exactly $value", { PlainDecimal(value) }, { BigDecimal(value) })
            same("as written $value", { PlainDecimal.valueOf(value) }, { BigDecimal.valueOf(value) })
        }
        repeat(20_000) {
            val value = if (it % 2 == 0) Double.fromBits(random.nextLong()) else (random.nextDouble() - 0.5) * Math.pow(10.0, random.nextInt(40) - 20.0)
            same("exactly $value", { PlainDecimal(value) }, { BigDecimal(value) })
            same("as written $value", { PlainDecimal.valueOf(value) }, { BigDecimal.valueOf(value) })
            same("$value to 15 digits", { PlainDecimal(value).round(PlainContext(15, PlainRounding.HALF_EVEN)) }, { BigDecimal(value).round(MathContext(15, RoundingMode.HALF_EVEN)) })
        }
        done()
    }

    @Test
    fun sumsProductsAndQuotientsAreJavas() {
        repeat(60_000) {
            val a = number()
            val b = if (it % 11 == 0) a else number(if (it % 3 == 0) 8 else 60)
            val x = PlainDecimal(a)
            val y = PlainDecimal(b)
            val i = BigDecimal(a)
            val j = BigDecimal(b)
            val (plain, java) = context()
            val mode = PlainRounding.entries.random(random)
            val javaMode = RoundingMode.valueOf(mode.name)
            val with = "in ${plain.precision} digits ${plain.mode}"
            same("$a + $b", { x.add(y) }, { i.add(j) })
            same("$a - $b", { x.subtract(y) }, { i.subtract(j) })
            same("$a * $b", { x.multiply(y) }, { i.multiply(j) })
            same("$a ? $b", { x.compareTo(y) }, { i.compareTo(j) })
            same("$a == $b", { x == y }, { i == j })
            same("$a + $b $with", { x.add(y, plain) }, { i.add(j, java) })
            same("$a - $b $with", { x.subtract(y, plain) }, { i.subtract(j, java) })
            same("$a * $b $with", { x.multiply(y, plain) }, { i.multiply(j, java) })
            same("$a / $b $with", { x.divide(y, plain) }, { i.divide(j, java) })
            same("$a / $b with every digit", { x.divide(y) }, { i.divide(j) })
            same("$a / $b at its scale $mode", { x.divide(y, mode) }, { i.divide(j, javaMode) })
            same("$a rem $b", { x.remainder(y) }, { i.remainder(j) })
            same("$a rem $b $with", { x.remainder(y, plain) }, { i.remainder(j, java) })
            same("$a div $b", { x.divideToIntegralValue(y) }, { i.divideToIntegralValue(j) })
            same("$a div $b $with", { x.divideToIntegralValue(y, plain) }, { i.divideToIntegralValue(j, java) })
            same("$a $with", { x.round(plain) }, { i.round(java) })
            val scale = random.nextInt(61) - 20
            same("$a at scale $scale $mode", { x.setScale(scale, mode) }, { i.setScale(scale, javaMode) })
            same("$a / $b as the operator", { x / y }, { i / j })
            same("$a % $b as the operator", { x % y }, { i % j })
        }
        done()
    }

    @Test
    fun powersAreJavas() {
        repeat(8_000) {
            val a = number(if (it % 4 == 0) 40 else 6)
            val x = PlainDecimal(a)
            val i = BigDecimal(a)
            val (plain, java) = context()
            val n = when (random.nextInt(5)) {
                0 -> random.nextInt(8)
                1 -> -random.nextInt(40)
                2 -> random.nextInt(10_000)
                else -> random.nextInt(60)
            }
            same("$a ^ $n in ${plain.precision} digits ${plain.mode}", { x.pow(n, plain) }, { i.pow(n, java) })
            if (n in 0..30) same("$a ^ $n", { x.pow(n) }, { i.pow(n) })
        }
        same("a power too large", { PlainDecimal(2).pow(1_000_000_000, PlainContext(34, PlainRounding.HALF_EVEN)) }, { BigDecimal(2).pow(1_000_000_000, MathContext.DECIMAL128) })
        same("a power with more digits than the result", { PlainDecimal(2).pow(1234, PlainContext(3, PlainRounding.HALF_EVEN)) }, { BigDecimal(2).pow(1234, MathContext(3)) })
        done()
    }
}
