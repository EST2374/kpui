package dev.kpui.editor.model

/**
 * The [Outline] of a Python file: classes with their functions and what they set for all of
 * their objects, and the functions and variables of the file. How far a line stands in says
 * where it belongs.
 */
internal class PythonOutline(private val rope: Rope) {
    // What the lines further in than [indent] belong to; [isListed] is false for a function's.
    private class Scope(val indent: Int, val isListed: Boolean, val depth: Int) {
        val names = HashSet<String>()
    }

    private val symbols = ArrayList<OutlineSymbol>()

    fun read(): List<OutlineSymbol> {
        val tokens = Tokens()
        val scopes = arrayListOf(Scope(-1, isListed = true, depth = 0))
        var state = 0
        var open = 0
        var goesOn = false
        for (line in 0 until rope.lineCount) {
            val text = rope.line(line)
            val isNew = state == 0 && open == 0 && !goesOn
            state = PythonTokenizer.tokenize(text, state, tokens)
            goesOn = text.endsWith('\\')
            for (i in 0 until tokens.count) {
                if (tokens.kind(i) != TokenKind.Punctuation) continue
                for (at in tokens.start(i) until tokens.end(i)) if (text[at] in "([{") open++ else if (text[at] in ")]}" && open > 0) open--
            }
            var at = 0
            while (at < tokens.count && tokens.kind(at) == TokenKind.Whitespace) at++
            if (!isNew || at == tokens.count || tokens.kind(at) == TokenKind.Comment) continue
            val indent = tokens.start(at)
            while (scopes.last().indent >= indent) scopes.removeAt(scopes.lastIndex)
            read(text, tokens, at, rope.lineStart(line), scopes)
        }
        return symbols
    }

    private fun read(line: String, tokens: Tokens, first: Int, start: Int, scopes: ArrayList<Scope>) {
        val scope = scopes.last()
        fun word(at: Int): String = if (at < tokens.count) line.substring(tokens.start(at), tokens.end(at)) else ""
        // The spaces between two words are a token, too.
        fun next(at: Int): Int = if (at + 1 < tokens.count && tokens.kind(at + 1) == TokenKind.Whitespace) at + 2 else at + 1
        fun add(at: Int, kind: SymbolKind) {
            if (scope.isListed && at < tokens.count) symbols += OutlineSymbol(word(at), kind, start + tokens.start(at), scope.depth)
        }
        val at = if (word(first) == "async") next(first) else first
        val indent = tokens.start(first)
        if (tokens.kind(at) == TokenKind.Keyword) {
            val name = next(at)
            when (word(at)) {
                "def" -> {
                    add(name, SymbolKind.Function)
                    scopes += Scope(indent, isListed = false, depth = scope.depth)
                }
                "class" -> {
                    add(name, SymbolKind.Class)
                    scopes += Scope(indent, isListed = scope.isListed, depth = scope.depth + 1)
                }
                "type" -> add(name, SymbolKind.Class)
                // What an `if` or a `try` holds belongs to what is around it.
            }
            return
        }
        val isName = tokens.kind(at) == TokenKind.Identifier || tokens.kind(at) == TokenKind.Type
        if (!isName || !scope.isListed) return
        // `a = 1`, `a: int = 1` and in a class `a: int`; the first time says it.
        val behind = word(next(at))
        if ((behind == "=" || behind == ":") && scope.names.add(word(at))) add(at, SymbolKind.Property)
    }
}
