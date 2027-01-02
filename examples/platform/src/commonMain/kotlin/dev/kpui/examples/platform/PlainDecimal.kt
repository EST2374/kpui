package dev.kpui.examples.platform

/** How a number that does not fit is rounded, for [PlainDecimal]: Java's `RoundingMode`, name for name. */
enum class PlainRounding { UP, DOWN, CEILING, FLOOR, HALF_UP, HALF_DOWN, HALF_EVEN, UNNECESSARY }

/** How many digits a result of [PlainDecimal] keeps and how the rest is rounded; a precision of 0 keeps all. */
class PlainContext(internal val precision: Int, internal val mode: PlainRounding) {
    init {
        require(precision >= 0) { "Digits < 0" }
    }

    override fun equals(other: Any?): Boolean = other is PlainContext && precision == other.precision && mode == other.mode
    override fun hashCode(): Int = precision * 8 + mode.ordinal
    override fun toString(): String = "precision=$precision roundingMode=$mode"

    /** The contexts Java names, for the code that still calls them by its names. */
    companion object {
        /** Every digit. */
        val UNLIMITED = PlainContext(0, PlainRounding.HALF_UP)

        /** 7 digits, halves to the even digit. */
        val DECIMAL32 = PlainContext(7, PlainRounding.HALF_EVEN)

        /** 16 digits, halves to the even digit. */
        val DECIMAL64 = PlainContext(16, PlainRounding.HALF_EVEN)

        /** 34 digits, halves to the even digit. */
        val DECIMAL128 = PlainContext(34, PlainRounding.HALF_EVEN)
    }
}

/**
 * A decimal number of any size in Kotlin alone: [Decimal] where there is no JVM, on Linux and in a
 * browser. A whole number and how many of its digits follow the point ([scale]; a negative one
 * stands for zeros before it). The names, the scales and the rounding are those of Java's
 * `BigDecimal`, digit for digit, so that a calculator shows the same here as on a phone; the tests
 * hold it to Java's answers. It lies in common code so that the JVM can run those tests.
 */
class PlainDecimal private constructor(private val digits: Whole, private val places: Int) : Comparable<PlainDecimal> {
    private constructor(parts: Parts) : this(parts.digits, parts.places)

    /** The number [text] writes: digits, a point, and an exponent after `E`. Throws a [NumberFormatException] for anything else. */
    constructor(text: String) : this(parse(text))

    /** The whole number [value], with nothing after the point. */
    constructor(value: Int) : this(Whole.of(value.toLong()), 0)

    /** The whole number [value], with nothing after the point. */
    constructor(value: Long) : this(Whole.of(value), 0)

    /** Exactly the number the double holds, which for 0.1 is 55 digits long. */
    constructor(value: Double) : this(exactly(value))

    /** -1, 0 or 1. */
    fun signum(): Int = digits.sign

    /** How many of its digits follow the point; a negative count stands for zeros before it. */
    fun scale(): Int = places

    /** How many digits the number has without its scale; 1 for zero. */
    fun precision(): Int = digits.digits

    /** The number without its sign. */
    fun abs(): PlainDecimal = if (signum() < 0) negate() else this

    /** The number with the other sign. */
    fun negate(): PlainDecimal = PlainDecimal(-digits, places)

    /** The sum with every digit, at the larger of the two scales. */
    fun add(other: PlainDecimal): PlainDecimal {
        val scale = maxOf(places, other.places)
        return PlainDecimal(at(scale) + other.at(scale), scale)
    }

    /** The sum in the digits [context] allows. */
    fun add(other: PlainDecimal, context: PlainContext): PlainDecimal {
        // Java gives a zero the scale of the two, and the other number as it is rounded.
        if (context.precision > 0 && (signum() == 0 || other.signum() == 0)) return addZero(other, context)
        return add(other).round(context)
    }

    /** The difference with every digit, at the larger of the two scales. */
    fun subtract(other: PlainDecimal): PlainDecimal = add(other.negate())

    /** The difference in the digits [context] allows. */
    fun subtract(other: PlainDecimal, context: PlainContext): PlainDecimal = add(other.negate(), context)

