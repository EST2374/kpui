package dev.kpui.examples.apps.calculator

import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import java.math.RoundingMode
import kotlin.math.PI
import kotlin.math.abs

/**
 * Evaluates what is typed into a calculator, with decimal numbers that stay exact:
 * `0.1 + 0.2` is `0.3`, not `0.30000000000000004` (APPS-ROADMAP.md, W2). The calculator app and
 * the launcher's search share it.
 *
 * Kotlin's common library has no decimal type; the example apps run only on JVMs (the desktop
 * and Android), so their common code uses `java.math.BigDecimal` (FEEDBACK.md, "Everyday apps").
 *
 * The grammar: `+ - * / ^` (also `× ÷ −`), `mod` (the remainder, with the sign of what is
 * divided), `C` and `P` (`5C2` is the number of ways to choose 2 of 5, `5P2` to arrange them),
 * brackets, a minus in front of a number, `%` after one, `!` for the factorial, `π` and `e`, and
 * the functions `sin cos tan sinh cosh tanh` and their inverses (`sin⁻¹` …), `ln log log₂ √ ∛
 * abs`. A number, a constant, a function or a bracket right after a number multiplies: `2π`,
 * `3(1+2)`. A percentage after `+` or `-` is of what comes before it, as on any pocket
 * calculator: `200 + 10%` is `220`, while `80 × 15%` is `12`.
 */
object Arithmetic {
    /** The precision of every step: 34 digits, far beyond the [format]ted result. */
    private val context = MathContext.DECIMAL128

    /** The digits a function computed in `Double` is trusted to. */
    private val doubleContext = MathContext(15, RoundingMode.HALF_EVEN)

    /**
     * The value of [text], or `null` when it is incomplete, malformed or has no value (a
     * division by zero, the logarithm of a negative number). Brackets left open are closed at
     * the end, as a calculator's preview does. [degrees] says how `sin`, `cos` and `tan` read
     * their angle.
     */
    fun evaluate(text: String, degrees: Boolean = false): BigDecimal? {
        val source = normalize(text)
        if (source.isEmpty()) return null
        val open = source.count { it == '(' } - source.count { it == ')' }
        if (open < 0) return null
        val closed = source + ")".repeat(open)
        return try {
            val parser = Parser(closed, degrees)
            val value = parser.expression()
            if (parser.done()) value else null
        } catch (e: ArithmeticException) {
            null
        } catch (e: NumberFormatException) {
            null
        }
    }

    /**
     * How deep brackets, signs and functions may nest. The parser calls itself for each, and
     * text with thousands of them (pasted into the launcher's search, which asks here for
     * everything typed) would otherwise end in a stack overflow instead of "no value".
     */
    private const val MAX_DEPTH = 200

    /** [text] with the calculator's signs as the parser reads them and without spaces. */
    fun normalize(text: String): String = buildString {
        for (c in text) {
            when (c) {
                '×' -> append('*')
                '÷' -> append('/')
                '−' -> append('-')
                ' ', ' ', ' ' -> {}
                else -> append(c)
            }
        }
    }

    /**
     * [value] for showing: at most [digits] significant digits, no trailing zeros, the integer
     * part grouped in threes with [group], and in scientific notation (`1.5E20`) where it would
     * be too long otherwise.
     */
    fun format(value: BigDecimal, digits: Int = 12, group: String = ","): String {
        if (value.signum() == 0) return "0"
        val rounded = value.round(MathContext(digits, RoundingMode.HALF_UP)).stripTrailingZeros()
        val exponent = rounded.precision() - rounded.scale() - 1
        if (exponent >= digits || exponent < -6) {
            // d.dddE±n, with the mantissa's trailing zeros gone.
            val mantissa = rounded.movePointLeft(exponent).stripTrailingZeros().toPlainString()
            return "${mantissa}E$exponent"
        }
        val plain = rounded.toPlainString()
        val negative = plain.startsWith("-")
        val unsigned = plain.removePrefix("-")
        val point = unsigned.indexOf('.')
        val whole = if (point < 0) unsigned else unsigned.substring(0, point)
        val fraction = if (point < 0) "" else unsigned.substring(point)
        val grouped = StringBuilder()
        for ((i, c) in whole.withIndex()) {
            if (i > 0 && (whole.length - i) % 3 == 0) grouped.append(group)
            grouped.append(c)
        }
        return (if (negative) "-" else "") + grouped + fraction
    }

