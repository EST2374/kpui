package dev.kpui.editor.model.language

import dev.kpui.editor.model.OutlineSymbol
import dev.kpui.editor.model.Rope
import dev.kpui.editor.model.SymbolKind
import dev.kpui.editor.model.TokenKind
import dev.kpui.editor.model.Tokenizer
import dev.kpui.editor.model.Tokens

/**
 * The declarations of a file in a language that is only described: what its words declare, or
 * what a name is given. How far a line stands in says what it belongs to, which holds
 * in every language as people write it, whatever ends its blocks. [tokenizer] is that of the
 * file, which may hold the language's code in something else, as a page of PHP does.
 */
internal class DescribedOutline(private val rope: Rope, private val tokenizer: Tokenizer, private val language: LanguageDescription) {
    private class Scope(val indent: Int, val isListed: Boolean, val depth: Int)

    private val symbols = ArrayList<OutlineSymbol>()
    private val tokens = Tokens()
    private var line = ""

    fun read(): List<OutlineSymbol> {
        val scopes = arrayListOf(Scope(-1, isListed = true, depth = 0))
        var state = 0
        for (number in 0 until rope.lineCount) {
            line = rope.line(number)
            val isInside = tokenizer.isInside(state)
            state = tokenizer.tokenize(line, state, tokens)
            var first = 0
            while (first < tokens.count && isNothing(first)) first++
            if (isInside || first == tokens.count) continue
            val indent = columns(tokens.start(first))
            // `}` or `end` stands where its block began, and belongs to it no more than what follows.
            while (scopes.last().indent >= indent) scopes.removeAt(scopes.lastIndex)
            val scope = scopes.last()
            if (!scope.isListed) continue
            val (at, name, kind) = declared(first) ?: continue
            if (name.isEmpty()) continue
            // A second line for the same function: another case of it, or its type first.
            val last = symbols.lastOrNull()
            if (language.signature == null || last?.name != name || last.depth != scope.depth) symbols += OutlineSymbol(name, kind, rope.lineStart(number) + at, scope.depth)
            scopes += Scope(indent, isListed = scope.isListed && kind != SymbolKind.Function && kind != SymbolKind.Property, depth = scope.depth + 1)
        }
        return symbols
    }

    private fun isNothing(at: Int): Boolean = tokens.kind(at) == TokenKind.Whitespace || tokens.kind(at) == TokenKind.Comment

    private fun columns(end: Int): Int {
        var columns = 0
        for (i in 0 until end) columns += if (line[i] == '\t') TAB - columns % TAB else 1
        return columns
    }

    private fun text(at: Int): String = line.substring(tokens.start(at), tokens.end(at))

    private fun word(at: Int): String = text(at).let { if (language.ignoresCase) it.lowercase() else it }

    private fun next(at: Int): Int {
        var i = at + 1
        while (i < tokens.count && isNothing(i)) i++
        return i
    }

    // Where in the line the name starts, the name, and what it is.
    private fun declared(first: Int): Triple<Int, String, SymbolKind>? {
        var at = first
        // `(defn name`
        if (language.callsInBrackets) {
            if (text(at) != "(") return null
            at = next(at)
        }
        val start = at
        while (at < tokens.count) {
            when (tokens.kind(at)) {
                TokenKind.Keyword, TokenKind.Function -> {
                    // `class func` declares a function, and `enum class` is one thing.
                    val kind = language.declares[word(at)]
                    val after = next(at)
                    if (word(at) in language.namedFunctions && after < tokens.count && text(after)[0] in "(?{") return Triple(tokens.start(at), text(at), SymbolKind.Function)
                    if (kind != null && !(after < tokens.count && tokens.kind(after) == TokenKind.Keyword && word(after) in language.declares)) return named(after, kind)
                    if (tokens.kind(at) == TokenKind.Function) break
                }
                // `public`, `@Override`, `[<Literal>]`: what a declaration may begin with.
                TokenKind.Annotation, TokenKind.Identifier, TokenKind.Type, TokenKind.Whitespace, TokenKind.Comment -> Unit
                TokenKind.Punctuation, TokenKind.Operator -> if (text(at).any { it !in "[]<>().:" }) break
                else -> break
            }
            at = next(at)
        }
        if (language.assigned.isNotEmpty()) assigned(start)?.let { return it }
        val signature = language.signature ?: return null
        if (tokens.start(start) != 0 || tokens.kind(start) != TokenKind.Identifier && tokens.kind(start) != TokenKind.Function) return null
        val sign = next(start)
        return if (sign < tokens.count && text(sign).startsWith(signature)) Triple(tokens.start(start), text(start), SymbolKind.Function) else null
    }

