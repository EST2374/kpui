// The example apps were written for the JVM's two targets, the desktop and Android, and count
// with java.math.BigDecimal (examples/apps/FEEDBACK.md, "Everyday apps"). So that the same
// sources run in a browser, this is the part of java.math they use, on JavaScript's BigInt:
// the names, the scales and the rounding are Java's, so that the calculator shows the same
// digits here as there. JavaMathTest holds it to values the JVM printed.
package java.math

/** How a number that does not fit is rounded, as in Java. */
enum class RoundingMode { UP, DOWN, CEILING, FLOOR, HALF_UP, HALF_DOWN, HALF_EVEN }

/** How many digits a result keeps and how the rest is rounded; a [precision] of 0 keeps all. */
class MathContext(val precision: Int, val roundingMode: RoundingMode = RoundingMode.HALF_UP) {
    companion object {
        val UNLIMITED = MathContext(0, RoundingMode.HALF_UP)
        val DECIMAL32 = MathContext(7, RoundingMode.HALF_EVEN)
        val DECIMAL64 = MathContext(16, RoundingMode.HALF_EVEN)
        val DECIMAL128 = MathContext(34, RoundingMode.HALF_EVEN)
    }
}

/** A whole number of any size. */
class BigInteger internal constructor(internal val value: JsAny) : Comparable<BigInteger> {
    constructor(text: String) : this(parseWhole(text))

    fun add(other: BigInteger) = BigInteger(jsAdd(value, other.value))
    fun subtract(other: BigInteger) = BigInteger(jsSubtract(value, other.value))
    fun multiply(other: BigInteger) = BigInteger(jsMultiply(value, other.value))

    /** The quotient without its fraction, as Java's: towards zero. */
    fun divide(other: BigInteger): BigInteger {
        if (other.signum() == 0) throw ArithmeticException("BigInteger divide by zero")
        return BigInteger(jsDivide(value, other.value))
    }

    fun negate() = BigInteger(jsNegate(value))
    fun signum(): Int = jsSign(value)
    fun toLong(): Long = jsText(jsWrap(value, 64)).toLong()
    fun toInt(): Int = jsText(jsWrap(value, 32)).toInt()

    override fun compareTo(other: BigInteger): Int = jsCompare(value, other.value)
    override fun equals(other: Any?): Boolean = other is BigInteger && jsCompare(value, other.value) == 0
    override fun hashCode(): Int = toString().hashCode()
    override fun toString(): String = jsText(value)

    companion object {
        val ZERO = BigInteger(jsBig("0"))
        val ONE = BigInteger(jsBig("1"))
        val TEN = BigInteger(jsBig("10"))

        fun valueOf(value: Long) = BigInteger(jsBig(value.toString()))
    }
}

/**
 * A decimal number of any size: a whole number and how many of its digits follow the point
 * ([scale]; a negative one stands for zeros before it).
 */
class BigDecimal private constructor(private val digits: JsAny, private val places: Int) : Comparable<BigDecimal> {
    private constructor(parts: Parts) : this(parts.digits, parts.places)

    /** The number [text] writes: digits, a point, and an exponent after `E`. */
    constructor(text: String) : this(parseDecimal(text))
    constructor(value: Int) : this(jsBig(value.toString()), 0)
    constructor(value: Long) : this(jsBig(value.toString()), 0)
    constructor(value: BigInteger) : this(value.value, 0)

    /** Exactly the number the double holds, which for 0.1 is 55 digits long. */
    constructor(value: Double) : this(exactly(value))

    fun signum(): Int = jsSign(digits)
    fun scale(): Int = places

    /** How many digits the number has without its scale; 1 for zero. */
    fun precision(): Int = countDigits(digits)

    fun abs(): BigDecimal = if (signum() < 0) negate() else this
    fun negate() = BigDecimal(jsNegate(digits), places)

    fun add(other: BigDecimal): BigDecimal {
        val scale = maxOf(places, other.places)
        return BigDecimal(jsAdd(at(scale), other.at(scale)), scale)
    }

    fun add(other: BigDecimal, context: MathContext): BigDecimal = add(other).round(context)
    fun subtract(other: BigDecimal): BigDecimal = add(other.negate())
    fun subtract(other: BigDecimal, context: MathContext): BigDecimal = subtract(other).round(context)
    fun multiply(other: BigDecimal) = BigDecimal(jsMultiply(digits, other.digits), places + other.places)
    fun multiply(other: BigDecimal, context: MathContext): BigDecimal = multiply(other).round(context)

