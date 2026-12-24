package java.lang

import kotlin.math.pow

/**
 * The functions of Java's `Math` the apps call. The JVM brings it into every file unasked; here
 * each package that uses it names it in a file of its own (`JavaLang.kt`).
 */
object Math {
    fun toRadians(degrees: Double): Double = degrees * 0.017453292519943295
    fun toDegrees(radians: Double): Double = radians * 57.29577951308232
    fun pow(base: Double, exponent: Double): Double = base.pow(exponent)

    fun abs(value: Int): Int = kotlin.math.abs(value)

    /** The quotient rounded down, where `/` rounds towards zero. */
    fun floorDiv(a: kotlin.Long, b: kotlin.Long): kotlin.Long = a.floorDiv(b)
    fun floorDiv(a: Int, b: Int): Int = a.floorDiv(b)

    /** The remainder with the sign of [b], where `%` has that of [a]. */
    fun floorMod(a: kotlin.Long, b: kotlin.Long): kotlin.Long = a.mod(b)
    fun floorMod(a: Int, b: Int): Int = a.mod(b)

    /** The nearest whole number, a half upwards. */
    fun round(value: Float): Int = kotlin.math.floor(value + 0.5f).toInt()
    fun round(value: Double): kotlin.Long = kotlin.math.floor(value + 0.5).toLong()
}

/** The functions of Java's `System` the apps call. */
object System {
    fun currentTimeMillis(): kotlin.Long = now().toLong()

    /** Counts evenly from some moment, also when the clock is set. */
    fun nanoTime(): kotlin.Long = (steady() * 1_000_000).toLong()

    /** A page has no such properties. */
    fun getProperty(@Suppress("UNUSED_PARAMETER") name: String): String? = null
}

private fun now(): Double = js("Date.now()")

private fun steady(): Double = js("performance.now()")
