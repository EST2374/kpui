package dev.kpui.editor.model.debug

/** Why an expression has no value; the [message] is for the person who wrote it. */
class ExpressionProblem(override val message: String) : Exception(message)

/** An expression as [Expressions.parse] understands it. */
internal sealed interface Expression {
    /** A number, a character, `true`, `false` or `null`. */
    class Literal(val value: JdwpValue) : Expression

    class Text(val text: String) : Expression

    object This : Expression

    class Name(val name: String) : Expression

    /** `of.name`; with [isSafe] (`?.`) nothing is asked of `null`. */
    class Member(val of: Expression, val name: String, val isSafe: Boolean) : Expression

    /** `of.name(arguments)`, or `name(arguments)` where [of] is `null`. */
    class Call(val of: Expression?, val name: String, val arguments: List<Expression>, val isSafe: Boolean) : Expression

    class Element(val of: Expression, val index: Expression) : Expression

    class Unary(val operator: String, val of: Expression) : Expression

    class Binary(val operator: String, val left: Expression, val right: Expression) : Expression

    /** `of is type`, or `of instanceof type`. */
    class Is(val of: Expression, val type: String, val isNot: Boolean) : Expression

    /** `to = value`: changes a variable, a field or an element. */
    class Assign(val to: Expression, val value: Expression) : Expression
}

/**
 * Reads what one types to ask a held program something: the part that Kotlin and Java have in
 * common, with Kotlin's `?.`, `?:`, `is` and `in`. No lambdas and no statements.
 */
internal object Expressions {
    /** The expression in [text]; throws an [ExpressionProblem] that says what is wrong with it. */
    fun parse(text: String): Expression = Parser(tokens(text)).whole()

    /** Whether [text] only names something, as `cart.items.size` does: asking for it changes nothing. */
    fun isPath(text: String): Boolean = PATH.matches(text)

    private val PATH = Regex("""(?:this|[\p{L}_][\p{L}\p{N}_]*)(?:\??\.[\p{L}_][\p{L}\p{N}_]*)*""")

    private enum class Kind { Name, Value, Text, Sign, End }

    private class Token(val kind: Kind, val text: String, val value: JdwpValue? = null)

    private val SIGNS = listOf("===", "!==", "?.", "?:", "!!", "==", "!=", "<=", ">=", "&&", "||", "+", "-", "*", "/", "%", "<", ">", "!", "=", ".", ",", "(", ")", "[", "]")

    private fun tokens(text: String): List<Token> {
        val out = ArrayList<Token>()
        var at = 0
        while (at < text.length) {
            val c = text[at]
            when {
                c.isWhitespace() -> at++
                c.isLetter() || c == '_' || c == '$' -> {
                    val start = at
                    while (at < text.length && (text[at].isLetterOrDigit() || text[at] == '_' || text[at] == '$')) at++
                    val word = text.substring(start, at)
                    out += when (word) {
                        "true" -> Token(Kind.Value, word, JdwpValue('Z'.code, 1))
                        "false" -> Token(Kind.Value, word, JdwpValue('Z'.code, 0))
                        "null" -> Token(Kind.Value, word, NULL)
                        else -> Token(Kind.Name, word)
                    }
                }
                c == '`' -> {
                    val end = text.indexOf('`', at + 1)
                    if (end < 0) throw ExpressionProblem("A ` is missing")
                    out += Token(Kind.Name, text.substring(at + 1, end))
                    at = end + 1
                }
                c.isAsciiDigit() || c == '.' && text.getOrNull(at + 1)?.isAsciiDigit() == true -> {
                    val number = checkNotNull(NUMBER.matchAt(text, at)).value
                    out += Token(Kind.Value, number, numberOf(number))
                    at += number.length
                    if (text.getOrNull(at)?.isLetterOrDigit() == true) throw ExpressionProblem("$number${text[at]} is no number")
                }
                c == '"' || c == '\'' -> {
                    val said = StringBuilder()
                    var end = at + 1
                    while (end < text.length && text[end] != c) {
                        if (text[end] == '\\' && end + 1 < text.length) {
                            end++
                            when (val escaped = text[end]) {
                                'n' -> said.append('\n')
                                't' -> said.append('\t')
                                'r' -> said.append('\r')
                                'b' -> said.append('\b')
                                'u' -> {
                                    val code = text.substring(end + 1, minOf(text.length, end + 5)).toIntOrNull(16)
                                    if (code == null || end + 5 > text.length) throw ExpressionProblem("\\u needs four digits")
                                    said.append(code.toChar())
                                    end += 4
                                }
                                else -> said.append(escaped)
                            }
                        } else {
                            // What looks like Kotlin's template would silently be taken as it stands.
                            if (c == '"' && text[end] == '$' && text.getOrNull(end + 1).let { it == '{' || it?.isLetter() == true }) throw ExpressionProblem("Templates in a text are not understood here, use +")
                            said.append(text[end])
                        }
                        end++
                    }
                    if (end >= text.length) throw ExpressionProblem("A $c is missing")
                    out += if (c == '"') Token(Kind.Text, said.toString())
                    else if (said.length == 1) Token(Kind.Value, said.toString(), JdwpValue('C'.code, said[0].code.toLong()))
                    else throw ExpressionProblem("'$said' is no single character")
                    at = end + 1
                }
                else -> {
                    val sign = SIGNS.firstOrNull { text.startsWith(it, at) } ?: throw ExpressionProblem("$c is not understood here")
                    out += Token(Kind.Sign, sign)
                    at += sign.length
                }
            }
        }
        out += Token(Kind.End, "")
        return out
    }