    // The names a number may be followed by; the longer ones first, so that "sinh" is not read
    // as "sin" and an "h" left over.
    private val functions = listOf(
        "sinh⁻¹", "cosh⁻¹", "tanh⁻¹", "sinh", "cosh", "tanh", "sin⁻¹", "cos⁻¹", "tan⁻¹",
        "abs", "sin", "cos", "tan", "ln", "log₂", "log", "√", "∛",
    )

    // Recursive descent:
    //   expression = term (('+'|'-') term)*
    //   term       = signed (('*'|'/'|"mod"|'C'|'P') signed | implicit)*
    //   signed     = '-' signed | power
    //   power      = postfix ('^' signed)?
    //   postfix    = primary ('%' | '!')*
    //   primary    = number | 'π' | 'e' | function primary-or-signed | '(' expression ')'
    private class Parser(private val s: String, private val degrees: Boolean) {
        private var i = 0

        // How many brackets, signs and functions deep the parser is, see [MAX_DEPTH].
        private var depth = 0

        /** [parse] one level deeper; deeper than [MAX_DEPTH] the text has no value. */
        private inline fun nested(parse: () -> BigDecimal?): BigDecimal? {
            if (depth >= MAX_DEPTH) throw ArithmeticException("nested too deep")
            depth++
            try {
                return parse()
            } finally {
                depth--
            }
        }

        // Whether the last term read was a lone percentage ("10%"), which + and - take as a
        // share of the value before them.
        private var percentTerm = false

        fun done() = i == s.length

        private fun peek(): Char? = if (i < s.length) s[i] else null

        fun expression(): BigDecimal? {
            var value = term() ?: return null
            while (peek() == '+' || peek() == '-') {
                val op = s[i++]
                val right = term() ?: return null
                val amount = if (percentTerm) value.multiply(right, context) else right
                value = if (op == '+') value.add(amount, context) else value.subtract(amount, context)
            }
            percentTerm = false
            return value
        }

        private fun term(): BigDecimal? {
            var factors = 0
            var value = signed() ?: return null
            val lonePercent = lastPercent
            factors++
            while (true) {
                val c = peek() ?: break
                value = when {
                    c == '*' -> { i++; value.multiply(signed() ?: return null, context) }
                    c == '/' -> {
                        i++
                        val right = signed() ?: return null
                        if (right.signum() == 0) throw ArithmeticException("division by zero")
                        value.divide(right, context)
                    }
                    s.startsWith("mod", i) -> {
                        i += 3
                        val right = signed() ?: return null
                        if (right.signum() == 0) throw ArithmeticException("division by zero")
                        value.remainder(right, context)
                    }
                    c == 'C' || c == 'P' -> { i++; choose(value, signed() ?: return null, ordered = c == 'P') }
                    // A number, a constant, a function or a bracket right after a value multiplies.
                    c == '(' || c == 'π' || c == 'e' || c.isDigit() || c == '.' || startsFunction() ->
                        value.multiply(power() ?: return null, context)
                    else -> break
                }
                factors++
            }
            percentTerm = factors == 1 && lonePercent
            return value
        }

        private fun startsFunction() = functions.any { s.startsWith(it, i) }

        private fun signed(): BigDecimal? {
            if (peek() == '-') {
                i++
                return nested { signed() }?.negate()
            }
            return power()
        }

        private var lastPercent = false

        private fun power(): BigDecimal? {
            val base = postfix() ?: return null
            if (peek() == '^') {
                i++
                val percent = lastPercent
                val exponent = nested { signed() } ?: return null
                lastPercent = percent
                return pow(base, exponent)
            }
            return base
        }

