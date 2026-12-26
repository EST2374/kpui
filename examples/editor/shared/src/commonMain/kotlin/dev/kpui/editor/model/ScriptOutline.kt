package dev.kpui.editor.model

/**
 * The [Outline] of a JavaScript or TypeScript file: classes and interfaces with their members,
 * enums, types, namespaces, functions, and constants and variables, where one that holds a
 * function counts as one.
 */
internal class ScriptOutline(rope: Rope, tokenizer: Tokenizer) {
    private val code = CodeTokens(rope, tokenizer)
    private val symbols = ArrayList<OutlineSymbol>()

    fun read(): List<OutlineSymbol> {
        statements(0, code.size, 0)
        return symbols
    }

    private fun add(at: Int, kind: SymbolKind, depth: Int) {
        val name = code.text(at)
        // The other ways to call a function, and the setter of what has a getter.
        if (symbols.lastOrNull()?.let { it.name == name && it.depth == depth && it.kind == kind } == true) return
        symbols += OutlineSymbol(name, kind, code.offset(at), depth)
    }

    // Whether something new begins at [at]: lines end it, where nothing says that they do not.
    private fun begins(at: Int, from: Int): Boolean {
        if (at == from) return true
        val before = code.text(at - 1)
        if (before == ";") return true
        if (code.line(at) == code.line(at - 1) || before == ",") return false
        // `Map<A, B>` and `x!` are finished.
        return code.kind(at - 1) != TokenKind.Operator || before != "=>" && before.last() in ">!"
    }

    private fun statements(from: Int, to: Int, depth: Int) {
        var i = from
        while (i < to) {
            i = if (begins(i, from)) statement(i, to, depth) else code.after(i)
        }
    }

    // Reads the declaration at [start], if it is one; where to go on.
    private fun statement(start: Int, to: Int, depth: Int): Int {
        var i = start
        while (i < to) {
            if (code.kind(i) == TokenKind.Annotation) i = if (code.text(i + 1) == "(") code.after(i + 1) else i + 1
            else if (code.text(i) in BEFORE && !(code.text(i) == "const" && code.text(i + 1) != "enum")) i++
            else break
        }
        when (code.text(i)) {
            "class", "interface" -> {
                val isClass = code.text(i) == "class"
                if (!code.isName(i + 1)) return i + 1
                add(i + 1, if (isClass) SymbolKind.Class else SymbolKind.Interface, depth)
                val body = body(i + 2, to)
                if (body < 0) return i + 2
                members(body + 1, code.close(body), depth + 1, commas = !isClass)
                return code.after(body)
            }
            "enum" -> if (code.isName(i + 1)) add(i + 1, SymbolKind.Enum, depth)
            "type" -> if (code.isName(i + 1)) add(i + 1, SymbolKind.Class, depth)
            "namespace", "module" -> {
                var name = i + 1
                while (code.text(name + 1) == "." && code.isName(name + 2)) name += 2
                val body = name + 1
                if (code.text(body) != "{") return i + 1
                val isNamed = code.isName(name)
                if (isNamed) add(name, SymbolKind.Namespace, depth)
                statements(body + 1, code.close(body), if (isNamed) depth + 1 else depth)
                return code.after(body)
            }
            "function" -> {
                val name = if (code.text(i + 1) == "*") i + 2 else i + 1
                if (code.isName(name)) add(name, SymbolKind.Function, depth)
                return name
            }
            "const", "let", "var" -> if (code.isName(i + 1)) add(i + 1, if (holdsFunction(i + 2, to)) SymbolKind.Function else SymbolKind.Property, depth)
        }
        // What is between the brackets of anything else is its own, a function's body on a line of its own too.
        return if (i > start && !code.opens(i)) i else code.after(i)
    }