    /** The product with every digit; its scale is the sum of the two. */
    fun multiply(other: PlainDecimal): PlainDecimal = PlainDecimal(digits * other.digits, places + other.places)

    /** The product in the digits [context] allows. */
    fun multiply(other: PlainDecimal, context: PlainContext): PlainDecimal = multiply(other).round(context)

    /**
     * The quotient in the digits [context] allows. One that comes out even loses the zeros at
     * its end, down to the scale the two numbers' scales give: 1 / 4 is 0.25 and 6 / 2 is 3.
     */
    fun divide(other: PlainDecimal, context: PlainContext): PlainDecimal {
        if (context.precision == 0) return divide(other)
        if (other.signum() == 0) throw ArithmeticException(if (signum() == 0) "Division undefined" else "Division by zero")
        val preferred = places - other.places
        if (signum() == 0) return PlainDecimal(Whole.ZERO, preferred)
        var shift = context.precision - (precision() - other.precision())
        var top = digits.abs()
        var bottom = other.digits.abs()
        if (shift >= 0) top = top.timesPowerOfTen(shift) else bottom = bottom.timesPowerOfTen(-shift)
        // The quotient has the wanted digits or one more; with one more, a tenth of it is asked for.
        if ((top / bottom).digits > context.precision) {
            bottom = bottom.timesPowerOfTen(1)
            shift--
        }
        val even = (top % bottom).sign == 0
        if (signum() * other.signum() < 0) top = -top
        var quotient = divideRounded(top, bottom, context.mode)
        var scale = preferred + shift
        if (quotient.digits > context.precision) {
            quotient = quotient.dividedByPowerOfTen(1).first
            scale--
        }
        if (even) {
            while (scale > preferred && quotient.endsInZero) {
                quotient = quotient.dividedByPowerOfTen(1).first
                scale--
            }
        }
        return PlainDecimal(quotient, scale)
    }

    /**
     * The quotient with every digit, as near to the scale the two numbers' scales give as it can be
     * written. Throws an [ArithmeticException] for one whose digits never end, such as 1 / 3.
     */
    fun divide(other: PlainDecimal): PlainDecimal {
        if (other.signum() == 0) throw ArithmeticException(if (signum() == 0) "Division undefined" else "Division by zero")
        val preferred = places - other.places
        if (signum() == 0) return PlainDecimal(Whole.ZERO, preferred)
        // A quotient that ends has no more digits than this, which is Java's bound for it.
        val most = precision() + kotlin.math.ceil(10.0 * other.precision() / 3.0).toInt()
        val quotient = try {
            divide(other, PlainContext(most, PlainRounding.UNNECESSARY))
        } catch (e: ArithmeticException) {
            throw ArithmeticException("Non-terminating decimal expansion; no exact representable decimal result.")
        }
        return if (preferred > quotient.places) quotient.setScale(preferred, PlainRounding.UNNECESSARY) else quotient
    }

    /** This number with [scale] places after the point, rounded where it has more. */
    fun setScale(scale: Int, mode: PlainRounding): PlainDecimal =
        PlainDecimal(if (scale >= places) at(scale) else divideRounded(digits, Whole.powerOfTen(places - scale), mode), scale)

    /** The quotient at this number's own scale. */
    fun divide(other: PlainDecimal, mode: PlainRounding): PlainDecimal {
        if (other.signum() == 0) throw ArithmeticException(if (signum() == 0) "Division undefined" else "Division by zero")
        var top = digits
        var bottom = other.digits
        if (other.places >= 0) top = top.timesPowerOfTen(other.places) else bottom = bottom.timesPowerOfTen(-other.places)
        if (bottom.sign < 0) {
            top = -top
            bottom = -bottom
        }
        return PlainDecimal(divideRounded(top, bottom, mode), places)
    }

