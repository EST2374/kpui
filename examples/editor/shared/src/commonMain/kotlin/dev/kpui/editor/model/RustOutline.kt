package dev.kpui.editor.model

/**
 * The [Outline] of a Rust file: structs and unions with their fields, enums, traits with what
 * they ask for, modules, functions, constants and macros. What an `impl` holds knows the type
 * that it is for as its [OutlineSymbol.owner].
 */
internal class RustOutline(rope: Rope) {
    private val code = CodeTokens(rope, RustTokenizer)
    private val symbols = ArrayList<OutlineSymbol>()

    fun read(): List<OutlineSymbol> {
        items(0, code.size, 0, null, isImpl = false)
        return symbols
    }

    private fun add(at: Int, kind: SymbolKind, depth: Int, owner: String? = null) {
        if (code.isName(at) && code.text(at) != "_") symbols += OutlineSymbol(code.text(at), kind, code.offset(at), depth, owner)
    }

    private fun items(from: Int, to: Int, depth: Int, owner: String?, isImpl: Boolean) {
        var i = from
        while (i < to) {
            val name = i + 1
            when (code.text(i)) {
                "fn" -> {
                    add(name, SymbolKind.Function, depth, owner)
                    i = end(name, to)
                }
                "struct", "union" -> {
                    add(name, SymbolKind.Class, depth)
                    val body = body(name, to)
                    if (body >= 0) fields(body + 1, code.close(body), depth + 1)
                    i = end(name, to)
                }
                "enum" -> {
                    add(name, SymbolKind.Enum, depth)
                    i = end(name, to)
                }
                "trait", "mod" -> {
                    val body = body(name, to)
                    val isTrait = code.text(i) == "trait"
                    // `mod a;` is in a file of its own.
                    if (isTrait || body >= 0) add(name, if (isTrait) SymbolKind.Interface else SymbolKind.Namespace, depth)
                    if (body >= 0) items(body + 1, code.close(body), depth + 1, null, isImpl = false)
                    i = end(name, to)
                }
                "impl" -> {
                    val body = body(name, to)
                    if (body >= 0) items(body + 1, code.close(body), depth, typeOf(name, body), isImpl = true)
                    i = end(name, to)
                }
                // What C has: `extern "C" { fn puts(...); }`, not the function in `extern "C" fn`.
                "extern" -> {
                    val block = if (code.kind(name) == TokenKind.String) name + 1 else name
                    if (code.text(block) == "{") items(block + 1, code.close(block), depth, null, isImpl = false)
                    i = code.after(block)
                    if (code.text(block) == "fn") i = block
                }
                "const", "static" -> {
                    val named = if (code.text(name) == "mut") name + 1 else name
                    // `const fn` and `const unsafe fn` are functions.
                    if (!code.isName(named)) i++ else {
                        add(named, SymbolKind.Property, depth, owner)
                        i = semicolon(named, to)
                    }
                }
                "type" -> {
                    if (!isImpl) add(name, SymbolKind.Class, depth, owner)
                    i = semicolon(name, to)
                }
                "macro_rules!" -> {
                    add(name, SymbolKind.Function, depth)
                    i = code.after(name + 1)
                }
                else -> i = code.after(i)
            }
        }
    }

    // The brace that opens the body of what is declared from [from] on, or -1 where a `;` ends it.
    private fun body(from: Int, to: Int): Int {
        var i = from
        while (i < to && code.text(i) != ";") {
            if (code.text(i) == "{") return i
            i = code.after(i)
        }
        return -1
    }

    private fun end(from: Int, to: Int): Int {
        val body = body(from, to)
        return if (body >= 0) code.after(body) else semicolon(from, to)
    }

    private fun semicolon(from: Int, to: Int): Int {
        var i = from
        while (i < to && code.text(i) != ";") i = code.after(i)
        return i + 1
    }

    private fun fields(from: Int, to: Int, depth: Int) {
        var i = from
        // How many angle brackets are open: the comma in `HashMap<A, B>` ends no field.
        var angles = 0
        while (i < to) {
            if (code.text(i + 1) == ":" && angles == 0 && code.text(i - 1).let { it != ":" }) add(i, SymbolKind.Property, depth)
            angles = maxOf(0, angles + angles(i))
            i = code.after(i)
        }
    }

    private fun angles(at: Int): Int {
        if (code.kind(at) != TokenKind.Operator) return 0
        val text = code.text(at)
        if (text == "->" || text == "=>") return 0
        return text.count { it == '<' } - text.count { it == '>' }
    }

    // The type that an `impl` whose head is from [from] to [to] is for: what is behind `for`, or all there is.
    private fun typeOf(from: Int, to: Int): String? {
        var angles = 0
        var name: String? = null
        for (i in from until to) {
            if (angles == 0) {
                if (code.text(i) == "where") break
                if (code.text(i) == "for") name = null
                else if (code.isName(i) || code.kind(i) == TokenKind.Keyword && code.text(i) != "dyn" && code.text(i) != "mut") name = code.text(i)
            }
            angles = maxOf(0, angles + angles(i))
        }
        return name
    }
}
