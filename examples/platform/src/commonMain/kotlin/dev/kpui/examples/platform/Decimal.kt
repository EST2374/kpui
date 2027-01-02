package dev.kpui.examples.platform

/**
 * How a [Decimal] that does not fit is rounded: away from zero, towards it, up, down, or to the
 * nearest with a half going up, down or to the even digit. `UNNECESSARY` says that nothing may be
 * lost, and is an `ArithmeticException` where something would be. On the JVM and Android
 * `java.math.RoundingMode`.
 */
expect enum class Rounding { UP, DOWN, CEILING, FLOOR, HALF_UP, HALF_DOWN, HALF_EVEN, UNNECESSARY }

/**
 * How many digits a result keeps and how the rest is rounded; 0 digits keeps them all. On the JVM
 * and Android `java.math.MathContext`.
 */
expect class DecimalContext(precision: Int, mode: Rounding)

/**
 * A decimal number of any size that stays exact: 0.1 + 0.2 is 0.3, which Kotlin's library has no
 * type for. It is a whole number and a scale, the count of its digits after the point; 2.50 and 2.5
 * are the same value ([compareTo]) with different scales, and not [equals].
 *
 * On the JVM and Android it is `java.math.BigDecimal` itself, whose names these are. Where there
 * is no JVM it is [PlainDecimal], written to give Java's digits and scales.
 */
expect class Decimal : Comparable<Decimal> {
    /** The number [text] writes: digits, a point, and an exponent after `E`. Throws a [NumberFormatException] for anything else. */
    constructor(text: String)

    /** The whole number [value], with nothing after the point. */
    constructor(value: Int)

    /** Exactly the number the double holds, which for 0.1 is 55 digits long. Throws a [NumberFormatException] for one that is no number. */
    constructor(value: Double)

    /** -1, 0 or 1. */
    fun signum(): Int

    /** How many of its digits follow the point; a negative count stands for zeros before it. */
    fun scale(): Int

    /** How many digits the number has without its scale; 1 for zero. */
    fun precision(): Int

    /** The number without its sign. */
    fun abs(): Decimal

    /** The number with the other sign. */
    fun negate(): Decimal

    /** The sum with every digit, at the larger of the two scales. */
    fun add(other: Decimal): Decimal

    /** The sum in the digits [context] allows. */
    fun add(other: Decimal, context: DecimalContext): Decimal

    /** The difference with every digit, at the larger of the two scales. */
    fun subtract(other: Decimal): Decimal

    /** The difference in the digits [context] allows. */
    fun subtract(other: Decimal, context: DecimalContext): Decimal

    /** The product with every digit; its scale is the sum of the two. */
    fun multiply(other: Decimal): Decimal

    /** The product in the digits [context] allows. */
    fun multiply(other: Decimal, context: DecimalContext): Decimal

    /**
     * The quotient in the digits [context] allows. One that comes out even loses the zeros at its
     * end: 1 / 4 is 0.25. Throws an [ArithmeticException] for a division by zero.
     */
    fun divide(other: Decimal, context: DecimalContext): Decimal

    /** The quotient at this number's own scale. Throws an [ArithmeticException] for a division by zero. */
    fun divide(other: Decimal, mode: Rounding): Decimal

    /**
     * What is left after dividing as far as whole numbers go; it has this number's sign. The whole
     * quotient has to fit into the digits of [context], or it is an [ArithmeticException].
     */
    fun remainder(other: Decimal, context: DecimalContext): Decimal

    /** This number [n] times with itself, in the digits of [context]; for a negative [n] one divided by that. */
    fun pow(n: Int, context: DecimalContext): Decimal

    /** This number in at most the digits of [context]. */
    fun round(context: DecimalContext): Decimal

    /** This number with [scale] digits after the point, rounded where it has more. */
    fun setScale(scale: Int, mode: Rounding): Decimal

    /** The same value without zeros at its end. */
    fun stripTrailingZeros(): Decimal

    /** The number with its point [n] digits further left: a hundredth of it for 2. */
    fun movePointLeft(n: Int): Decimal

    /** By value: 2.0 and 2.00 compare as equal. */
    override fun compareTo(other: Decimal): Int

    /** Every digit, without an exponent. */
    fun toPlainString(): String

    /** The double nearest to this number. */
    fun toDouble(): Double

    /** The number without its fraction, in the 32 bits an `Int` has: what does not fit into them is cut off. */
    fun toInt(): Int
}