    /**
     * The quotient as far as whole numbers go, towards zero: 7.5 / 2 is 3. It is written as near to
     * the scale the two numbers' scales give as its zeros allow.
     */
    fun divideToIntegralValue(other: PlainDecimal): PlainDecimal {
        val preferred = places - other.places
        if (magnitude().compareTo(other.magnitude()) < 0) return PlainDecimal(Whole.ZERO, preferred)
        if (signum() == 0 && other.signum() != 0) return PlainDecimal(Whole.ZERO, preferred)
        // Digits enough for every digit before the point; what follows it is cut off.
        val most = precision() + kotlin.math.ceil(10.0 * other.precision() / 3.0).toLong() + kotlin.math.abs(places.toLong() - other.places) + 2
        var quotient = divide(other, PlainContext(minOf(most, Int.MAX_VALUE.toLong()).toInt(), PlainRounding.DOWN))
        if (quotient.places > 0) quotient = quotient.setScale(0, PlainRounding.DOWN).stripZerosDownTo(preferred)
        if (quotient.places < preferred) quotient = quotient.setScale(preferred, PlainRounding.UNNECESSARY)
        return quotient
    }

    /**
     * The same in the digits of [context]; a quotient with more digits before the point than those is
     * an [ArithmeticException].
     */
    fun divideToIntegralValue(other: PlainDecimal, context: PlainContext): PlainDecimal {
        if (context.precision == 0 || magnitude().compareTo(other.magnitude()) < 0) return divideToIntegralValue(other)
        val preferred = places - other.places
        var result = divide(other, PlainContext(context.precision, PlainRounding.DOWN))
        if (result.places < 0) {
            // A whole number already: it is the whole quotient if what it leaves is less than the divisor.
            if (subtract(result.multiply(other)).magnitude().compareTo(other.magnitude()) >= 0) throw ArithmeticException("Division impossible")
        } else if (result.places > 0) {
            result = result.setScale(0, PlainRounding.DOWN)
        }
        val room = context.precision - result.precision()
        return if (preferred > result.places && room > 0) result.setScale(result.places + minOf(room, preferred - result.places), PlainRounding.UNNECESSARY)
        else result.stripZerosDownTo(preferred)
    }

    /** What is left after dividing as far as whole numbers go; it has this number's sign. */
    fun remainder(other: PlainDecimal): PlainDecimal = subtract(divideToIntegralValue(other).multiply(other))

    /**
     * What is left when the whole quotient has to fit into the digits of [context]; it is not rounded
     * itself, as in Java.
     */
    fun remainder(other: PlainDecimal, context: PlainContext): PlainDecimal = subtract(divideToIntegralValue(other, context).multiply(other))

    /**
     * This number [n] times with itself, in the digits of [context]: by squaring, each step
     * rounded with a few digits to spare, as Java does.
     */
    fun pow(n: Int, context: PlainContext): PlainDecimal {
        if (context.precision == 0) return pow(n)
        if (n < -999_999_999 || n > 999_999_999) throw ArithmeticException("Invalid operation")
        if (n == 0) return ONE
        val count = kotlin.math.abs(n)
        val length = count.toString().length
        if (length > context.precision) throw ArithmeticException("Invalid operation")
        val working = PlainContext(context.precision + length + 1, context.mode)
        var result = ONE
        var seen = false
        for (bit in 30 downTo 0) {
            if (seen) result = result.multiply(result, working)
            if (count and (1 shl bit) != 0) {
                seen = true
                result = result.multiply(this, working)
            }
        }
        if (n < 0) result = ONE.divide(result, working)
        return result.round(context)
    }

    /** This number [n] times with itself, with every digit. */
    fun pow(n: Int): PlainDecimal {
        if (n < 0 || n > 999_999_999) throw ArithmeticException("Invalid operation")
        return PlainDecimal(Whole.power(digits, n), places * n)
    }

    /** This number in at most the digits of [context]. */
    fun round(context: PlainContext): PlainDecimal {
        val over = precision() - context.precision
        if (context.precision == 0 || over <= 0) return this
        var rounded = divideRounded(digits, Whole.powerOfTen(over), context.mode)
        var scale = places - over
        // 999.5 in three digits is 1000, one digit more: 1.00E+3.
        if (rounded.digits > context.precision) {
            rounded = rounded.dividedByPowerOfTen(1).first
            scale--
        }
        return PlainDecimal(rounded, scale)
    }