    /**
     * The quotient in the digits [context] allows. One that comes out even loses the zeros at
     * its end, down to the scale the two numbers' scales give: 1 / 4 is 0.25 and 6 / 2 is 3.
     */
    fun divide(other: BigDecimal, context: MathContext): BigDecimal {
        if (other.signum() == 0) throw ArithmeticException(if (signum() == 0) "Division undefined" else "Division by zero")
        val preferred = places - other.places
        if (signum() == 0) return BigDecimal(digits, preferred)
        if (context.precision == 0) throw ArithmeticException("Non-terminating decimal expansion")
        var shift = context.precision - (precision() - other.precision())
        var top = jsAbs(digits)
        var bottom = jsAbs(other.digits)
        if (shift >= 0) top = jsMultiply(top, jsPowerOfTen(shift)) else bottom = jsMultiply(bottom, jsPowerOfTen(-shift))
        // The quotient has the wanted digits or one more; with one more, a tenth of it is asked for.
        if (countDigits(jsDivide(top, bottom)) > context.precision) {
            bottom = jsMultiply(bottom, jsPowerOfTen(1))
            shift--
        }
        val even = jsSign(jsRemainder(top, bottom)) == 0
        if (signum() * other.signum() < 0) top = jsNegate(top)
        var quotient = divideRounded(top, bottom, context.roundingMode)
        var scale = preferred + shift
        if (countDigits(quotient) > context.precision) {
            quotient = jsDivide(quotient, jsPowerOfTen(1))
            scale--
        }
        if (even) {
            while (scale > preferred && jsEndsInZero(quotient)) {
                quotient = jsDivide(quotient, jsPowerOfTen(1))
                scale--
            }
        }
        return BigDecimal(quotient, scale)
    }

    /** This number with [scale] places after the point, rounded where it has more. */
    fun setScale(scale: Int, mode: RoundingMode): BigDecimal =
        BigDecimal(if (scale >= places) at(scale) else divideRounded(digits, jsPowerOfTen(places - scale), mode), scale)

    /** The quotient at this number's own scale. */
    fun divide(other: BigDecimal, mode: RoundingMode): BigDecimal {
        if (other.signum() == 0) throw ArithmeticException("Division by zero")
        var top = digits
        var bottom = other.digits
        if (other.places >= 0) top = jsMultiply(top, jsPowerOfTen(other.places)) else bottom = jsMultiply(bottom, jsPowerOfTen(-other.places))
        if (jsSign(bottom) < 0) {
            top = jsNegate(top)
            bottom = jsNegate(bottom)
        }
        return BigDecimal(divideRounded(top, bottom, mode), places)
    }

    /**
     * What is left after dividing as far as whole numbers go; it has this number's sign. Its
     * scale is Java's, which comes from the whole quotient's: that one is written as near to
     * the scale the two numbers' scales give as its zeros allow.
     */
    fun remainder(other: BigDecimal): BigDecimal {
        if (other.signum() == 0) throw ArithmeticException("Division by zero")
        val common = maxOf(places, other.places)
        var quotient = jsDivide(at(common), other.at(common))
        val preferred = places - other.places
        var scale = 0
        when {
            jsSign(quotient) == 0 -> scale = preferred
            preferred >= 0 -> {
                quotient = jsMultiply(quotient, jsPowerOfTen(preferred))
                scale = preferred
            }
            else -> while (scale > preferred && jsEndsInZero(quotient)) {
                quotient = jsDivide(quotient, jsPowerOfTen(1))
                scale--
            }
        }
        return subtract(BigDecimal(quotient, scale).multiply(other))
    }

    fun remainder(other: BigDecimal, context: MathContext): BigDecimal = remainder(other).round(context)

    /**
     * This number [n] times with itself, in the digits of [context]: by squaring, each step
     * rounded with a few digits to spare, as Java does.
     */
    fun pow(n: Int, context: MathContext): BigDecimal {
        if (n < 0 || n > 999_999_999) throw ArithmeticException("Invalid operation")
        if (n == 0) return ONE
        if (context.precision == 0) {
            var exact = ONE
            repeat(n) { exact = exact.multiply(this) }
            return exact
        }
        val working = MathContext(context.precision + n.toString().length + 1, context.roundingMode)
        var result = ONE
        var seen = false
        for (bit in 30 downTo 0) {
            if (seen) result = result.multiply(result, working)
            if (n and (1 shl bit) != 0) {
                seen = true
                result = result.multiply(this, working)
            }
        }
        return result.round(context)
    }

