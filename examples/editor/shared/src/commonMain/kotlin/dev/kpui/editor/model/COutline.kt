package dev.kpui.editor.model

/**
 * The [Outline] of a C or C++ file: classes, structs, unions and enums, functions with and without
 * a body, fields and variables, the names that `typedef` and `using` give, and macros that stand
 * for something. A function written outside its class (`int Cart::total()`) knows it as its
 * [OutlineSymbol.owner]. Of an `#if` with several branches those after the first count only where
 * their braces close: otherwise two ways to begin a function would look like two functions, one
 * in the other.
 */
internal class COutline(rope: Rope) {
    // The significant tokens of the file, every bracket one of its own.
    private val texts = ArrayList<String>()
    private val kinds = ArrayList<TokenKind>()
    private var offsets = IntArray(256)
    private val symbols = ArrayList<OutlineSymbol>()

    init {
        collect(rope)
    }

    fun read(): List<OutlineSymbol> {
        scope(0, texts.size, null, 0)
        return symbols
    }

    // A branch of an #if: where its tokens start, whether it is the first one, whether it is
    // never compiled, and how many braces are open in it.
    private class Branch(val start: Int, val first: Boolean, val dead: Boolean, var open: Int = 0, var broken: Boolean = false)

    private fun collect(rope: Rope) {
        val tokens = Tokens()
        val branches = ArrayList<Branch>()
        var state = CTokenizer.NORMAL
        // Whether the line belongs to a directive that a backslash at the end carries on.
        var goesOn = false
        for (line in 0 until rope.lineCount) {
            val text = rope.line(line)
            val plain = state == CTokenizer.NORMAL
            state = CTokenizer.tokenize(text, state, tokens)
            if (goesOn) {
                goesOn = text.trimEnd().endsWith('\\')
                continue
            }
            val start = rope.lineStart(line)
            val hash = if (plain) text.indexOfFirst { it != ' ' && it != '\t' } else -1
            if (hash >= 0 && text[hash] == '#') {
                goesOn = text.trimEnd().endsWith('\\')
                directive(text, hash + 1, start, branches)
                continue
            }
            for (i in 0 until tokens.count) {
                val kind = tokens.kind(i)
                if (kind == TokenKind.Whitespace || kind == TokenKind.Comment) continue
                val from = tokens.start(i)
                if (kind != TokenKind.Punctuation) {
                    add(text.substring(from, tokens.end(i)), kind, start + from)
                    continue
                }
                for (at in from until tokens.end(i)) {
                    add(BRACKETS.getValue(text[at]), kind, start + at)
                    val branch = branches.lastOrNull() ?: continue
                    if (text[at] == '{') branch.open++
                    if (text[at] == '}' && --branch.open < 0) branch.broken = true
                }
            }
        }
    }

    private fun directive(line: String, after: Int, start: Int, branches: ArrayList<Branch>) {
        val words = DIRECTIVE.matchAt(line, after) ?: return
        when (val name = words.groupValues[1]) {
            "if", "ifdef", "ifndef" -> branches += Branch(texts.size, first = true, dead = name == "if" && words.groupValues[2].trim() == "0")
            "else", "elif", "endif", "elifdef", "elifndef" -> {
                val ended = branches.removeLastOrNull() ?: return
                if (ended.dead || !ended.first && (ended.open != 0 || ended.broken)) cut(ended.start)
                // What follows a dead branch is the code; else the first branch is.
                if (name != "endif") branches += Branch(texts.size, first = ended.dead, dead = false)
                else branches.lastOrNull()?.let { around ->
                    // Of what was kept here the branch around it has the braces, too.
                    for (i in ended.start until texts.size) if (texts[i] == "{") around.open++ else if (texts[i] == "}") around.open--
                }
            }
            "define" -> {
                val macro = MACRO.matchAt(words.groupValues[2], 0) ?: return
                // One that stands for nothing is a switch, or guards a header against a second reading.
                if (macro.groupValues[2].isEmpty() && macro.groupValues[3].isBlank()) return
                // The rest is the end of what was matched.
                val at = start + words.range.last + 1 - words.groupValues[2].length
                add(macro.groupValues[1], if (macro.groupValues[2].isEmpty()) TokenKind.Number else TokenKind.Annotation, at)
                // Two kinds that no name has: a macro with parameters and one without.
                texts[texts.lastIndex] = DEFINED + macro.groupValues[1]
            }
        }
    }

