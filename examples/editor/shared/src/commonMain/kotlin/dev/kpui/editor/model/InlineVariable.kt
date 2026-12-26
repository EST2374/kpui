package dev.kpui.editor.model

/**
 * What Inline Variable finds at a caret: a local variable [name] that is used in [uses] places, one of them
 * at the caret if [isAtUse], or the reason why it cannot go ([refusal]). With [repeats] its value is a call that
 * more than one place would make.
 */
class Inlining internal constructor(
    val name: String,
    val uses: Int,
    val isAtUse: Boolean,
    val repeats: Boolean,
    val refusal: String?,
    private val declaration: Edit?,
    private val replaced: List<Edit>,
    private val atCaret: Int,
) {
    /** What puts the value in the place of the variable: everywhere, which its declaration goes with, or only where the caret is. */
    fun edits(all: Boolean): List<Edit> = if (all) listOfNotNull(declaration) + replaced else listOf(replaced[atCaret])
}

/**
 * Puts the value of a local variable where the variable is used and takes its declaration away, as IntelliJ's Inline does:
 * the way back from [ExtractVariable], in the same languages and read the same way.
 */
class InlineVariable(private val highlighter: Highlighter) {
    private val rope = highlighter.rope
    private val language = highlighter.languageAt(0)
    private val statements = ExtractVariable(highlighter)
    private val code = statements.code

    private val hasTypesFirst = language == JavaTokenizer || language == CSharpTokenizer || language == CTokenizer

    private class Refused(val why: String) : Exception(why)

    /** The local variable whose name is at [offset], in its declaration or where it is used. */
    fun at(offset: Int): Inlining {
        val at = code.at(offset)
        val name = code.text(at)
        return try {
            if (code.kind(at) != PieceKind.Name || isMember(at)) throw Refused(NONE)
            find(at, name)
        } catch (refused: Refused) {
            Inlining(name, 0, false, false, refused.why, null, emptyList(), 0)
        }
    }

    private fun find(at: Int, name: String): Inlining {
        val declared = (at downTo 0).firstOrNull { code.text(it) == name && isDeclared(it) && end(it) > at } ?: throw Refused(NONE)
        val open = code.around(declared)
        if (!isLocal(declared, open)) throw Refused(NONE)
        val sign = valueSign(declared, open) ?: throw Refused("$name has no value where it is declared")
        val first = sign + 1
        val last = lastOfValue(first, open)
        if (last < first) throw Refused("$name has no value where it is declared")
        if (code.text(last + 1) == ",") throw Refused("Declare $name on its own first")
        if (code.text(first) == "{" && language != KotlinTokenizer && language !is ScriptTokenizer && language != PythonTokenizer) throw Refused("The value of $name can only stand in a declaration")
        val value = rope.substring(code.from(first), code.until(last))
        // `Cup { size: 1 }` before the `{` of a loop would be taken for its block.
        val isBlock = (language == RustTokenizer || language == GoTokenizer) && code.text(last) == "}"
        val isJoined = isBlock || statements.isJoined(first, last)
        val isMade = code.text(first) == "[" || (first..last).any { code.isSign(it) && (code.text(it) == "(" || code.text(it) == "{") }
        if (language == RustTokenizer && code.text(declared - 1) == "mut") throw Refused("$name can change further down")
        val end = end(declared)
        // What the value is made of: where one of them changes in between, so would the value.
        val parts = (first..last).filter { code.kind(it) == PieceKind.Name && !isMember(it) }.mapTo(HashSet()) { code.text(it) }
        var changed: String? = null
        if (language == PythonTokenizer && isSetBefore(declared, name)) throw Refused("$name gets another value further up")
        val edits = ArrayList<Edit>()
        var atCaret = -1
        for (i in last + 1 until end) {
            if (code.isString(i)) {
                inString(i, name, value, isJoined, edits)
                continue
            }
            if (code.kind(i) != PieceKind.Name || isMember(i) || isLabel(i)) continue
            if (code.text(i) != name) {
                if (changed == null && code.text(i) in parts && (isSet(i) || isDeclared(i) || isParameter(i))) changed = code.text(i)
                continue
            }
            if (changed != null) throw Refused("$changed gets another value before $name is used")
            if (isDeclared(i) || isParameter(i)) throw Refused("$name is declared again further down")
            if (isSet(i)) throw Refused("$name gets another value further down")
            if (isFilled(i, isMade)) throw Refused("$name is changed further down")
            if (i == at) atCaret = edits.size
            val said = if (isJoined && (isBlock && code.text(i + 1) == "{" || !statements.standsAlone(i, i, joins = true)) || isCalled(i) && last > first) "($value)" else value
            edits += Edit(code.from(i), code.until(i), if (isShorthand(i)) "$name: $value" else said)
        }
        if (language == PythonTokenizer && isUsedBehind(end, name, declared)) throw Refused("$name is used outside of this block as well")
        if (edits.isEmpty()) throw Refused("$name is not used")
        if (at != declared && atCaret < 0) throw Refused(NONE)
        return Inlining(name, edits.size, atCaret >= 0, isMade && edits.size > 1, null, removed(declared, last, open), edits, atCaret)
    }