    private fun Char.isAsciiDigit() = this in '0'..'9'

    private val NUMBER = Regex("""0[xX][0-9a-fA-F_]+[lL]?|0[bB][01_]+[lL]?|(?:[0-9][0-9_]*)?(?:\.[0-9][0-9_]*)?(?:[eE][+-]?[0-9]+)?[lLfFdD]?""")

    private fun numberOf(written: String): JdwpValue {
        val text = written.replace("_", "").lowercase()
        val isWhole = text.startsWith("0x") || text.startsWith("0b") || text.none { it in ".efd" }
        if (isWhole) {
            val digits = text.removeSuffix("l")
            val value = when {
                digits.startsWith("0x") -> digits.substring(2).toULongOrNull(16)?.toLong()
                digits.startsWith("0b") -> digits.substring(2).toULongOrNull(2)?.toLong()
                else -> digits.toLongOrNull()
            } ?: throw ExpressionProblem("$written is too large")
            return if (text.endsWith("l") || value !in Int.MIN_VALUE..Int.MAX_VALUE) JdwpValue('J'.code, value) else JdwpValue('I'.code, value)
        }
        if (text.endsWith("f")) return JdwpValue('F'.code, text.dropLast(1).toFloat().toRawBits().toLong())
        return JdwpValue('D'.code, text.removeSuffix("d").toDouble().toRawBits())
    }

    private class Parser(private val tokens: List<Token>) {
        private var at = 0
        private var depth = 0
        private val next get() = tokens[at]

        fun whole(): Expression {
            if (next.kind == Kind.End) throw ExpressionProblem("Nothing to evaluate")
            val first = either()
            val out = if (take("=")) {
                if (first !is Expression.Name && first !is Expression.Member && first !is Expression.Element) throw ExpressionProblem("Only a variable, a field or an element can be changed")
                Expression.Assign(first, either())
            } else {
                first
            }
            if (next.kind != Kind.End) throw ExpressionProblem("${shown(next)} is not expected here")
            return out
        }

        private fun shown(token: Token) = if (token.kind == Kind.Text) "\"${token.text}\"" else token.text

        private fun take(sign: String): Boolean {
            if (next.kind != Kind.Sign || next.text != sign) return false
            at++
            return true
        }

        private fun expect(sign: String) {
            if (!take(sign)) throw ExpressionProblem(if (next.kind == Kind.End) "A $sign is missing" else "$sign is expected instead of ${shown(next)}")
        }