    private fun cut(to: Int) {
        while (texts.size > to) {
            texts.removeAt(texts.lastIndex)
            kinds.removeAt(kinds.lastIndex)
        }
    }

    private fun add(text: String, kind: TokenKind, offset: Int) {
        if (texts.size == offsets.size) offsets = offsets.copyOf(offsets.size * 2)
        offsets[texts.size] = offset
        texts += text
        // An attribute is no name, whatever the tokenizer takes it for.
        kinds += if ((text[0] == '_' || text[0] == 'a') && text in ATTRIBUTES) TokenKind.Keyword else kind
    }

    private fun isName(at: Int): Boolean =
        at in texts.indices && (kinds[at] == TokenKind.Identifier || kinds[at] == TokenKind.Type || kinds[at] == TokenKind.Function)

    private fun isOperator(at: Int): Boolean = at in texts.indices && kinds[at] == TokenKind.Operator

    // The bracket that closes the one at [open], or [to] while it is not typed yet.
    private fun closing(open: Int, to: Int): Int {
        val opens = texts[open]
        val closes = when (opens) { "(" -> ")"; "[" -> "]"; else -> "}" }
        var depth = 0
        for (i in open until to) {
            if (texts[i] == opens) depth++
            if (texts[i] == closes && --depth == 0) return i
        }
        return to
    }

    // How [depth] of angle brackets goes on after the operator [text].
    private fun angles(text: String, depth: Int): Int {
        if (text == "->" || text == "<<" || text.startsWith("<=") || text == ">=") return depth
        var now = depth
        for (c in text) if (c == '<') now++ else if (c == '>' && now > 0) now--
        return now
    }

    // The `<...>` that starts at [open], up to after its end.
    private fun afterAngles(open: Int, to: Int): Int {
        var depth = 0
        var i = open
        while (i < to) {
            when {
                texts[i] == "(" || texts[i] == "[" -> i = closing(i, to)
                // No parameters of a template after all.
                texts[i] == ";" || texts[i] == "{" -> return i
                kinds[i] == TokenKind.Operator -> depth = angles(texts[i], depth)
            }
            i++
            if (depth == 0) return i
        }
        return to
    }

    private fun declare(at: Int, kind: SymbolKind, depth: Int, owner: String? = null, name: String = texts[at], offset: Int = offsets[at]) {
        symbols += OutlineSymbol(name, kind, offset, depth, owner)
    }

    // What the statement that is being read has had so far.
    private class Statement(var start: Int) {
        // `class`, `struct`, `union` or `enum`; the `(` of a function's parameters; the first `=`.
        var type = -1
        var parameters = -1
        var assigned = -1

        // The name in `(*name)(...)`, and the single colon: of a base class, a field's bits, or what
        // a constructor starts its fields with.
        var pointer = -1
        var colon = -1
        var operator = -1
        var angles = 0

        // The name in `int (name)(int x)`.
        var named = -1

        // Whether the type of the names to come stands before it, with a body; whether they are
        // other names for that type, and the name that it has already.
        var typed = false
        var alias = false
        var known: String? = null
    }

    // What follows the braces of [now], which end at [close]: of a class, maybe names.
    private fun after(now: Statement, open: Int, close: Int): Statement {
        val next = Statement(close + 1)
        if (now.type < 0 || now.parameters >= 0) return next
        next.typed = true
        next.alias = texts[now.start] == "typedef"
        val name = typeName(now.type, if (now.colon >= 0) now.colon else open)
        next.known = if (name >= 0) texts[name] else nameAfter(close)?.let { texts[it] }
        return next
    }

    // The first name after the braces that end at [close], as in `typedef struct { ... } Point;`.
    private fun nameAfter(close: Int): Int? = (close + 1 until minOf(close + 4, texts.size)).firstOrNull { isName(it) }