    // -----------------------------------------------------------------------------------------
    // The declaration
    // -----------------------------------------------------------------------------------------

    // Whether a statement can begin with piece [at].
    private fun begins(at: Int): Boolean {
        if (at == 0 || statements.breaks(at - 1, at)) return true
        if (!code.isSign(at - 1)) return false
        val before = code.text(at - 1)
        return before == "{" || before == "}" || before == ";" || before == "->" && language == KotlinTokenizer || before == ":" && statements.isCase(at - 1)
    }

    private fun isDeclared(at: Int): Boolean {
        val before = code.text(at - 1)
        val isWord = code.kind(at - 1) == PieceKind.Word
        val next = code.text(at + 1)
        return when (language) {
            KotlinTokenizer -> isWord && (before == "val" || before == "var")
            is ScriptTokenizer -> isWord && (before == "const" || before == "let" || before == "var")
            RustTokenizer -> isWord && (before == "let" || before == "mut" && code.text(at - 2) == "let")
            GoTokenizer -> next == ":=" && begins(at) || isWord && before == "var"
            PythonTokenizer -> begins(at) && code.isSign(at + 1) && (next == "=" || next == ":")
            // A type before the name.
            else -> code.isSign(at + 1) && (next == "=" || next == ";") && !begins(at) &&
                (code.kind(at - 1) == PieceKind.Name || isWord && before in PLAIN_TYPES || code.isSign(at - 1) && before in BEHIND_A_TYPE)
        }
    }

    // Where what [declared] is known in ends, as a piece.
    private fun end(declared: Int): Int = statements.end(declared, code.around(declared))

    private fun isLocal(declared: Int, open: Int): Boolean {
        if (language != PythonTokenizer) return open >= 0 && code.text(open) == "{" && !statements.isType(open) && !statements.isLiteral(open) && !isObject(open)
        // In a function, not among the members of a class or at the top.
        val header = header(declared)
        return open < 0 && header >= 0 && code.text(header) != "class"
    }

    // Kotlin's `object : Named {` and `init` stand in the list of types too, but for a language of its own.
    private fun isObject(open: Int): Boolean = language == KotlinTokenizer && (code.text(open - 1) == "object" || code.text(open - 1) == "companion")

    // The word that begins the line Python's block around piece [at] hangs from: `def`, or `class`; past `if` and loops.
    private fun header(at: Int): Int {
        var indent = statements.indentOf(at)
        for (i in at - 1 downTo 0) {
            if (!begins(i) || statements.indentOf(i) >= indent) continue
            indent = statements.indentOf(i)
            val word = if (code.text(i) == "async") i + 1 else i
            if (code.text(word) == "def" || code.text(word) == "class") return word
        }
        return -1
    }