    /** This number in at most the digits of [context]. */
    fun round(context: MathContext): BigDecimal {
        val over = precision() - context.precision
        if (context.precision == 0 || over <= 0) return this
        var rounded = divideRounded(digits, jsPowerOfTen(over), context.roundingMode)
        var scale = places - over
        // 999.5 in three digits is 1000, one digit more: 1.00E+3.
        if (countDigits(rounded) > context.precision) {
            rounded = jsDivide(rounded, jsPowerOfTen(1))
            scale--
        }
        return BigDecimal(rounded, scale)
    }

    /** The same number without zeros at its end; zero is plain 0. */
    fun stripTrailingZeros(): BigDecimal {
        if (signum() == 0) return ZERO
        var stripped = digits
        var scale = places
        while (jsEndsInZero(stripped)) {
            stripped = jsDivide(stripped, jsPowerOfTen(1))
            scale--
        }
        return BigDecimal(stripped, scale)
    }

    /** The number with its point [n] digits further left; the result has no negative scale. */
    fun movePointLeft(n: Int): BigDecimal {
        val scale = places + n
        return if (scale >= 0) BigDecimal(digits, scale) else BigDecimal(at(0), 0)
    }

    fun toBigInteger() = BigInteger(whole())
    fun toInt(): Int = jsText(jsWrap(whole(), 32)).toInt()
    fun toLong(): Long = jsText(jsWrap(whole(), 64)).toLong()
    fun toDouble(): Double = toString().toDouble()

    operator fun plus(other: BigDecimal) = add(other)
    operator fun minus(other: BigDecimal) = subtract(other)
    operator fun times(other: BigDecimal) = multiply(other)

    /** As Kotlin's operator on the JVM: at this number's scale, halves to the even digit. */
    operator fun div(other: BigDecimal) = divide(other, RoundingMode.HALF_EVEN)
    operator fun rem(other: BigDecimal) = remainder(other)
    operator fun unaryMinus() = negate()

    /** By value: 2.0 and 2.00 compare as equal, though they are not [equals]. */
    override fun compareTo(other: BigDecimal): Int {
        val scale = maxOf(places, other.places)
        return jsCompare(at(scale), other.at(scale))
    }

    override fun equals(other: Any?): Boolean = other is BigDecimal && places == other.places && jsCompare(digits, other.digits) == 0
    override fun hashCode(): Int = 31 * jsText(digits).hashCode() + places

    /** Every digit, without an exponent. */
    fun toPlainString(): String {
        val sign = if (signum() < 0) "-" else ""
        val text = jsText(jsAbs(digits))
        if (places <= 0) return if (signum() == 0) "0" else sign + text + "0".repeat(-places)
        val padded = text.padStart(places + 1, '0')
        return sign + padded.substring(0, padded.length - places) + "." + padded.substring(padded.length - places)
    }

    /** As Java writes it: plain while the number is neither huge nor tiny, else with `E`. */
    override fun toString(): String {
        val text = jsText(jsAbs(digits))
        val exponent = text.length - 1 - places
        if (places >= 0 && exponent >= -6) return toPlainString()
        val sign = if (signum() < 0) "-" else ""
        val mantissa = if (text.length > 1) text.substring(0, 1) + "." + text.substring(1) else text
        return sign + mantissa + (if (exponent == 0) "" else "E" + (if (exponent > 0) "+" else "") + exponent)
    }

    // The digits this number has at [scale], which is not below its own.
    private fun at(scale: Int): JsAny = if (scale == places) digits else jsMultiply(digits, jsPowerOfTen(scale - places))

    // The number without its fraction.
    private fun whole(): JsAny = if (places <= 0) at(0) else jsDivide(digits, jsPowerOfTen(places))

    private class Parts(val digits: JsAny, val places: Int)