    // The declarations between [from] and [to], in the class [within] if any.
    private fun scope(from: Int, to: Int, within: String?, depth: Int) {
        var now = Statement(from)
        var i = from
        while (i < to) {
            val text = texts[i]
            val kind = kinds[i]
            when {
                text.startsWith(DEFINED) -> {
                    declare(i, if (kind == TokenKind.Annotation) SymbolKind.Function else SymbolKind.Property, depth, name = text.substring(1))
                    if (now.start == i) now = Statement(i + 1)
                }
                // What stands before it without a semicolon is a macro.
                text == "namespace" && i > now.start && texts[now.start] != "using" && texts[now.start] != "inline" -> {
                    now = Statement(i)
                    continue
                }
                text == "template" && now.parameters < 0 && now.assigned < 0 && i + 1 < to && texts[i + 1].startsWith("<") -> {
                    i = afterAngles(i + 1, to)
                    now = Statement(i)
                    continue
                }
                text == "operator" && kind == TokenKind.Keyword -> {
                    now.operator = i
                    // What had brackets before it is a macro.
                    now.parameters = -1
                    // `operator()` has a pair of brackets for its name.
                    if (i + 1 < to && texts[i + 1] == "(") i = closing(i + 1, to)
                }
                kind == TokenKind.Keyword -> if (text in TYPES && now.type < 0 && now.angles == 0 && now.parameters < 0 && now.assigned < 0) now.type = i
                text == "(" -> {
                    val before = i - 1
                    if (now.angles == 0 && now.assigned < 0 && now.parameters < 0) {
                        if (now.operator >= 0 || i > now.start && nameBefore(i, now.start) >= 0) now.parameters = i
                        // `(*name)(int x)`, on Windows also `(CALLBACK *name)(int x)`.
                        val star = if (isName(i + 1)) i + 2 else i + 1
                        if (isOperator(star) && texts[star][0] in "*&^" && isName(star + 1) && star + 3 < to && texts[star + 2] == ")" && texts[star + 3] == "(" && before >= now.start) {
                            now.pointer = star + 1
                            now.parameters = -1
                            i = closing(star + 3, to)
                        } else if (before >= now.start && isName(i + 1) && i + 3 < to && texts[i + 2] == ")" && texts[i + 3] == "(") {
                            // `int (name)(int x)`, which no macro of the same name can take.
                            now.named = i + 1
                            now.parameters = i + 3
                            i += 3
                        }
                    }
                    if (i < to && texts[i] == "(") {
                        val alone = i == now.start + 1 && now.parameters == i && now.operator < 0 && texts[now.start] != within
                        i = closing(i, to)
                        // A macro that needs no semicolon: the line after it is another statement.
                        if (alone && i + 1 < to && (isName(i + 1) || kinds[i + 1] == TokenKind.Keyword)) now = Statement(i + 1)
                    }
                }
                text == "[" -> {
                    i = closing(i, to)
                    // An attribute says nothing about what comes after it.
                    if (now.start < i && texts[now.start] == "[") now = Statement(i + 1)
                }
                text == "{" -> {
                    val close = closing(i, to)
                    if (body(now, i, close, within, depth)) now = after(now, i, close)
                    i = close
                }
                text == ";" -> {
                    if (i > now.start) statement(now, i, within, depth)
                    now = Statement(i + 1)
                }
                text == "}" -> now = Statement(i + 1)
                kind == TokenKind.Operator && now.operator < 0 -> when {
                    text[0] == ':' && !text.startsWith("::") -> when {
                        // `public:`, `private slots:`, or a macro that stands for one.
                        now.parameters < 0 && i > now.start && (texts[now.start] in ACCESS || i == now.start + 1 && isName(now.start)) -> {
                            // The tilde of a destructor may touch the colon.
                            now = Statement(if (text.length > 1) i else i + 1)
                        }
                        now.colon < 0 -> now.colon = i
                    }
                    text[0] == '=' && text != "==" -> if (now.angles == 0 && now.assigned < 0) now.assigned = i
                    now.assigned < 0 -> now.angles = angles(text, now.angles)
                }
            }
            i++
        }
    }