    // Whether [name] stands in the rest of the function behind the block that it is set in, from piece [end] on.
    private fun isUsedBehind(end: Int, name: String, declared: Int): Boolean {
        val function = statements.indentOf(header(declared))
        for (i in end until code.size) {
            if (begins(i) && statements.indentOf(i) <= function) return false
            if (code.kind(i) == PieceKind.Name && code.text(i) == name && !isMember(i)) return true
        }
        return false
    }

    // The `=` before the value of [declared], behind its type where it has one.
    private fun valueSign(declared: Int, open: Int): Int? {
        val end = statements.end(open)
        var i = declared + 1
        while (i < end) {
            if (code.isSign(i) && (code.text(i) == "=" || code.text(i) == ":=")) return i
            if (code.text(i) == ";" || code.text(i) == "," || code.kind(i) == PieceKind.Word && code.text(i) == "by" || statements.breaks(i - 1, i)) return null
            i = if (code.opens(i) && code.partner(i) > i) code.partner(i) + 1 else i + 1
        }
        return null
    }

    private fun lastOfValue(first: Int, open: Int): Int {
        val end = statements.end(open)
        var i = first
        while (i < end) {
            // `a = b = 1`
            if (code.isSign(i) && code.text(i) == "=") throw Refused("Two variables get this value")
            if (i > first && statements.breaks(i - 1, i) || code.isSign(i) && (code.text(i) == ";" || code.text(i) == ",")) return i - 1
            i = if (code.opens(i) && code.partner(i) > i) code.partner(i) + 1 else i + 1
        }
        return minOf(i, end) - 1
    }

    // The declaration taken out: its lines, or on a line with others only what is its own.
    private fun removed(declared: Int, last: Int, open: Int): Edit {
        var first = declared
        while (first - 1 > open && !begins(first)) first = if (code.closes(first - 1)) code.partner(first - 1).also { if (it < 0) throw Refused(NONE) } else first - 1
        val until = if (code.text(last + 1) == ";") code.until(last + 1) else code.until(last)
        val line = rope.lineOf(until)
        val rest = rope.substring(until, rope.lineEnd(line))
        if (!statements.isFirstOnLine(first) || rest.isNotBlank()) return Edit(code.from(first), until + rest.length - rest.trimStart().length, "")
        return Edit(rope.lineStart(code.line(first)), if (line + 1 < rope.lineCount) rope.lineStart(line + 1) else rope.lineEnd(line), "")
    }

    // -----------------------------------------------------------------------------------------
    // Where it is used
    // -----------------------------------------------------------------------------------------

    private fun isMember(at: Int): Boolean = code.isSign(at - 1) && (code.text(at - 1) in CodeBefore.CHAINS || code.text(at - 1) == "->" && language == CTokenizer)

    // `cup.size = 1`, `sizes[2]++`: of a value that [isMade] anew each time, or that is copied, nothing would be left.
    private fun isFilled(at: Int, isMade: Boolean): Boolean {
        val isCopied = code.text(at + 1) == "." && (language == CTokenizer || language == CSharpTokenizer || language == GoTokenizer || language == RustTokenizer)
        if (!isMade && !isCopied) return false
        var i = at + 1
        while (code.isSign(i)) i = if (code.text(i) == "." || code.text(i) == "->") i + 2 else if (code.text(i) == "[" && code.partner(i) > i) code.partner(i) + 1 else break
        return i > at + 1 && isSet(i - 1)
    }

    // `boil(4)` of a value that can be called.
    private fun isCalled(at: Int): Boolean = code.isSign(at + 1) && code.text(at + 1) == "(" && code.touchesNext(at)

    // `size` of `cup(size = 1)` and of `{ size: 1 }`: another's name.
    private fun isLabel(at: Int): Boolean {
        val next = code.text(at + 1)
        val before = code.text(at - 1)
        // `{ boil() { } }`, `get size() { }`
        if (language is ScriptTokenizer && isCalled(at) && code.partner(at + 1) > 0 && code.text(code.partner(at + 1) + 1) == "{") return true
        if (!code.isSign(at + 1) || !code.isSign(at - 1) || before != "(" && before != "," && before != "{") return false
        if (next == "=") return (language == KotlinTokenizer || language == PythonTokenizer) && code.text(code.around(at)) == "("
        return next == ":" && (language is ScriptTokenizer || language == RustTokenizer || language == GoTokenizer) && statements.isLiteral(code.around(at)) || next == ":" && language == CSharpTokenizer
    }

