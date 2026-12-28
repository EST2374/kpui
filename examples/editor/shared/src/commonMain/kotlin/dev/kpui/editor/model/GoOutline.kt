package dev.kpui.editor.model

/**
 * The [Outline] of a Go file: structs with their fields, interfaces with their methods, other
 * types, functions, and the constants and variables of the package. A method knows the type it
 * belongs to as its [OutlineSymbol.owner].
 */
internal class GoOutline(rope: Rope) {
    private val code = CodeTokens(rope, GoTokenizer)
    private val symbols = ArrayList<OutlineSymbol>()

    fun read(): List<OutlineSymbol> {
        var i = 0
        while (i < code.size) {
            if (starts(i)) when (code.text(i)) {
                "func" -> function(i + 1)
                "type" -> each(i + 1, ::type)
                "const", "var" -> each(i + 1, ::values)
            }
            i = code.after(i)
        }
        return symbols
    }

    private fun add(at: Int, kind: SymbolKind, depth: Int = 0, owner: String? = null) {
        if (code.text(at) != "_") symbols += OutlineSymbol(code.text(at), kind, code.offset(at), depth, owner)
    }

    // Whether something new begins at [at]: a line ends it, except behind an operator or a comma.
    private fun starts(at: Int): Boolean = code.text(at - 1) == ";" ||
        code.line(at) != code.line(at - 1) && code.text(at - 1) != "," && code.kind(at - 1) != TokenKind.Operator

    // One declaration at [at], or all that are between the parentheses there.
    private fun each(at: Int, read: (Int) -> Unit) {
        if (code.text(at) == "(") lines(at, read) else if (code.isName(at)) read(at)
    }

    // What begins with a name on each line between the brackets of which one opens at [open].
    private fun lines(open: Int, read: (Int) -> Unit) {
        var i = open + 1
        while (i < code.close(open)) {
            if (code.isName(i) && (i == open + 1 || starts(i))) read(i)
            i = code.after(i)
        }
    }

    private fun function(at: Int) {
        if (code.text(at) != "(") {
            if (code.isName(at)) add(at, SymbolKind.Function)
            return
        }
        // The receiver: `(s *Stack[T])`, or only its type.
        var owner: String? = null
        var i = at + 1
        while (i < code.close(at)) {
            if (code.isName(i)) owner = code.text(i)
            i = code.after(i)
        }
        val name = code.after(at)
        if (code.isName(name)) add(name, SymbolKind.Function, owner = owner)
    }

    private fun type(at: Int) {
        var i = at + 1
        // Its parameters, `Stack[T any]`, unless it is an array's length, `Row [8]int`.
        if (code.text(i) == "[" && code.close(i) > i + 2) i = code.after(i)
        if (code.text(i) == "=") i++
        val isStruct = code.text(i) == "struct"
        val isInterface = code.text(i) == "interface"
        add(at, if (isInterface) SymbolKind.Interface else SymbolKind.Class)
        if (code.text(i + 1) != "{") return
        if (isStruct) lines(i + 1) { fields(it) }
        if (isInterface) lines(i + 1) { if (code.text(it + 1) == "(") add(it, SymbolKind.Function, depth = 1) }
    }

    // `x, y int`; a type alone on its line lends the struct all it has, and is no field with a name.
    private fun fields(at: Int) {
        val names = names(at)
        val behind = names.last() + 1
        if (code.line(behind) != code.line(names.last()) || code.text(behind) == "." || code.text(behind) == "}" || code.kind(behind) == TokenKind.String) return
        for (name in names) add(name, SymbolKind.Property, depth = 1)
    }

    private fun values(at: Int) {
        for (name in names(at)) add(name, SymbolKind.Property)
    }

    private fun names(at: Int): List<Int> {
        val names = arrayListOf(at)
        while (code.text(names.last() + 1) == "," && code.isName(names.last() + 2)) names += names.last() + 2
        return names
    }
}