    // The brace that opens a class's body, from behind its name on; not one of `extends Base<{ a: 1 }>`.
    private fun body(from: Int, to: Int): Int {
        var i = from
        var angles = 0
        while (i < to) {
            val text = code.text(i)
            if (text == ";") return -1
            if (text == "{" && angles == 0) return i
            angles = maxOf(0, angles + angles(i))
            i = code.after(i)
        }
        return -1
    }

    // How many angle brackets token [at] opens, or closes where that is less than none.
    private fun angles(at: Int): Int {
        val text = code.text(at)
        return if (code.kind(at) != TokenKind.Operator || text == "=>") 0 else text.count { it == '<' } - text.count { it == '>' }
    }

    private fun members(from: Int, to: Int, depth: Int, commas: Boolean) {
        var i = from
        // An interface's members may end with a comma, which is none of `Map<A, B>`'s. A class's do not,
        // and its values may compare.
        var angles = 0
        while (i < to) {
            if (begins(i, from) || commas && angles == 0 && code.text(i - 1) == ",") member(i, to, depth)
            if (commas) angles = maxOf(0, angles + angles(i))
            i = code.after(i)
        }
    }

    private fun member(start: Int, to: Int, depth: Int) {
        var i = start
        var isAccessor = false
        while (i < to) {
            val text = code.text(i)
            if (code.kind(i) == TokenKind.Annotation) {
                i = if (code.text(i + 1) == "(") code.after(i + 1) else i + 1
            } else if (text == "*") {
                i++
            } else if (text in OF_MEMBERS && (isWord(i + 1) || code.text(i + 1) == "*") && code.line(i) == code.line(i + 1)) {
                isAccessor = text == "get" || text == "set"
                i++
            } else {
                break
            }
        }
        // What tells the ways to call or to make one has no name, nor has `readonly [Symbol.species]`.
        if (i >= to || !isWord(i) || code.text(i) == "new" && (code.text(i + 1) == "(" || code.text(i + 1).startsWith("<")) || code.text(i) in OF_MEMBERS && code.text(i + 1) == "[") return
        val next = if (code.text(i + 1) == "?" || code.text(i + 1) == "!") i + 2 else i + 1
        val isCalled = code.text(next) == "(" || code.text(next).startsWith("<")
        val isFunction = !isAccessor && (isCalled || holdsFunction(i + 1, to))
        // `static { }` and what is not finished.
        if (!isCalled && code.text(next) == "{") return
        add(i, if (isFunction) SymbolKind.Function else SymbolKind.Property, depth)
    }

    // A member may be called like a word of the language, `delete()`.
    private fun isWord(at: Int): Boolean = code.isName(at) || code.kind(at) == TokenKind.Keyword

    // Whether what is behind a name from [from] on gives it a function: `= (a) => ...`, `= async function`.
    private fun holdsFunction(from: Int, to: Int): Boolean {
        var i = from
        if (code.text(i) == ":") {
            // Its type; one that is a function's says enough.
            i++
            val line = code.line(from)
            while (i < to && code.text(i) != "=" && code.text(i) != ";" && code.line(i) == line) {
                if (code.text(i) == "=>") return true
                i = code.after(i)
            }
        }
        if (i >= to || code.text(i) != "=") return false
        i++
        if (code.text(i) == "async") i++
        if (code.text(i) == "function") return true
        if (code.text(i) == "<") while (i < to && code.text(i) != "(" && code.text(i) != ";") i++
        if (code.text(i) == "(") {
            val behind = code.after(i)
            // `(a, b): number => a + b`
            return code.text(behind) == "=>" || code.text(behind) == ":" && generateSequence(behind) { code.after(it) }.takeWhile { it < to && code.line(it) == code.line(behind) }.any { code.text(it) == "=>" }
        }
        return code.isName(i) && code.text(i + 1) == "=>"
    }

    private companion object {
        val BEFORE = hashSetOf("export", "default", "declare", "abstract", "async", "const")
        val OF_MEMBERS = hashSetOf("public", "private", "protected", "static", "readonly", "abstract", "override", "declare", "async", "accessor", "get", "set")
    }
}
