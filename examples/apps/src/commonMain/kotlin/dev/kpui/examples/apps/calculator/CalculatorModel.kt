package dev.kpui.examples.apps.calculator

import dev.kpui.Entity
import dev.kpui.SettingsStore

/** One line of the history: what was typed and what came out, both as [CalculatorModel.expression] is written. */
data class Calculation(val expression: String, val result: String)

/**
 * The calculator app of APPS-ROADMAP.md (W2): what is typed, a preview of its value while it is
 * typed, the history, and degrees or radians for the angle functions.
 *
 * The expression is kept as the user sees it, with the calculator's signs (`× ÷ −`) and without
 * grouping; [Arithmetic] reads it. Every key goes through [press], which keeps it well formed:
 * an operator after an operator replaces it, a second point in a number is ignored, a number
 * after `)` or `π` gets a `×` in between.
 *
 * The history and the choice of degrees are kept in [settings] (U2), so they are there after
 * the app was closed.
 */
class CalculatorModel(private val settings: SettingsStore = SettingsStore.inMemory()) : Entity() {
    /** The unit converter, shown in place of the expression while it is open and fed by the same keys. */
    val converter = ConverterModel()

    /** What is typed. */
    var expression: String by state("")
        private set

    /** Why the last `=` gave no answer, until the next key. */
    var error: String? by state(null)
        private set

    /** The calculations done with `=`, newest first. */
    var history: List<Calculation> by state(settings.lines(HISTORY).mapNotNull { readCalculation(it) })
        private set

    /** Whether the history shows instead of the keys. */
    var historyOpen: Boolean by state(false)

    /** Whether `sin`, `cos` and `tan` read degrees instead of radians. */
    var degrees: Boolean by saved(DEGREES, false, settings)

    /**
     * Where the next key goes, as an index into [expression], or `null` for its end. A tap into
     * the expression puts it there ([placeCaret]); keys then insert and delete at it.
     */
    var caret: Int? by state(null)
        private set

    // Whether the expression is the answer of the last "=": a digit then starts anew, an
    // operator goes on with it.
    private var evaluated = false

    /**
     * The value of [expression] while it is typed, written as the expression is (no grouping,
     * a point), or `null` when there is nothing to preview: no calculation yet, or one that has
     * no value so far.
     */
    val preview: String? get() {
        val text = expression
        if (evaluated || !isCalculation(text)) return null
        return Arithmetic.evaluate(text, degrees)?.let(::written)
    }

    /** Presses the key with [label] (`"7"`, `"+"`, `"sin"`, `"x²"`, `"1/x"`, `"()"`, `"="`, `"C"`, `"⌫"` …). */
    fun press(label: String) {
        error = null
        when (label) {
            "C" -> { caret = null; clear() }
            "=" -> { caret = null; equals() }
            else -> atCaret { key(label) }
        }
    }

    /**
     * Puts the caret before the character at [index] of [expression]; at its end or past it,
     * the caret goes back to the end. An answer tapped into is edited, not replaced.
     */
    fun placeCaret(index: Int) {
        caret = index.coerceAtLeast(0).takeIf { it < expression.length }
        evaluated = false
        error = null
    }

    // Runs an edit on the text before the caret, as if it were all there is, and puts the text
    // after the caret back behind it: every rule of the keys holds in the middle too.
    private inline fun atCaret(edit: () -> Unit) {
        val at = caret
        if (at == null) {
            edit()
            return
        }
        val text = expression
        val after = text.substring(at.coerceAtMost(text.length))
        expression = text.substring(0, at.coerceAtMost(text.length))
        evaluated = false
        edit()
        val before = expression
        expression = before + after
        caret = if (after.isEmpty()) null else before.length
    }

    private fun key(label: String) {
        when (label) {
            "⌫" -> backspace()
            "." -> point()
            "+", "−", "×", "÷", "^" -> operator(label[0])
            "-" -> operator('−')
            "*" -> operator('×')
            "/" -> operator('÷')
            "%", "!" -> postfix(label)
            "x²" -> postfix("^2")
            "1/x" -> postfix("^(−1)")
            "()" -> brackets()
            "(" -> open()
            ")" -> close()
            "±" -> toggleSign()
            "π", "e" -> constant(label)
            "10^", "e^" -> literal(label)
            "sin", "cos", "tan", "ln", "log", "√", "sinh", "cosh", "tanh", "∛", "abs" -> function(label)
            else -> if (label.length == 1 && label[0].isDigit()) digit(label[0])
        }
    }

    // A written-out piece the keys cannot build one sign at a time: the bases of "10ˣ" and "eˣ".
    private fun literal(text: String) {
        startAnew()
        if (endsWithValue()) append('×')
        expression += text
    }

    /** Puts [calculation]'s result where the next number goes. */
    fun reuse(calculation: Calculation) {
        historyOpen = false
        val value = calculation.result
        if (evaluated || expression.isEmpty()) {
            expression = value
            caret = null
        } else {
            atCaret {
                if (endsWithValue()) append('×')
                expression += value
            }
        }
        evaluated = false
    }

    /** Forgets every calculation of the history. */
    fun clearHistory() {
        history = emptyList()
        settings[HISTORY] = null
    }

    // A value as the expression writes it: no grouping, a point, the calculator's minus.
    private fun written(value: java.math.BigDecimal): String =
        Arithmetic.format(value, group = "").let { if (it.startsWith("-")) "−" + it.drop(1) else it }

    private fun clear() {
        expression = ""
        evaluated = false
    }

