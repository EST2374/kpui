package dev.kpui.examples.platform

/**
 * A whole number of any size, for [PlainDecimal]: a sign and the digits, nine of them to an `Int`
 * with the lowest first. Decimal digits make what a decimal number asks all the time cheap: how
 * many digits it has, whether it ends in a zero, and a power of ten more or less.
 */
internal class Whole private constructor(val sign: Int, private val parts: IntArray) : Comparable<Whole> {
    /** How many decimal digits it has; zero has one. */
    val digits: Int
        get() {
            if (parts.isEmpty()) return 1
            var top = parts[parts.size - 1]
            var count = (parts.size - 1) * PART_DIGITS
            while (top > 0) {
                top /= 10
                count++
            }
            return count
        }

    val isEven: Boolean get() = parts.isEmpty() || parts[0] % 2 == 0

    /** Whether it can lose a zero at its end; zero itself cannot. */
    val endsInZero: Boolean get() = parts.isNotEmpty() && parts[0] % 10 == 0

    fun abs(): Whole = if (sign < 0) Whole(1, parts) else this

    operator fun unaryMinus(): Whole = if (sign == 0) this else Whole(-sign, parts)

    operator fun plus(other: Whole): Whole = when {
        sign == 0 -> other
        other.sign == 0 -> this
        sign == other.sign -> Whole(sign, added(parts, other.parts))
        else -> {
            val order = compared(parts, other.parts)
            when {
                order == 0 -> ZERO
                order > 0 -> Whole(sign, subtracted(parts, other.parts))
                else -> Whole(other.sign, subtracted(other.parts, parts))
            }
        }
    }

    operator fun minus(other: Whole): Whole = this + -other

    operator fun times(other: Whole): Whole {
        if (sign == 0 || other.sign == 0) return ZERO
        return Whole(sign * other.sign, multiplied(parts, other.parts))
    }

    /** The quotient without its fraction: towards zero. */
    operator fun div(other: Whole): Whole = divided(other).first

    /** What is left of the division towards zero; it has this number's sign. */
    operator fun rem(other: Whole): Whole = divided(other).second

    /** The quotient towards zero and what is left, which has this number's sign. */
    fun divided(other: Whole): Pair<Whole, Whole> {
        if (other.sign == 0) throw ArithmeticException("Division by zero")
        if (compared(parts, other.parts) < 0) return ZERO to this
        val (quotient, rest) = if (other.parts.size == 1) dividedByPart(parts, other.parts[0]) else dividedLong(parts, other.parts)
        return of(sign * other.sign, quotient) to of(sign, rest)
    }

    /** This number with [count] zeros more at its end. */
    fun timesPowerOfTen(count: Int): Whole {
        if (sign == 0 || count == 0) return this
        val whole = count / PART_DIGITS
        val scaled = multipliedByPart(parts, POWERS[count % PART_DIGITS])
        val moved = IntArray(scaled.size + whole)
        scaled.copyInto(moved, whole)
        return Whole(sign, moved)
    }

    /** This number without its last [count] digits, towards zero, and those digits with its sign. */
    fun dividedByPowerOfTen(count: Int): Pair<Whole, Whole> {
        if (sign == 0 || count == 0) return this to ZERO
        val whole = count / PART_DIGITS
        if (whole >= parts.size) return ZERO to this
        val low = of(sign, parts.copyOfRange(0, whole))
        val high = parts.copyOfRange(whole, parts.size)
        val power = POWERS[count % PART_DIGITS]
        if (power == 1) return of(sign, high) to low
        val (quotient, rest) = dividedByPart(high, power)
        return of(sign, quotient) to (of(sign, rest).timesPowerOfTen(whole * PART_DIGITS) + low)
    }

    /** The low [bits] of the number as a `Long` holds them, which is what Java's `longValue` gives. */
    fun toLong(): Long {
        var value = 0L
        for (i in parts.indices.reversed()) value = value * BASE + parts[i]
        return if (sign < 0) -value else value
    }

    override fun compareTo(other: Whole): Int = when {
        sign != other.sign -> sign.compareTo(other.sign)
        sign >= 0 -> compared(parts, other.parts)
        else -> compared(other.parts, parts)
    }