    // The name that stands before the `(` at [open], in front of the `<...>` of a template; or -1.
    private fun nameBefore(open: Int, from: Int): Int {
        var at = open - 1
        if (at > from && isOperator(at) && texts[at].endsWith(">")) {
            var depth = 0
            while (at > from) {
                if (isOperator(at)) for (c in texts[at]) if (c == '>') depth++ else if (c == '<') depth--
                at--
                if (depth <= 0) break
            }
        }
        return if (at >= from && isName(at)) at else -1
    }

    // What is between the braces at [open] and [close]; whether the statement ends with them.
    private fun body(now: Statement, open: Int, close: Int, within: String?, depth: Int): Boolean {
        val start = now.start
        var first = start
        while (first < open && texts[first] == "inline") first++
        if (first < open && texts[first] == "namespace") {
            var name = -1
            for (i in first + 1 until open) if (isName(i)) name = i
            // One without a name has nothing to be found by.
            if (name >= 0) declare(name, SymbolKind.Namespace, depth)
            scope(open + 1, close, null, if (name >= 0) depth + 1 else depth)
            return true
        }
        if (open - start == 2 && texts[start] == "extern" && kinds[start + 1] == TokenKind.String) {
            scope(open + 1, close, null, depth)
            return true
        }
        if (now.assigned >= 0) return false
        if (now.type >= 0 && now.parameters < 0) {
            val isEnum = texts[now.type] == "enum"
            var name = typeName(now.type, if (now.colon >= 0) now.colon else open)
            if (name < 0 && texts[start] == "typedef") name = nameAfter(close) ?: -1
            if (name >= 0) declare(name, if (isEnum) SymbolKind.Enum else SymbolKind.Class, depth)
            if (!isEnum) scope(open + 1, close, if (name >= 0) texts[name] else within, if (name >= 0) depth + 1 else depth)
            return true
        }
        if (now.parameters >= 0) {
            // A field that a constructor starts with braces: the body is still to come.
            if (now.colon >= 0 && (isName(open - 1) || isOperator(open - 1) && texts[open - 1].endsWith(">"))) return false
            function(now, within, depth)
            return true
        }
        // Whatever a variable starts with.
        return open == start
    }

    // The last name of a class before [end]: what stands before it is a macro or a namespace.
    private fun typeName(type: Int, end: Int): Int {
        var name = -1
        var angles = 0
        var i = type + 1
        while (i < end) {
            when {
                texts[i] == "(" || texts[i] == "[" -> i = closing(i, end)
                isOperator(i) -> angles = angles(texts[i], angles)
                angles == 0 && isName(i) && !(i + 1 < end && texts[i + 1] == "(") -> name = i
            }
            i++
        }
        return name
    }

    private fun function(now: Statement, within: String?, depth: Int) {
        if (now.operator >= 0) {
            val name = StringBuilder("operator")
            for (i in now.operator + 1 until now.parameters) {
                if (isName(i) || kinds[i] == TokenKind.Keyword) name.append(' ')
                name.append(texts[i])
            }
            declare(now.operator, SymbolKind.Function, depth, ownerBefore(now.operator, now.start), name.toString())
            return
        }
        val at = if (now.named >= 0) now.named else nameBefore(now.parameters, now.start)
        if (at < 0) return
        val owner = ownerBefore(at, now.start)
        val destroys = at > now.start && isOperator(at - 1) && texts[at - 1].endsWith("~")
        // Without a type before it, it is a constructor or some macro's call.
        if (at == now.start && texts[at] != within) return
        if (destroys) declare(at, SymbolKind.Function, depth, owner, "~" + texts[at], offsets[at - 1] + texts[at - 1].length - 1)
        else declare(at, SymbolKind.Function, depth, owner)
    }