    companion object {
        val ZERO = BigDecimal(0)
        val ONE = BigDecimal(1)
        val TEN = BigDecimal(10)

        fun valueOf(value: Long) = BigDecimal(value)

        /** The number as [value] prints, not as it is held: 0.1 and not its 55 digits. */
        fun valueOf(value: Double) = BigDecimal(value.toString())

        private fun parseDecimal(text: String): Parts {
            val mark = text.indexOfFirst { it == 'e' || it == 'E' }
            val number = if (mark < 0) text else text.substring(0, mark)
            val exponent = if (mark < 0) 0 else text.substring(mark + 1).removePrefix("+").toIntOrNull() ?: throw NumberFormatException(text)
            val negative = number.startsWith("-")
            val unsigned = if (negative || number.startsWith("+")) number.substring(1) else number
            val point = unsigned.indexOf('.')
            val all = if (point < 0) unsigned else unsigned.removeRange(point, point + 1)
            if (all.isEmpty() || all.any { it !in '0'..'9' }) throw NumberFormatException(text)
            val fraction = if (point < 0) 0 else unsigned.length - point - 1
            return Parts(jsBig((if (negative) "-" else "") + all), fraction - exponent)
        }

        private fun exactly(value: Double): Parts {
            if (!value.isFinite()) throw NumberFormatException("Infinite or NaN")
            if (value == 0.0) return Parts(jsBig("0"), 0)
            val bits = value.toRawBits()
            val raised = ((bits ushr 52) and 0x7ff).toInt()
            var mantissa = bits and 0xfffffffffffffL
            var power = -1074
            if (raised != 0) {
                mantissa = mantissa or (1L shl 52)
                power = raised - 1075
            }
            while (mantissa and 1L == 0L) {
                mantissa = mantissa ushr 1
                power++
            }
            val whole = jsBig((if (bits < 0) "-" else "") + mantissa)
            // A half is five tenths: every halving adds a digit behind the point.
            return if (power >= 0) Parts(jsMultiply(whole, jsPower("2", power)), 0) else Parts(jsMultiply(whole, jsPower("5", -power)), -power)
        }
    }
}

private fun parseWhole(text: String): JsAny {
    val unsigned = text.removePrefix("-").removePrefix("+")
    if (unsigned.isEmpty() || unsigned.any { it !in '0'..'9' }) throw NumberFormatException(text)
    return jsBig(text.removePrefix("+"))
}

private fun countDigits(value: JsAny): Int = jsText(jsAbs(value)).length

/** [top] / [bottom] as a whole number, the fraction rounded by [mode]; [bottom] is above zero. */
private fun divideRounded(top: JsAny, bottom: JsAny, mode: RoundingMode): JsAny {
    val quotient = jsDivide(top, bottom)
    val rest = jsAbs(jsRemainder(top, bottom))
    if (jsSign(rest) == 0) return quotient
    val sign = jsSign(top)
    val half = jsCompare(jsAdd(rest, rest), bottom)
    val away = when (mode) {
        RoundingMode.UP -> true
        RoundingMode.DOWN -> false
        RoundingMode.CEILING -> sign > 0
        RoundingMode.FLOOR -> sign < 0
        RoundingMode.HALF_UP -> half >= 0
        RoundingMode.HALF_DOWN -> half > 0
        RoundingMode.HALF_EVEN -> half > 0 || (half == 0 && !jsIsEven(quotient))
    }
    return if (away) jsAdd(quotient, jsBig(sign.toString())) else quotient
}

private fun jsBig(text: String): JsAny = js("BigInt(text)")
private fun jsAdd(a: JsAny, b: JsAny): JsAny = js("a + b")
private fun jsSubtract(a: JsAny, b: JsAny): JsAny = js("a - b")
private fun jsMultiply(a: JsAny, b: JsAny): JsAny = js("a * b")
private fun jsDivide(a: JsAny, b: JsAny): JsAny = js("a / b")
private fun jsRemainder(a: JsAny, b: JsAny): JsAny = js("a % b")
private fun jsNegate(a: JsAny): JsAny = js("-a")
private fun jsAbs(a: JsAny): JsAny = js("a < 0n ? -a : a")
private fun jsSign(a: JsAny): Int = js("a > 0n ? 1 : a < 0n ? -1 : 0")
private fun jsCompare(a: JsAny, b: JsAny): Int = js("a < b ? -1 : a > b ? 1 : 0")
private fun jsIsEven(a: JsAny): Boolean = js("a % 2n === 0n")
private fun jsEndsInZero(a: JsAny): Boolean = js("a !== 0n && a % 10n === 0n")
private fun jsPowerOfTen(n: Int): JsAny = js("10n ** BigInt(n)")
private fun jsPower(base: String, n: Int): JsAny = js("BigInt(base) ** BigInt(n)")
private fun jsWrap(a: JsAny, bits: Int): JsAny = js("BigInt.asIntN(bits, a)")
private fun jsText(a: JsAny): String = js("a.toString()")