    // `{ size }` for `{ size: size }`.
    private fun isShorthand(at: Int): Boolean {
        if (language !is ScriptTokenizer && language != RustTokenizer) return false
        val open = code.around(at)
        return open >= 0 && code.text(open) == "{" && statements.isLiteral(open) && code.text(at - 1).let { it == "{" || it == "," } && code.text(at + 1).let { it == "}" || it == "," }
    }

    // Whether a function, a loop or a pattern declares the name there.
    private fun isParameter(at: Int): Boolean {
        val next = code.text(at + 1)
        val before = code.text(at - 1)
        val open = code.around(at)
        val opened = if (open >= 0) code.text(open) else ""
        if (code.kind(at - 1) == PieceKind.Word && (before in DECLARES || before in PLAIN_TYPES && hasTypesFirst)) return true
        if (hasTypesFirst && code.kind(at - 1) == PieceKind.Name && !statements.breaks(at - 1, at)) return true
        if (code.isSign(at + 1) && (next == "=>" || next == "->" && language != CTokenizer && !(open >= 0 && statements.isOfBranches(open)))) return true
        if (isInLoop(at, open)) return true
        if (opened == "(") {
            // `(a, b) ->`, `val (a, b) = `, `catch (e: Lost)`
            val after = code.text(code.partner(open) + 1)
            if (code.partner(open) >= 0 && (after == "->" && language != CTokenizer || after == "=>" || after == "=" && language == RustTokenizer)) return true
            if (code.text(open - 1) in DECLARES || language == KotlinTokenizer && next == ":") return true
        }
        if ((opened == "{" || opened == "[") && language is ScriptTokenizer && code.text(open - 1) in DECLARES) return true
        return when (language) {
            KotlinTokenizer -> isInLambdaHeader(at, open) || opened == "(" && isInLambdaHeader(open, code.around(open))
            RustTokenizer -> isInClosureHeader(at)
            else -> false
        }
    }

    // `for (item of items)`, `for a, b in pairs`
    private fun isInLoop(at: Int, open: Int): Boolean {
        var i = at + 1
        while (code.text(i) == "," && code.kind(i + 1) == PieceKind.Name) i += 2
        if (code.kind(i) != PieceKind.Word || code.text(i) != "in" && code.text(i) != "of") return false
        i = at - 1
        while (code.text(i) == "," && code.kind(i - 1) == PieceKind.Name) i -= 2
        return code.text(i) == "for" || i == open && code.text(open - 1).let { it == "for" || it == "foreach" }
    }

    // `{ a, b ->`
    private fun isInLambdaHeader(at: Int, open: Int): Boolean {
        if (open < 0 || code.text(open) != "{") return false
        var i = at
        while (i < code.size && code.text(i) != "->") if (code.kind(i) == PieceKind.Name || code.isSign(i) && code.text(i) in HEADER_SIGNS) i++ else return false
        return statements.isLambdaArrow(i, open)
    }

    // `|a, b|`
    private fun isInClosureHeader(at: Int): Boolean {
        var i = at - 1
        while (i > 0 && (code.kind(i) == PieceKind.Name || code.text(i) in CLOSURE_SIGNS || code.text(i) == "mut")) i--
        return code.text(i) == "|" && (code.isSign(i - 1) && !code.closes(i - 1) || code.text(i - 1) == "move")
    }

    // Python knows a variable from the first place on that sets it, wherever in the function that is.
    private fun isSetBefore(declared: Int, name: String): Boolean = (header(declared) until declared).any { code.kind(it) == PieceKind.Name && code.text(it) == name && !isMember(it) }