    /** The same number without zeros at its end; zero is plain 0. */
    fun stripTrailingZeros(): PlainDecimal {
        if (signum() == 0) return ZERO
        var stripped = digits
        var scale = places
        while (stripped.endsInZero) {
            stripped = stripped.dividedByPowerOfTen(1).first
            scale--
        }
        return PlainDecimal(stripped, scale)
    }

    /** The number with its point [n] digits further left; the result has no negative scale. */
    fun movePointLeft(n: Int): PlainDecimal {
        val scale = places + n
        return if (scale >= 0) PlainDecimal(digits, scale) else PlainDecimal(digits.timesPowerOfTen(-scale), 0)
    }

    /** The number without its fraction, in the 32 bits an `Int` has: one that does not fit is cut to them, as in Java. */
    fun toInt(): Int = toLong().toInt()

    /** The number without its fraction, in the 64 bits a `Long` has. */
    fun toLong(): Long = whole().toLong()

    /** The double nearest to the number. */
    fun toDouble(): Double = toString().toDouble()

    /** [add]. */
    operator fun plus(other: PlainDecimal): PlainDecimal = add(other)

    /** [subtract]. */
    operator fun minus(other: PlainDecimal): PlainDecimal = subtract(other)

    /** [multiply]. */
    operator fun times(other: PlainDecimal): PlainDecimal = multiply(other)

    /** As Kotlin's operator on the JVM: at this number's scale, halves to the even digit. */
    operator fun div(other: PlainDecimal): PlainDecimal = divide(other, PlainRounding.HALF_EVEN)

    /** [remainder]. */
    operator fun rem(other: PlainDecimal): PlainDecimal = remainder(other)

    /** [negate]. */
    operator fun unaryMinus(): PlainDecimal = negate()

    /** By value: 2.0 and 2.00 compare as equal, though they are not [equals]. */
    override fun compareTo(other: PlainDecimal): Int {
        if (signum() != other.signum()) return signum().compareTo(other.signum())
        val scale = maxOf(places, other.places)
        return at(scale).compareTo(other.at(scale))
    }

    override fun equals(other: Any?): Boolean = other is PlainDecimal && places == other.places && digits == other.digits
    override fun hashCode(): Int = 31 * digits.hashCode() + places

    /** Every digit, without an exponent. */
    fun toPlainString(): String {
        val sign = if (signum() < 0) "-" else ""
        val text = digits.abs().toString()
        if (places <= 0) return if (signum() == 0) "0" else sign + text + "0".repeat(-places)
        val padded = text.padStart(places + 1, '0')
        return sign + padded.substring(0, padded.length - places) + "." + padded.substring(padded.length - places)
    }

    /** As Java writes it: plain while the number is neither huge nor tiny, else with `E`. */
    override fun toString(): String {
        val text = digits.abs().toString()
        val exponent = text.length - 1 - places.toLong()
        if (places >= 0 && exponent >= -6) return toPlainString()
        val sign = if (signum() < 0) "-" else ""
        val mantissa = if (text.length > 1) text.substring(0, 1) + "." + text.substring(1) else text
        return sign + mantissa + (if (exponent == 0L) "" else "E" + (if (exponent > 0) "+" else "") + exponent)
    }

    // The sum with a zero among the two, as Java's `add` with a context has it.
    private fun addZero(other: PlainDecimal, context: PlainContext): PlainDecimal {
        val preferred = maxOf(places, other.places)
        if (signum() == 0 && other.signum() == 0) return PlainDecimal(Whole.ZERO, preferred)
        val rounded = (if (signum() == 0) other else this).round(context)
        if (rounded.places == preferred) return rounded
        if (rounded.places > preferred) return rounded.stripZerosDownTo(preferred)
        // Zeros are put on as far as the digits allow.
        val room = context.precision - rounded.precision()
        return rounded.setScale(if (room >= preferred - rounded.places) preferred else rounded.places + room, PlainRounding.UNNECESSARY)
    }

    private fun stripZerosDownTo(scale: Int): PlainDecimal {
        var stripped = digits
        var now = places
        while (now > scale && stripped.endsInZero) {
            stripped = stripped.dividedByPowerOfTen(1).first
            now--
        }
        return PlainDecimal(stripped, now)
    }

    // The number without its sign, to compare sizes.
    private fun magnitude(): PlainDecimal = if (signum() < 0) negate() else this