    // The name from token [from] on, `a.b:c` as a whole, or what is quoted, as in `resource "a" "b"`.
    private fun named(from: Int, kind: SymbolKind): Triple<Int, String, SymbolKind>? {
        var at = from
        // `type ('a, 'b) t`, `let rec f`, `val (a, b) =`; Lisp's `(define (f x)`.
        while (at < tokens.count && (tokens.kind(at) == TokenKind.Keyword && word(at) !in language.declares && !isJoined(at) || language.callsInBrackets && text(at) == "(")) at = next(at)
        if (at >= tokens.count) return null
        val start = tokens.start(at)
        if (tokens.kind(at) == TokenKind.String) {
            val parts = ArrayList<String>()
            while (at < tokens.count && tokens.kind(at) == TokenKind.String) {
                parts += text(at).trim('"', '\'')
                at = next(at)
            }
            return Triple(start + 1, parts.joinToString("."), kind)
        }
        // `def self.load`
        if (!isName(at) && !isJoined(at)) return null
        var end = tokens.end(at)
        while (isJoined(at)) {
            at += 2
            end = tokens.end(at)
        }
        val given = language.assigned
        if (kind == SymbolKind.Property && given.isNotEmpty()) {
            var i = next(at)
            while (i < tokens.count) {
                if (tokens.kind(i) == TokenKind.Keyword) given[word(i)]?.let { return Triple(start, line.substring(start, end), it) }
                if (tokens.kind(i) == TokenKind.String || tokens.kind(i) == TokenKind.Function) break
                i = next(i)
            }
        }
        // `let f x =` is a function where names stand side by side.
        val behind = next(at)
        val takes = kind == SymbolKind.Property && language.blockComments.any { it.open == "(*" } && behind < tokens.count && (tokens.kind(behind) == TokenKind.Identifier || text(behind).startsWith("("))
        return Triple(start, line.substring(start, end), if (takes) SymbolKind.Function else kind)
    }

    // Whether a sign and another name stand right behind token [at].
    private fun isJoined(at: Int): Boolean =
        at + 2 < tokens.count && tokens.end(at) == tokens.start(at + 1) && text(at + 1) in JOINS && tokens.end(at + 1) == tokens.start(at + 2) && isName(at + 2)

    private fun isName(at: Int): Boolean = when (tokens.kind(at)) {
        TokenKind.Identifier, TokenKind.Type, TokenKind.Function, TokenKind.Property -> true
        else -> false
    }

    // `name = function(`, `M.name = function(`, `name <- function(`
    private fun assigned(start: Int): Triple<Int, String, SymbolKind>? {
        var at = start
        // `local f = function()`
        if (tokens.kind(at) == TokenKind.Keyword) at = next(at)
        if (at >= tokens.count || !isName(at)) return null
        val from = tokens.start(at)
        var end = tokens.end(at)
        while (at + 2 < tokens.count && text(at + 1) == "." && isName(at + 2)) {
            at += 2
            end = tokens.end(at)
        }
        val sign = next(at)
        if (sign >= tokens.count || text(sign) !in ASSIGNS) return null
        val value = next(sign)
        if (value >= tokens.count || tokens.kind(value) != TokenKind.Keyword) return null
        return language.assigned[word(value)]?.let { Triple(from, line.substring(from, end), it) }
    }

    private companion object {
        const val TAB = 8
        val JOINS = setOf(".", ":", "::")
        val ASSIGNS = setOf("=", "<-", "<<-", ":=")
    }
}