    private fun isSet(at: Int): Boolean {
        val next = code.text(at + 1)
        val before = code.text(at - 1)
        if (code.isSign(at + 1) && (next in CodeBefore.ASSIGNS && next != "@" && next != "<-" || (next == "++" || next == "--") && !statements.breaks(at, at + 1))) return true
        if (code.isSign(at - 1) && (before == "++" || before == "--")) return true
        if (language == CSharpTokenizer && (before == "ref" || before == "out")) return true
        // `a, b = b, a`
        if (language == PythonTokenizer || language == GoTokenizer) {
            var i = at
            while (code.text(i + 1) == "," && code.kind(i + 2) == PieceKind.Name) i += 2
            val sign = code.text(i + 1)
            i = at
            while (code.text(i - 1) == "," && code.kind(i - 2) == PieceKind.Name) i -= 2
            if ((sign == "=" || sign == ":=") && (begins(i) || code.kind(i - 1) == PieceKind.Word)) return true
        }
        // What has a place in memory only as a variable.
        return language == CTokenizer && before == "&" && !(code.kind(at - 2) == PieceKind.Name || code.closes(at - 2)) || language == RustTokenizer && before == "mut" || language == GoTokenizer && before == "&"
    }

    // The variable in the string [at]: Kotlin's `$size` and what stands in `${ }` there and in JavaScript.
    private fun inString(at: Int, name: String, value: String, isJoined: Boolean, out: MutableList<Edit>) {
        val from = code.from(at)
        val text = rope.substring(from, code.until(at))
        if (name !in text) return
        val word = Regex("(?<![\\w.])" + Regex.escape(name) + "(?!\\w)")
        if (language != KotlinTokenizer && (language !is ScriptTokenizer || text[0] != '`')) {
            val hasCode = language == RustTokenizer || language == PythonTokenizer && text.takeWhile { it != '"' && it != '\'' }.contains('f', ignoreCase = true) || language == CSharpTokenizer && '$' in text.take(3)
            if (hasCode && Regex("\\{[^{}]*(?<![\\w.])" + Regex.escape(name) + "(?!\\w)").containsMatchIn(text)) throw Refused("$name is used in a string")
            return
        }
        var i = 0
        while (i < text.length) {
            if (text[i] == '\\') {
                i += 2
                continue
            }
            if (text[i] != '$') {
                i++
                continue
            }
            if (i + 1 < text.length && text[i + 1] == '{') {
                var depth = 0
                var close = i + 1
                while (close < text.length) {
                    if (text[close] == '{') depth++ else if (text[close] == '}' && --depth == 0) break
                    close++
                }
                val inner = text.substring(i + 2, minOf(close, text.length))
                for (found in word.findAll(inner)) {
                    val start = from + i + 2 + found.range.first
                    out += Edit(start, start + name.length, if (isJoined && inner.trim() != name) "($value)" else value)
                }
                i = close + 1
            } else if (language == KotlinTokenizer && text.startsWith(name, i + 1) && (i + 1 + name.length >= text.length || !text[i + 1 + name.length].let { it.isLetterOrDigit() || it == '_' })) {
                out += Edit(from + i, from + i + 1 + name.length, "\${$value}")
                i += name.length + 1
            } else {
                i++
            }
        }
    }

    private companion object {
        const val NONE = "No local variable here"
        val BEHIND_A_TYPE = setOf(">", "]", "*", "&", "?")
        val HEADER_SIGNS = setOf(",", ":", "<", ">", ".", "?", "(", ")")
        val CLOSURE_SIGNS = setOf(",", ":", "&", "<", ">", "(", ")")
        val PLAIN_TYPES = setOf("int", "long", "short", "byte", "char", "double", "float", "bool", "boolean", "string", "object", "decimal", "unsigned", "signed", "auto", "var", "const", "final")

        // What a name stands behind where it begins to mean something new.
        val DECLARES = setOf("val", "var", "let", "const", "for", "foreach", "fun", "func", "function", "fn", "def", "class", "struct", "lambda", "import", "as", "global", "nonlocal", "del", "using")
    }
}