        private fun postfix(): BigDecimal? {
            var value = primary() ?: return null
            lastPercent = false
            while (true) {
                when (peek()) {
                    '%' -> { i++; value = value.movePointLeft(2); lastPercent = true }
                    '!' -> { i++; value = factorial(value); lastPercent = false }
                    else -> return value
                }
            }
        }

        private fun primary(): BigDecimal? {
            val c = peek() ?: return null
            when {
                c == '(' -> {
                    i++
                    val value = nested { expression() } ?: return null
                    if (peek() != ')') return null
                    i++
                    return value
                }
                c == 'π' -> { i++; return BigDecimal("3.141592653589793238462643383279503") }
                c == 'e' -> { i++; return BigDecimal("2.718281828459045235360287471352662") }
                c.isDigit() || c == '.' -> {
                    val start = i
                    while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
                    // An answer in scientific notation typed on: "1.5E20", "2E-7".
                    if (peek() == 'E') {
                        val sign = if (s.getOrNull(i + 1) == '-') 1 else 0
                        if (s.getOrNull(i + 1 + sign)?.isDigit() == true) {
                            i += 1 + sign
                            while (i < s.length && s[i].isDigit()) i++
                        }
                    }
                    val digits = s.substring(start, i)
                    if (digits.startsWith(".") && digits.length == 1 || digits.count { it == '.' } > 1) return null
                    return BigDecimal(digits)
                }
            }
            val name = functions.firstOrNull { s.startsWith(it, i) } ?: return null
            i += name.length
            // "sin(30)" and "√2", "√-4" (which has no value).
            val argument = nested { if (peek() == '(') primary() else signed() }
            return apply(name, argument ?: return null)
        }

        private fun apply(name: String, x: BigDecimal): BigDecimal {
            val d = x.toDouble()
            val radians = if (degrees) Math.toRadians(d) else d
            val result = when (name) {
                "√" -> {
                    if (x.signum() < 0) throw ArithmeticException("root of a negative number")
                    return sqrt(x)
                }
                // The cube root of a negative number is one too, unlike √'s.
                "∛" -> return cbrt(x)
                // |x| is exact where it matters (the sign and the digits); no Double detour.
                "abs" -> return x.abs()
                "sin⁻¹", "cos⁻¹" -> {
                    if (abs(d) > 1) throw ArithmeticException(name)
                    angle(if (name == "sin⁻¹") kotlin.math.asin(d) else kotlin.math.acos(d))
                }
                "tan⁻¹" -> angle(kotlin.math.atan(d))
                "sinh⁻¹" -> kotlin.math.asinh(d)
                "cosh⁻¹" -> { if (d < 1) throw ArithmeticException(name); kotlin.math.acosh(d) }
                "tanh⁻¹" -> { if (abs(d) >= 1) throw ArithmeticException(name); kotlin.math.atanh(d) }
                "log₂" -> { if (x.signum() <= 0) throw ArithmeticException("log₂"); kotlin.math.log2(d) }
                "sinh" -> kotlin.math.sinh(d)
                "cosh" -> kotlin.math.cosh(d)
                "tanh" -> kotlin.math.tanh(d)
                "ln" -> { if (x.signum() <= 0) throw ArithmeticException("ln"); kotlin.math.ln(d) }
                "log" -> { if (x.signum() <= 0) throw ArithmeticException("log"); kotlin.math.log10(d) }
                "sin" -> exactAngle(radians, kotlin.math.sin(radians))
                "cos" -> exactAngle(radians, kotlin.math.cos(radians))
                "tan" -> {
                    // tan(90°) has no value; in Double it is 1.6E16.
                    if (abs(kotlin.math.cos(radians)) < 1e-12) throw ArithmeticException("tan")
                    exactAngle(radians, kotlin.math.tan(radians))
                }
                else -> throw ArithmeticException(name)
            }
            if (!result.isFinite()) throw ArithmeticException(name)
            return BigDecimal(result).round(doubleContext)
        }

        // An inverse's angle in the unit the calculator reads angles in.
        private fun angle(radians: Double): Double = if (degrees) Math.toDegrees(radians) else radians