    // The class in `Cart::total`, where the name is at [at].
    private fun ownerBefore(at: Int, from: Int): String? {
        if (at - 1 <= from || !isOperator(at - 1) || !texts[at - 1].removeSuffix("~").endsWith("::")) return null
        if (texts[at - 1][0] != '>') return if (isName(at - 2)) texts[at - 2] else null
        // `Box<T>::get`
        var depth = 0
        var i = at - 1
        while (i > from) {
            if (isOperator(i)) for (c in texts[i]) if (c == '>') depth++ else if (c == '<') depth--
            i--
            if (depth <= 0) break
        }
        return if (isName(i)) texts[i] else null
    }

    // A statement that ends with the `;` at [end].
    private fun statement(now: Statement, end: Int, within: String?, depth: Int) {
        val start = now.start
        if (now.alias) {
            val name = lastName(start, end)
            if (name >= 0 && texts[name] != now.known) declare(name, SymbolKind.Class, depth)
            return
        }
        when (texts[start]) {
            "using" -> {
                if (now.assigned >= 0 && isName(start + 1)) declare(start + 1, SymbolKind.Class, depth)
                return
            }
            "typedef" -> {
                val name = if (now.pointer >= 0) now.pointer else if (now.named >= 0) now.named else lastName(start + 1, end)
                // `typedef struct Point Point;` is one name, which its struct has already.
                if (name > start + 1 && !(texts[start + 1] in TYPES && texts[name - 1] == texts[name])) declare(name, SymbolKind.Class, depth)
                return
            }
            // Something that is declared elsewhere.
            "friend", "namespace", "static_assert", "template", "extern" -> if (texts[start] != "extern" || now.parameters < 0) return
        }
        if (now.pointer >= 0) return declare(now.pointer, SymbolKind.Property, depth)
        if (now.parameters >= 0 || now.operator >= 0 && now.assigned < 0) {
            if (now.parameters >= 0) function(now, within, depth)
            return
        }
        variables(now, end, depth)
    }

    private fun lastName(from: Int, end: Int): Int {
        var name = -1
        var i = from
        while (i < end) {
            if (texts[i] == "[" || texts[i] == "(") i = closing(i, end) else if (isName(i)) name = i
            i++
        }
        return name
    }

    // `int a = 1, *b, c[3];`
    private fun variables(now: Statement, end: Int, depth: Int) {
        var from = now.start
        var angles = 0
        var name = -1
        // Whether the name that is there now stands: something follows it that is no name.
        var fixed = false
        var first = true
        var i = from
        while (i <= end) {
            val text = texts[i]
            if (i == end || text == "," && angles == 0) {
                // The first one has its type before it; `struct Point;` only says that there is one.
                val typed = now.typed || !first || name > from && !(now.type >= 0 && names(now.type + 1, name) == 0)
                if (name >= 0 && typed) declare(name, SymbolKind.Property, depth)
                from = i + 1
                name = -1
                fixed = false
                first = false
            } else if (text == "(" || text == "[" || text == "{") {
                if (angles == 0) fixed = true
                i = closing(i, end)
            } else if (isOperator(i)) {
                if (!fixed) angles = angles(text, angles)
                if (angles == 0 && text[0] == '=' || text[0] == ':' && !text.startsWith("::")) fixed = true
            } else if (!fixed && angles == 0 && isName(i)) {
                name = i
            }
            i++
        }
    }

    private fun names(from: Int, to: Int): Int = (from until to).count { isName(it) }

    private companion object {
        // In front of the name of a macro, which no token starts with.
        const val DEFINED = "\u0000"
        val BRACKETS = "(){}[],;".associateWith { it.toString() }
        val TYPES = setOf("class", "struct", "union", "enum")
        val ACCESS = setOf("public", "protected", "private", "signals", "slots", "Q_SIGNALS")

        // Names whose brackets are no parameters.
        val ATTRIBUTES = setOf("__attribute__", "__declspec", "__asm__", "__asm", "asm", "_Alignas")
        val DIRECTIVE = Regex("""[ \t]*([a-z]+)[ \t]*(.*)""")
        val MACRO = Regex("""([A-Za-z_]\w*)(\()?(.*)""")
    }
}