    private fun backspace() {
        evaluated = false
        val text = expression
        if (text.isEmpty()) return
        // A function goes as a whole, with its bracket: "sin(".
        val function = FUNCTIONS.firstOrNull { text.endsWith("$it(") }
        expression = text.dropLast(if (function != null) function.length + 1 else 1)
    }

    private fun equals() {
        val text = expression
        if (text.isEmpty() || evaluated) return
        // Something unfinished ("3 +") waits for the rest, as the phone's own calculator does.
        if (text.last() in OPERATORS || text.last() == '(') return
        val value = Arithmetic.evaluate(text, degrees)
        if (value == null) {
            error = if (Regex("÷0(?![.\\d])").containsMatchIn(text)) "Can't divide by zero" else "Can't calculate this"
            return
        }
        val open = text.count { it == '(' } - text.count { it == ')' }
        val answer = written(value)
        history = (listOf(Calculation(text + ")".repeat(open.coerceAtLeast(0)), answer)) + history).take(HISTORY_SIZE)
        settings.setLines(HISTORY, history.map { "${it.expression}\t${it.result}" })
        expression = answer
        evaluated = true
    }

    private fun digit(d: Char) {
        startAnew()
        val number = currentNumber()
        if (number.count { it.isDigit() } >= MAX_DIGITS) return
        if (number.isEmpty() && endsWithValue()) append('×')
        // "0" then "5" is "5", not "05".
        if (number == "0") expression = expression.dropLast(1)
        append(d)
    }

    private fun point() {
        startAnew()
        val number = currentNumber()
        if ('.' in number || 'E' in number) return
        if (number.isEmpty()) {
            if (endsWithValue()) append('×')
            expression += "0."
        } else {
            append('.')
        }
    }

    private fun operator(op: Char) {
        evaluated = false
        val text = expression
        val last = text.lastOrNull()
        when {
            last == null || last == '(' -> if (op == '−') append(op)
            last in OPERATORS -> {
                val before = text.getOrNull(text.length - 2)
                when {
                    // "×−" for a negative factor; a third sign replaces both.
                    op == '−' && last != '−' && last != '+' -> append(op)
                    before != null && before in OPERATORS -> expression = text.dropLast(2) + op
                    text.length == 1 -> if (op == '−') expression = "−"
                    else -> expression = text.dropLast(1) + op
                }
            }
            else -> append(op)
        }
    }

    private fun postfix(sign: String) {
        evaluated = false
        if (endsWithValue()) expression += sign
    }

    private fun brackets() {
        evaluated = false
        if (openBrackets() > 0 && endsWithValue()) close() else open()
    }

    private fun open() {
        evaluated = false
        if (endsWithValue()) append('×')
        append('(')
    }

    private fun close() {
        evaluated = false
        if (openBrackets() > 0 && endsWithValue()) append(')')
    }

    private fun constant(name: String) {
        startAnew()
        if (endsWithValue()) append('×')
        expression += name
    }

    private fun function(name: String) {
        if (evaluated) {
            // √ after an answer takes the root of the answer.
            expression = "$name($expression)"
            evaluated = false
            return
        }
        if (endsWithValue()) append('×')
        expression += "$name("
    }

    // The minus of the last number goes on and off as "(−": "5×3" becomes "5×(−3".
    private fun toggleSign() {
        evaluated = false
        val text = expression
        val start = text.length - currentNumber().length
        expression = when {
            start >= 2 && text.startsWith("(−", start - 2) -> text.removeRange(start - 2, start)
            start == 1 && text[0] == '−' -> text.substring(1)
            start == text.length && endsWithValue() -> text
            else -> text.substring(0, start) + "(−" + text.substring(start)
        }
    }

    private fun startAnew() {
        if (evaluated) {
            expression = ""
            evaluated = false
        }
    }

    private fun append(c: Char) {
        expression += c
    }

    /** The digits and point at the end of the expression: the number being typed. */
    private fun currentNumber(): String {
        val text = expression
        var i = text.length
        while (i > 0 && (text[i - 1].isDigit() || text[i - 1] == '.' || text[i - 1] == 'E' ||
                (text[i - 1] == '-' && i > 1 && text[i - 2] == 'E'))) i--
        return text.substring(i)
    }

    // Whether the expression ends with something that has a value, after which a number
    // multiplies and a closing bracket fits.
    private fun endsWithValue(): Boolean {
        val last = expression.lastOrNull() ?: return false
        return last.isDigit() || last == '.' || last == ')' || last == '%' || last == '!' || last == 'π' || last == 'e'
    }

    private fun openBrackets() = expression.count { it == '(' } - expression.count { it == ')' }

    private fun isCalculation(text: String): Boolean {
        if (text.isEmpty()) return false
        val body = text.removePrefix("−")
        return body.any { it in OPERATORS || it == '%' || it == '!' || it == 'π' || it == '(' } ||
            body.contains('e') && body.length > 1
    }

    override fun release() {
        converter.release()
        super.release()
    }

    private companion object {
        const val OPERATORS = "+−×÷^"

        // The names a key writes followed by "("; the longer ones first, so that backspace
        // takes "sinh(" whole instead of stopping after "sin".
        val FUNCTIONS = listOf("sinh", "cosh", "tanh", "sin", "cos", "tan", "ln", "log", "√", "∛", "abs")
        const val MAX_DIGITS = 15
        const val HISTORY_SIZE = 100
        const val HISTORY = "history"
        const val DEGREES = "degrees"

        // A line of the saved history: the expression, a tab, the result. Neither holds a tab,
        // since only the keys write them.
        fun readCalculation(line: String): Calculation? {
            val tab = line.indexOf('\t')
            if (tab <= 0 || tab == line.length - 1) return null
            return Calculation(line.substring(0, tab), line.substring(tab + 1))
        }
    }
}