        // n choose k (or arranged, [ordered]): whole numbers only, 0 ≤ k ≤ n ≤ 10000; exact.
        private fun choose(n: BigDecimal, k: BigDecimal, ordered: Boolean): BigDecimal {
            val nn = n.stripTrailingZeros()
            val kk = k.stripTrailingZeros()
            if (nn.scale() > 0 || kk.scale() > 0 || nn.signum() < 0 || kk.signum() < 0 || nn > BigDecimal(10000)) throw ArithmeticException("choose")
            // Compared as they are: a k past what an Int holds would wrap around to a small one.
            if (kk > nn) return BigDecimal.ZERO
            val nInt = nn.toInt()
            val kInt = kk.toInt()
            var result = BigInteger.ONE
            if (ordered) {
                for (j in 0 until kInt) result = result.multiply(BigInteger.valueOf((nInt - j).toLong()))
            } else {
                val r = minOf(kInt, nInt - kInt)
                for (j in 1..r) result = result.multiply(BigInteger.valueOf((nInt - r + j).toLong())).divide(BigInteger.valueOf(j.toLong()))
            }
            return BigDecimal(result)
        }

        // sin(180°) is 1.2E-16 in Double; a value that small at a multiple of π/2 is zero.
        private fun exactAngle(radians: Double, value: Double): Double {
            val quarter = radians / (PI / 2)
            return if (abs(quarter - kotlin.math.round(quarter)) < 1e-12 && abs(value) < 1e-12) 0.0 else value
        }

        private fun sqrt(x: BigDecimal): BigDecimal {
            if (x.signum() == 0) return BigDecimal.ZERO
            // Newton's method from Double's estimate: exact squares stay exact (√0.01 = 0.1).
            var guess = BigDecimal(kotlin.math.sqrt(x.toDouble()))
            repeat(6) { guess = guess.add(x.divide(guess, context)).divide(BigDecimal(2), context) }
            return guess.round(MathContext(32, RoundingMode.HALF_EVEN)).stripTrailingZeros()
        }

        private fun cbrt(x: BigDecimal): BigDecimal {
            if (x.signum() == 0) return BigDecimal.ZERO
            val a = x.abs()
            val estimate = kotlin.math.cbrt(a.toDouble())
            if (!estimate.isFinite() || estimate == 0.0) throw ArithmeticException("∛")
            // Newton's method from Double's estimate, as for √: exact cubes stay exact
            // (∛0.001 = 0.1), which Double's own cube root alone would not promise.
            var guess = BigDecimal(estimate)
            val three = BigDecimal(3)
            repeat(6) {
                guess = guess.multiply(BigDecimal(2)).add(a.divide(guess.multiply(guess, context), context)).divide(three, context)
            }
            val root = guess.round(MathContext(32, RoundingMode.HALF_EVEN)).stripTrailingZeros()
            return if (x.signum() < 0) root.negate() else root
        }

        private fun pow(base: BigDecimal, exponent: BigDecimal): BigDecimal {
            val whole = exponent.stripTrailingZeros()
            if (whole.scale() <= 0 && whole.abs() <= BigDecimal(9999)) {
                val n = whole.toInt()
                if (n < 0 && base.signum() == 0) throw ArithmeticException("division by zero")
                return if (n >= 0) base.pow(n, context) else BigDecimal.ONE.divide(base.pow(-n, context), context)
            }
            val result = Math.pow(base.toDouble(), exponent.toDouble())
            if (!result.isFinite()) throw ArithmeticException("pow")
            return BigDecimal(result).round(doubleContext)
        }

        private fun factorial(x: BigDecimal): BigDecimal {
            val n = x.stripTrailingZeros()
            if (n.signum() < 0 || n.scale() > 0 || n > BigDecimal(1000)) throw ArithmeticException("factorial")
            var result = BigInteger.ONE
            for (k in 2..n.toInt()) result = result.multiply(BigInteger.valueOf(k.toLong()))
            return BigDecimal(result)
        }
    }
}