        private inline fun chain(vararg signs: String, side: () -> Expression): Expression {
            var left = side()
            while (next.kind == Kind.Sign && next.text in signs) {
                val sign = next.text
                at++
                left = Expression.Binary(sign, left, side())
            }
            return left
        }

        // In the order of Kotlin's precedence, the loosest first.
        private fun either(): Expression {
            // Somebody who holds a bracket down does not end the editor.
            if (++depth > DEEPEST) throw ExpressionProblem("Too many brackets")
            return chain("||") { both() }.also { depth-- }
        }

        private fun both() = chain("&&") { equality() }
        private fun equality() = chain("==", "!=", "===", "!==") { comparison() }
        private fun comparison() = chain("<", ">", "<=", ">=") { checks() }

        private fun checks(): Expression {
            var left = instead()
            while (true) {
                val isNot = next.kind == Kind.Sign && next.text == "!" && tokens[at + 1].let { it.kind == Kind.Name && (it.text == "is" || it.text == "in") }
                val word = if (isNot) tokens[at + 1] else next
                if (word.kind != Kind.Name) return left
                when (word.text) {
                    "is", "instanceof" -> {
                        at += if (isNot) 2 else 1
                        left = Expression.Is(left, typeName(), isNot)
                    }
                    "in" -> {
                        at += if (isNot) 2 else 1
                        val within = Expression.Call(instead(), "contains", listOf(left), false)
                        left = if (isNot) Expression.Unary("!", within) else within
                    }
                    else -> return left
                }
            }
        }

        private fun typeName(): String {
            val name = StringBuilder(name())
            while (take(".")) name.append('.').append(name())
            return name.toString()
        }

        private fun instead() = chain("?:") { sum() }
        private fun sum() = chain("+", "-") { product() }
        private fun product() = chain("*", "/", "%") { prefix() }

        private fun prefix(): Expression {
            for (sign in listOf("!", "-", "+")) if (take(sign)) {
                if (++depth > DEEPEST) throw ExpressionProblem("Too many signs")
                return Expression.Unary(sign, prefix()).also { depth-- }
            }
            return postfix()
        }

        private fun postfix(): Expression {
            var out = primary()
            while (true) {
                val isSafe = next.kind == Kind.Sign && next.text == "?."
                out = when {
                    isSafe || next.kind == Kind.Sign && next.text == "." -> {
                        at++
                        val name = name()
                        if (take("(")) Expression.Call(out, name, arguments(), isSafe) else Expression.Member(out, name, isSafe)
                    }
                    take("[") -> Expression.Element(out, either()).also { expect("]") }
                    // It throws in Kotlin, and so does whatever is asked of `null` here.
                    take("!!") -> out
                    else -> return out
                }
            }
        }

        private fun arguments(): List<Expression> {
            val out = ArrayList<Expression>()
            if (take(")")) return out
            do out += either() while (take(","))
            expect(")")
            return out
        }

        private fun name(): String {
            if (next.kind != Kind.Name) throw ExpressionProblem(if (next.kind == Kind.End) "A name is missing" else "A name is expected instead of ${shown(next)}")
            return tokens[at++].text
        }

        private fun primary(): Expression {
            val token = next
            when (token.kind) {
                Kind.Value -> { at++; return Expression.Literal(checkNotNull(token.value)) }
                Kind.Text -> { at++; return Expression.Text(token.text) }
                Kind.Name -> {
                    at++
                    if (token.text == "this") return Expression.This
                    // Java's word before a constructor, which is called like a function here.
                    if (token.text == "new" && next.kind == Kind.Name) return primary()
                    return if (take("(")) Expression.Call(null, token.text, arguments(), false) else Expression.Name(token.text)
                }
                Kind.Sign -> if (take("(")) return either().also { expect(")") }
                Kind.End -> throw ExpressionProblem("Something is missing at the end")
            }
            throw ExpressionProblem("${token.text} is not expected here")
        }
    }

    private const val DEEPEST = 100

    /** `null`, as an object of no address. */
    val NULL = JdwpValue('L'.code, 0)
}
