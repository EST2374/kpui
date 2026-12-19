package dev.kpui.examples.apps.calculator

import dev.kpui.Entity

/** A number base of the programmer's mode, with the name its row shows. */
enum class NumberBase(val radix: Int, val label: String) {
    Hex(16, "HEX"), Dec(10, "DEC"), Oct(8, "OCT"), Bin(2, "BIN");

    /** [value] written in this base: hexadecimal, octal and binary as the 64 bits are (two's complement), decimal signed. */
    fun write(value: Long): String = when (this) {
        Hex -> java.lang.Long.toHexString(value).uppercase()
        Dec -> value.toString().replace('-', '−')
        Oct -> java.lang.Long.toOctalString(value)
        Bin -> java.lang.Long.toBinaryString(value)
    }
}

/**
 * The calculator's programmer mode (the maintainer's idea, as Windows' calculator has one):
 * whole numbers of 64 bits, typed in hexadecimal, decimal, octal or binary and shown in all four
 * at once, with `+ − × ÷ mod`, the shifts `<< >>` and the bitwise `AND OR XOR`, and NOT on the
 * number typed last. It is shown in place of the expression and fed by its own keys
 * ([press]).
 *
 * The binding is C's: `× ÷ mod` before `+ −`, then the shifts, then `AND`, `XOR`, `OR`. A
 * division rounds towards zero, and what does not fit in 64 bits wraps around, as in a
 * program.
 */
class ProgrammerModel : Entity() {
    /** Whether the mode shows instead of the expression. */
    var open: Boolean by state(false)

    /** The base the digits are typed in. */
    var base: NumberBase by state(NumberBase.Dec)

    /** What is typed: numbers and operators, a number never after a number. */
    var tokens: List<Any> by state(emptyList())
        private set

    /** Why the last `=` gave no answer, until the next key. */
    var error: String? by state(null)
        private set

    // Whether the tokens are the answer of the last "=": a digit then starts anew.
    private var evaluated = false

    /** Whether the key [key] does something in the [base]: a digit beyond it does not. */
    fun accepts(key: String): Boolean {
        val digit = digitOf(key) ?: return true
        return digit < base.radix
    }

    /**
     * Presses a key: a digit `0`–`9` or `a`–`f`, an operator (`+ − × ÷ mod << >> AND OR XOR`),
     * `NOT`, `±`, `⌫`, `C` or `=`.
     */
    fun press(key: String) {
        error = null
        val digit = digitOf(key)
        when {
            digit != null -> if (digit < base.radix) digit(digit)
            key in OPERATORS -> operator(key)
            key == "NOT" -> changeLast { it.inv() }
            key == "±" -> changeLast { -it }
            key == "⌫" -> backspace()
            key == "C" -> { tokens = emptyList(); evaluated = false }
            key == "=" -> equals()
        }
    }

    /** The value of what is typed, an operator at the end left out; `null` while there is none. */
    val value: Long? get() = try {
        evaluate(if (tokens.lastOrNull() is String) tokens.dropLast(1) else tokens)
    } catch (e: ArithmeticException) {
        null
    }

    /** What is typed, written in the [base]: `FF << 2`. */
    fun written(): String = tokens.joinToString(" ") { if (it is Long) base.write(it) else it as String }

    private fun digit(d: Int) {
        if (evaluated) {
            tokens = emptyList()
            evaluated = false
        }
        val last = tokens.lastOrNull()
        tokens = if (last is Long) {
            // Digits that would not fit in 64 bits are not taken.
            val grown = last.toULong() * base.radix.toULong() + d.toULong()
            if (grown / base.radix.toULong() != last.toULong()) return
            if (base == NumberBase.Dec && grown > Long.MAX_VALUE.toULong()) return
            tokens.dropLast(1) + grown.toLong()
        } else {
            tokens + d.toLong()
        }
    }

    private fun operator(op: String) {
        evaluated = false
        tokens = when (tokens.lastOrNull()) {
            null -> return
            is String -> tokens.dropLast(1) + op
            else -> tokens + op
        }
    }

    private inline fun changeLast(change: (Long) -> Long) {
        val last = tokens.lastOrNull() as? Long ?: return
        tokens = tokens.dropLast(1) + change(last)
    }

    private fun backspace() {
        evaluated = false
        val last = tokens.lastOrNull() ?: return
        tokens = when {
            last !is Long -> tokens.dropLast(1)
            // A negative number has a sign in decimal, and its digits are those after it: −15
            // loses the 5. In the other bases it is written as its 64 bits, which lose one.
            base == NumberBase.Dec && last < 0 -> if (last <= -10) tokens.dropLast(1) + last / 10 else tokens.dropLast(1)
            last.toULong() >= base.radix.toULong() -> tokens.dropLast(1) + (last.toULong() / base.radix.toULong()).toLong()
            else -> tokens.dropLast(1)
        }
    }

    private fun equals() {
        if (tokens.isEmpty() || evaluated) return
        if (tokens.last() is String) return
        try {
            tokens = listOf(evaluate(tokens) ?: return)
            evaluated = true
        } catch (e: ArithmeticException) {
            error = "Can't divide by zero"
        }
    }

    // Precedence climbing over the tokens, by [LEVELS].
    private fun evaluate(list: List<Any>): Long? {
        if (list.isEmpty()) return null
        var at = 0
        fun climb(minLevel: Int): Long {
            var left = list[at++] as Long
            while (at < list.size) {
                val op = list[at] as String
                val level = LEVELS.getValue(op)
                if (level < minLevel) break
                at++
                val right = climb(level + 1)
                left = apply(op, left, right)
            }
            return left
        }
        return climb(0)
    }

    private fun apply(op: String, a: Long, b: Long): Long = when (op) {
        "+" -> a + b
        "−" -> a - b
        "×" -> a * b
        "÷" -> { if (b == 0L) throw ArithmeticException("÷0"); a / b }
        "mod" -> { if (b == 0L) throw ArithmeticException("÷0"); a % b }
        "<<" -> shift(a, b)
        ">>" -> shift(a, if (b == Long.MIN_VALUE) Long.MAX_VALUE else -b)
        "AND" -> a and b
        "OR" -> a or b
        "XOR" -> a xor b
        else -> throw ArithmeticException(op)
    }

    /**
     * [a] moved [by] bits to the left, to the right for a negative [by]. `shl` and `shr` take
     * only the low six bits of a count, so that `1 << 64` would be 1: all 64 bits moved out
     * leave none, or the sign in each when a negative number moves right.
     */
    private fun shift(a: Long, by: Long): Long = when {
        by >= 64 -> 0L
        by >= 0 -> a shl by.toInt()
        by > -64 -> a shr (-by).toInt()
        else -> if (a < 0) -1L else 0L
    }

    private companion object {
        val LEVELS = mapOf(
            "OR" to 0, "XOR" to 1, "AND" to 2, "<<" to 3, ">>" to 3,
            "+" to 4, "−" to 4, "×" to 5, "÷" to 5, "mod" to 5,
        )
        val OPERATORS = LEVELS.keys

        // "0"–"9" and "a"–"f" (the letters lower-case, since "C" is the clear key).
        fun digitOf(key: String): Int? {
            if (key.length != 1) return null
            val c = key[0]
            return when (c) {
                in '0'..'9' -> c - '0'
                in 'a'..'f' -> c - 'a' + 10
                else -> null
            }
        }
    }
}