    // The digits this number has at [scale], which is not below its own.
    private fun at(scale: Int): Whole = if (scale == places) digits else digits.timesPowerOfTen(scale - places)

    // The number without its fraction.
    private fun whole(): Whole = if (places <= 0) at(0) else digits.dividedByPowerOfTen(places).first

    private class Parts(val digits: Whole, val places: Int)

    /** The numbers and makers Java's `BigDecimal` has beside its constructors. */
    companion object {
        /** 0, with nothing after the point. */
        val ZERO = PlainDecimal(0)

        /** 1, with nothing after the point. */
        val ONE = PlainDecimal(1)

        /** 10, with nothing after the point. */
        val TEN = PlainDecimal(10)

        /** The whole number [value]. */
        fun valueOf(value: Long): PlainDecimal = PlainDecimal(value)

        /** The number as [value] prints, not as it is held: 0.1 and not its 55 digits. */
        fun valueOf(value: Double): PlainDecimal {
            if (!value.isFinite()) throw NumberFormatException("Infinite or NaN")
            return PlainDecimal(value.toString())
        }

        private fun parse(text: String): Parts {
            val mark = text.indexOfFirst { it == 'e' || it == 'E' }
            val number = if (mark < 0) text else text.substring(0, mark)
            val exponent = if (mark < 0) 0L else exponentOf(text.substring(mark + 1)) ?: throw NumberFormatException(text)
            val negative = number.startsWith("-")
            val unsigned = if (negative || number.startsWith("+")) number.substring(1) else number
            val point = unsigned.indexOf('.')
            val all = if (point < 0) unsigned else unsigned.removeRange(point, point + 1)
            if (all.isEmpty() || all.any { it !in '0'..'9' }) throw NumberFormatException(text)
            val fraction = if (point < 0) 0 else unsigned.length - point - 1
            val places = fraction.toLong() - exponent
            if (places < Int.MIN_VALUE || places > Int.MAX_VALUE) throw NumberFormatException(text)
            return Parts(Whole.of((if (negative) "-" else "") + all), places.toInt())
        }

        // Digits with a sign before them or none, as Java reads an exponent: "+3", "-07".
        private fun exponentOf(text: String): Long? {
            val digits = if (text.startsWith("+") || text.startsWith("-")) text.substring(1) else text
            if (digits.isEmpty() || digits.length > 10 || digits.any { it !in '0'..'9' }) return null
            // Ten digits are more than a scale holds; whether the scale fits is decided with the fraction's length.
            return digits.toLong().let { if (text.startsWith("-")) -it else it }
        }

        private fun exactly(value: Double): Parts {
            if (!value.isFinite()) throw NumberFormatException("Infinite or NaN")
            if (value == 0.0) return Parts(Whole.ZERO, 0)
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
            val whole = Whole.of(if (bits < 0) -mantissa else mantissa)
            // A half is five tenths: every halving adds a digit behind the point.
            return if (power >= 0) Parts(whole * Whole.power(Whole.TWO, power), 0) else Parts(whole * Whole.power(Whole.FIVE, -power), -power)
        }

        /** [top] / [bottom] as a whole number, the fraction rounded by [mode]; [bottom] is above zero. */
        private fun divideRounded(top: Whole, bottom: Whole, mode: PlainRounding): Whole {
            val (quotient, left) = top.divided(bottom)
            if (left.sign == 0) return quotient
            val rest = left.abs()
            val sign = top.sign
            val half = (rest + rest).compareTo(bottom)
            val away = when (mode) {
                PlainRounding.UP -> true
                PlainRounding.DOWN -> false
                PlainRounding.CEILING -> sign > 0
                PlainRounding.FLOOR -> sign < 0
                PlainRounding.HALF_UP -> half >= 0
                PlainRounding.HALF_DOWN -> half > 0
                PlainRounding.HALF_EVEN -> half > 0 || (half == 0 && !quotient.isEven)
                PlainRounding.UNNECESSARY -> throw ArithmeticException("Rounding necessary")
            }
            return if (away) quotient + Whole.of(sign.toLong()) else quotient
        }
    }
}