    override fun equals(other: Any?): Boolean = other is Whole && sign == other.sign && parts.contentEquals(other.parts)

    override fun hashCode(): Int = 31 * parts.contentHashCode() + sign

    override fun toString(): String {
        if (parts.isEmpty()) return "0"
        val text = StringBuilder(parts.size * PART_DIGITS + 1)
        if (sign < 0) text.append('-')
        text.append(parts[parts.size - 1])
        for (i in parts.size - 2 downTo 0) text.append(parts[i].toString().padStart(PART_DIGITS, '0'))
        return text.toString()
    }

    companion object {
        private const val PART_DIGITS = 9
        private const val BASE = 1_000_000_000L
        private val POWERS = intArrayOf(1, 10, 100, 1_000, 10_000, 100_000, 1_000_000, 10_000_000, 100_000_000)

        val ZERO = Whole(0, IntArray(0))
        val ONE = of(1L)
        val TWO = of(2L)
        val FIVE = of(5L)

        fun of(value: Long): Whole {
            if (value == 0L) return ZERO
            // Long.MIN_VALUE has no positive twin; counted in negative numbers, every Long has its place.
            var rest = if (value > 0) -value else value
            val parts = IntArray(3)
            var size = 0
            while (rest != 0L) {
                parts[size++] = (-(rest % BASE)).toInt()
                rest /= BASE
            }
            return Whole(if (value < 0) -1 else 1, parts.copyOf(size))
        }

        /** The number [text] writes in digits, with a sign before them or none. Throws a [NumberFormatException] for anything else. */
        fun of(text: String): Whole {
            val negative = text.startsWith("-")
            val from = if (negative || text.startsWith("+")) 1 else 0
            if (from == text.length) throw NumberFormatException(text)
            for (i in from until text.length) if (text[i] !in '0'..'9') throw NumberFormatException(text)
            val parts = IntArray((text.length - from + PART_DIGITS - 1) / PART_DIGITS)
            var end = text.length
            for (i in parts.indices) {
                val start = maxOf(from, end - PART_DIGITS)
                var part = 0
                for (at in start until end) part = part * 10 + (text[at] - '0')
                parts[i] = part
                end = start
            }
            return of(if (negative) -1 else 1, parts)
        }

        /** 10 [count] times with itself. */
        fun powerOfTen(count: Int): Whole = ONE.timesPowerOfTen(count)

        /** [base] [count] times with itself, by squaring. */
        fun power(base: Whole, count: Int): Whole {
            var result = ONE
            var square = base
            var left = count
            while (left > 0) {
                if (left and 1 == 1) result *= square
                left = left shr 1
                if (left > 0) square *= square
            }
            return result
        }

        // A number of these parts with the sign it has, or zero when nothing but zeros is left of them.
        private fun of(sign: Int, parts: IntArray): Whole {
            var size = parts.size
            while (size > 0 && parts[size - 1] == 0) size--
            return if (size == 0) ZERO else Whole(sign, if (size == parts.size) parts else parts.copyOf(size))
        }

        private fun compared(a: IntArray, b: IntArray): Int {
            if (a.size != b.size) return a.size.compareTo(b.size)
            for (i in a.indices.reversed()) if (a[i] != b[i]) return a[i].compareTo(b[i])
            return 0
        }

        private fun added(a: IntArray, b: IntArray): IntArray {
            val long = if (a.size >= b.size) a else b
            val short = if (a.size >= b.size) b else a
            val sum = IntArray(long.size + 1)
            var carry = 0
            for (i in long.indices) {
                var part = long[i] + carry + if (i < short.size) short[i] else 0
                carry = 0
                if (part >= BASE) {
                    part -= BASE.toInt()
                    carry = 1
                }
                sum[i] = part
            }
            if (carry == 0) return sum.copyOf(long.size)
            sum[long.size] = carry
            return sum
        }

        // a less b, where a is the larger.
        private fun subtracted(a: IntArray, b: IntArray): IntArray {
            val difference = IntArray(a.size)
            var borrow = 0
            for (i in a.indices) {
                var part = a[i] - borrow - if (i < b.size) b[i] else 0
                borrow = 0
                if (part < 0) {
                    part += BASE.toInt()
                    borrow = 1
                }
                difference[i] = part
            }
            var size = difference.size
            while (size > 0 && difference[size - 1] == 0) size--
            return if (size == difference.size) difference else difference.copyOf(size)
        }

        private fun multiplied(a: IntArray, b: IntArray): IntArray {
            if (b.size == 1) return multipliedByPart(a, b[0])
            if (a.size == 1) return multipliedByPart(b, a[0])
            val product = IntArray(a.size + b.size)
            for (i in a.indices) {
                val factor = a[i].toLong()
                if (factor == 0L) continue
                var carry = 0L
                for (j in b.indices) {
                    // Below 10^18 + 2 * 10^9, which a Long holds.
                    val part = product[i + j] + factor * b[j] + carry
                    product[i + j] = (part % BASE).toInt()
                    carry = part / BASE
                }
                product[i + b.size] = carry.toInt()
            }
            return if (product[product.size - 1] == 0) product.copyOf(product.size - 1) else product
        }

        private fun multipliedByPart(a: IntArray, factor: Int): IntArray {
            if (factor == 1) return a
            val product = IntArray(a.size + 1)
            var carry = 0L
            for (i in a.indices) {
                val part = a[i].toLong() * factor + carry
                product[i] = (part % BASE).toInt()
                carry = part / BASE
            }
            if (carry == 0L) return product.copyOf(a.size)
            product[a.size] = carry.toInt()
            return product
        }

        private fun dividedByPart(a: IntArray, divisor: Int): Pair<IntArray, IntArray> {
            val quotient = IntArray(a.size)
            var rest = 0L
            for (i in a.indices.reversed()) {
                val part = rest * BASE + a[i]
                quotient[i] = (part / divisor).toInt()
                rest = part % divisor
            }
            return quotient to intArrayOf(rest.toInt())
        }

        // Long division as on paper, a digit of the quotient guessed from the two highest parts and put right
        // (Knuth's algorithm D, with parts of nine digits for his digits). b has two parts or more and is not above a.
        private fun dividedLong(a: IntArray, b: IntArray): Pair<IntArray, IntArray> {
            // Both times the same, so that b's highest part is at least half the base: then a guess is at most two too high.
            val scale = (BASE / (b[b.size - 1] + 1)).toInt()
            val u = multipliedByPart(a, scale).let { if (it.size == a.size) it.copyOf(a.size + 1) else it }
            val v = multipliedByPart(b, scale)
            val n = v.size
            val m = u.size - n - 1
            val quotient = IntArray(m + 1)
            val top = v[n - 1].toLong()
            val second = v[n - 2].toLong()
            for (j in m downTo 0) {
                val head = u[j + n] * BASE + u[j + n - 1]
                var guess = head / top
                var rest = head % top
                while (guess >= BASE || guess * second > rest * BASE + u[j + n - 2]) {
                    guess--
                    rest += top
                    if (rest >= BASE) break
                }
                // u less guess times v, from where the guess stands.
                var borrow = 0L
                var carry = 0L
                for (i in 0 until n) {
                    val product = guess * v[i] + carry
                    carry = product / BASE
                    var part = u[i + j] - borrow - product % BASE
                    borrow = 0
                    if (part < 0) {
                        part += BASE
                        borrow = 1
                    }
                    u[i + j] = part.toInt()
                }
                var last = u[j + n] - borrow - carry
                if (last < 0) {
                    // The guess was one too high after all: v goes back on.
                    guess--
                    var over = 0
                    for (i in 0 until n) {
                        var part = u[i + j] + v[i] + over
                        over = 0
                        if (part >= BASE) {
                            part -= BASE.toInt()
                            over = 1
                        }
                        u[i + j] = part
                    }
                    last += over
                    last += BASE
                    last %= BASE
                }
                u[j + n] = last.toInt()
                quotient[j] = guess.toInt()
            }
            return quotient to dividedByPart(u.copyOf(n), scale).first
        }
    }
}
