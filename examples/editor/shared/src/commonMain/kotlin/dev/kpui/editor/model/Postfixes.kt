package dev.kpui.editor.model

/**
 * A template that is written behind a value, as IntelliJ has them: `items.for` and Tab makes a
 * loop over `items`. The [body] is a [Template]'s, in which `$VALUE$` stands for the value,
 * `$OPERAND$` for the value in parentheses where an operator behind it would else take only a
 * part of it, `$NOT$` for its opposite, `$NAME$` for a name that fits it and `$ITEM$` for one
 * that fits what is in it. [example] is what the list shows of it, and [of] says what it takes.
 */
class Postfix internal constructor(val name: String, val example: String, internal val body: String, internal val of: PostfixValue)

/** What a [Postfix] takes of the code before it. */
internal enum class PostfixValue {
    /** An expression that is a statement of its own; what it becomes can only stand there. */
    Statement,

    /** The whole expression, wherever it stands: `a + b` of `f(a + b.par)`. */
    Expression,

    /** The last value: `b` of `a + b.not`. */
    Last,
}

/** A [postfix] behind a value, ready to take the place of the text [from] a place [until] another. */
class PostfixUse internal constructor(
    val postfix: Postfix,
    val from: Int,
    val until: Int,
    private val value: String,
    private val isSimple: Boolean,
    private val needsSemicolon: Boolean,
) {
    /** The code that it becomes on a line indented with [indent], one level more being [indentUnit]. */
    fun expand(indent: String, indentUnit: String, lineBreak: String = "\n"): Expansion {
        val body = postfix.body.replace("\$NAME\$", if (isSimple) Postfixes.nameFor(value) else "name")
            .replace("\$ITEM\$", if (isSimple) Postfixes.itemOf(value) else "item")
            .replace("\$VALUE\$", VALUE).replace("\$OPERAND\$", OPERAND).replace("\$NOT\$", OPPOSITE)
        val written = Templates.expand(Template("", "", if (needsSemicolon) body else body.replace(";", "")), indent, indentUnit, lineBreak)
        val texts = mapOf(
            VALUE[0] to value,
            OPERAND[0] to if (isSimple) value else "($value)",
            OPPOSITE[0] to if (isSimple) "!$value" else "!($value)",
        )
        // The value goes in last, so that nothing in it is read as a part of the template.
        val out = StringBuilder()
        val moved = IntArray(written.text.length + 1)
        for ((at, c) in written.text.withIndex()) {
            moved[at] = out.length
            val text = texts[c]
            if (text == null) out.append(c) else out.append(text)
        }
        moved[written.text.length] = out.length
        return Expansion(out.toString(), written.stops.map { moved[it.first] until moved[it.last + 1] }, moved[written.end])
    }

    private companion object {
        // Stand for the value while the rest is written out; no text has them.
        const val VALUE = "\uE000"
        const val OPERAND = "\uE001"
        const val OPPOSITE = "\uE002"
    }
}

/** The postfix templates of each language, and which value stands before one. */
object Postfixes {
    /** The templates of the language [tokenizer] reads; none for plain text. */
    fun of(tokenizer: Tokenizer): List<Postfix> = when (tokenizer) {
        KotlinTokenizer -> KOTLIN
        JavaTokenizer -> JAVA
        CSharpTokenizer -> CSHARP
        CTokenizer -> C_CPP
        is ScriptTokenizer -> SCRIPT
        GoTokenizer -> GO
        RustTokenizer -> RUST
        PythonTokenizer -> PYTHON
        else -> emptyList()
    }

    /**
     * What can be made of the value before the dot at [dot] of the text that [highlighter] reads,
     * by a template whose name starts with what is typed from the dot to [caret].
     */
    fun at(highlighter: Highlighter, dot: Int, caret: Int): List<PostfixUse> {
        val rope = highlighter.rope
        val language = highlighter.languageAt(rope.lineOf(dot))
        val prefix = rope.substring(dot + 1, caret)
        val matching = of(language).filter { it.name.startsWith(prefix) }
        if (matching.isEmpty()) return emptyList()
        val code = CodeBefore(highlighter, dot, language)
        val whole = code.expression() ?: return emptyList()
        // What stands behind it on the line would end up behind a loop.
        val rest = rope.substring(caret, rope.lineEnd(rope.lineOf(caret))).trim()
        val alone = rest.isEmpty() || rest == ";" || rest.startsWith("}")
        val last = code.lastValue() ?: whole.from
        val semicolons = usesSemicolons(rope, language)
        return matching.mapNotNull { postfix ->
            val statement = postfix.of == PostfixValue.Statement
            if (statement && !(whole.isStatement && alone)) return@mapNotNull null
            val from = if (postfix.of == PostfixValue.Last) last else whole.from
            // The template brings the semicolon that is there already.
            val until = if (statement && rest == ";") rope.lineEnd(rope.lineOf(caret)) else caret
            PostfixUse(postfix, from, until, rope.substring(from, code.end), from == last, semicolons)
        }
    }

    // JavaScript goes with semicolons and without; the lines above say which.
    internal fun usesSemicolons(rope: Rope, language: Tokenizer): Boolean {
        if (language !is ScriptTokenizer) return true
        var lines = 0
        for (line in 0 until minOf(rope.lineCount, 500)) {
            val text = rope.line(line).trim()
            if (text.endsWith(";")) return true
            if (text.isNotEmpty()) lines++
        }
        return lines < 5
    }

    /** A name for what [value] is: `user` of `repository.getUser(1)`; `name` where the value says none, or is that name itself. */
    internal fun nameFor(value: String): String {
        val last = lastName(value) ?: return "name"
        val verb = VERBS.firstOrNull { last.length > it.length && last.startsWith(it) && (last[it.length].isUpperCase() || last[it.length] == '_') }
        val bare = if (verb == null) last else last.substring(verb.length).trimStart('_')
        val name = bare.replaceFirstChar { it.lowercase() }
        return if (bare.isEmpty() || !name[0].isLetter() || name == value || name in RESERVED) "name" else name
    }

    /** A name for one of what is in [value]: `user` of `getUsers()`. */
    internal fun itemOf(value: String): String {
        val name = nameFor(value).let { if (it == "name") lastName(value)?.replaceFirstChar { c -> c.lowercase() } ?: "" else it }
        val one = when {
            name.length > 4 && name.endsWith("ies") -> name.dropLast(3) + "y"
            name.length > 4 && ES.any { name.endsWith(it) } -> name.dropLast(2)
            name.length > 2 && name.endsWith("s") && !name.endsWith("ss") -> name.dropLast(1)
            name.length > 5 && name.endsWith("List") -> name.dropLast(4)
            else -> "item"
        }
        return if (one in RESERVED) "item" else one
    }

    // The name that [value] ends with, before the arguments of a call: `getUser` of `a.getUser(b(1))`.
    private fun lastName(value: String): String? {
        var end = value.length
        while (end > 0 && value[end - 1] in ")]}!?") {
            val close = value[--end]
            if (close == '!' || close == '?') continue
            val open = if (close == ')') '(' else if (close == ']') '[' else '{'
            var depth = 1
            while (end > 0 && depth > 0) {
                end--
                if (value[end] == close) depth++ else if (value[end] == open) depth--
            }
            while (end > 0 && value[end - 1] == ' ') end--
        }
        var start = end
        while (start > 0 && (value[start - 1].isLetterOrDigit() || value[start - 1] == '_')) start--
        return if (start < end && value[start].isLetter()) value.substring(start, end) else null
    }

    private val VERBS = listOf("get", "find", "load", "read", "create", "make", "fetch", "query", "to", "as", "new")
    private val ES = listOf("sses", "shes", "ches", "xes")

    // Words that some language keeps for itself, and that such a name can come out as.
    private val RESERVED = setOf(
        "class", "object", "this", "super", "self", "null", "none", "true", "false", "in", "is", "as", "val", "var", "let", "for", "if", "do",
        "new", "string", "int", "long", "double", "float", "char", "bool", "boolean", "byte", "type", "default", "case", "switch", "package",
        "import", "interface", "enum", "struct", "map", "range", "func", "fun", "ref", "out", "event", "lock", "match", "impl", "mod", "use",
        "async", "await", "return", "try", "catch", "throw", "static", "public", "private", "const", "void", "short", "namespace", "from",
    )

    private fun statement(name: String, example: String, body: String) = Postfix(name, example, body, PostfixValue.Statement)

    private fun expression(name: String, example: String, body: String) = Postfix(name, example, body, PostfixValue.Expression)

    private fun last(name: String, example: String, body: String) = Postfix(name, example, body, PostfixValue.Last)

    // What the languages with parentheses and braces have in common, for each way to open a block.
    private fun blocks(open: String) = listOf(
        statement("if", "if (value)", "if (\$VALUE\$)$open\n\t$0\n}"),
        statement("else", "if (!value)", "if (\$NOT\$)$open\n\t$0\n}"),
        statement("while", "while (value)", "while (\$VALUE\$)$open\n\t$0\n}"),
    )

    private fun nulls(open: String, isNull: String, notNull: String) = listOf(
        statement("null", "if (value $isNull)", "if (\$OPERAND\$ $isNull)$open\n\t$0\n}"),
        statement("nn", "if (value $notNull)", "if (\$OPERAND\$ $notNull)$open\n\t$0\n}"),
    )

    private val COMMON = listOf(
        last("not", "!value", "\$NOT\$$0"),
        expression("par", "(value)", "(\$VALUE\$)$0"),
        last("arg", "function(value)", "\${1:function}(\$VALUE\$)$0"),
    )

    private val KOTLIN = listOf(
        statement("val", "val name = value", "val \${1:\$NAME\$} = \$VALUE\$$0"),
        statement("var", "var name = value", "var \${1:\$NAME\$} = \$VALUE\$$0"),
        statement("for", "for (item in value)", "for (\${1:\$ITEM\$} in \$VALUE\$) {\n\t$0\n}"),
        statement("fori", "for (i in 0 until value)", "for (\${1:i} in 0 until \$OPERAND\$) {\n\t$0\n}"),
    ) + blocks(" {") + nulls(" {", "== null", "!= null") + listOf(
        statement("when", "when (value)", "when (\$VALUE\$) {\n\t$0\n}"),
        statement("with", "with(value)", "with(\$VALUE\$) {\n\t$0\n}"),
        statement("return", "return value", "return \$VALUE\$$0"),
        statement("throw", "throw value", "throw \$VALUE\$$0"),
        statement("sout", "println(value)", "println(\$VALUE\$)$0"),
        statement("try", "try { value }", "try {\n\t\$VALUE\$\n} catch (e: \${1:Exception}) {\n\t$0\n}"),
    ) + COMMON

    private val JAVA = listOf(
        statement("var", "var name = value;", "var \${1:\$NAME\$} = \$VALUE\$;$0"),
        statement("for", "for (var item : value)", "for (\${1:var} \${2:\$ITEM\$} : \$VALUE\$) {\n\t$0\n}"),
        statement("fori", "for (int i = 0; i < value; i++)", "for (int i = 0; i < \$OPERAND\$; i++) {\n\t$0\n}"),
    ) + blocks(" {") + nulls(" {", "== null", "!= null") + listOf(
        statement("switch", "switch (value)", "switch (\$VALUE\$) {\n\tcase $1 -> $0\n\tdefault -> {}\n}"),
        statement("return", "return value;", "return \$VALUE\$;$0"),
        statement("throw", "throw value;", "throw \$VALUE\$;$0"),
        statement("sout", "System.out.println(value);", "System.out.println(\$VALUE\$);$0"),
        statement("serr", "System.err.println(value);", "System.err.println(\$VALUE\$);$0"),
        statement("try", "try { value; }", "try {\n\t\$VALUE\$;\n} catch (\${1:Exception} e) {\n\t$0\n}"),
        statement("synchronized", "synchronized (value)", "synchronized (\$VALUE\$) {\n\t$0\n}"),
        last("cast", "((Type) value)", "((\${1:Type}) \$VALUE\$)$0"),
        last("new", "new value()", "new \$VALUE\$($0)"),
        expression("opt", "Optional.ofNullable(value)", "Optional.ofNullable(\$VALUE\$)$0"),
    ) + COMMON

    private val CSHARP = listOf(
        statement("var", "var name = value;", "var \${1:\$NAME\$} = \$VALUE\$;$0"),
        statement("foreach", "foreach (var item in value)", "foreach (var \${1:\$ITEM\$} in \$VALUE\$)\n{\n\t$0\n}"),
        statement("for", "for (int i = 0; i < value; i++)", "for (int i = 0; i < \$OPERAND\$; i++)\n{\n\t$0\n}"),
    ) + blocks("\n{") + nulls("\n{", "is null", "is not null") + listOf(
        statement("switch", "switch (value)", "switch (\$VALUE\$)\n{\n\tcase $1:\n\t\t$0\n\t\tbreak;\n}"),
        statement("return", "return value;", "return \$VALUE\$;$0"),
        statement("throw", "throw value;", "throw \$VALUE\$;$0"),
        statement("cw", "Console.WriteLine(value);", "Console.WriteLine(\$VALUE\$);$0"),
        statement("using", "using var name = value;", "using var \${1:\$NAME\$} = \$VALUE\$;$0"),
        statement("lock", "lock (value)", "lock (\$VALUE\$)\n{\n\t$0\n}"),
        statement("await", "await value;", "await \$VALUE\$;$0"),
        last("cast", "((Type)value)", "((\${1:Type})\$VALUE\$)$0"),
        last("new", "new value()", "new \$VALUE\$($0)"),
    ) + COMMON

    private val C_CPP = listOf(
        statement("auto", "C++: auto name = value;", "auto \${1:\$NAME\$} = \$VALUE\$;$0"),
        statement("for", "C++: for (const auto& item : value)", "for (const auto& \${1:\$ITEM\$} : \$VALUE\$) {\n\t$0\n}"),
        statement("fori", "for (int i = 0; i < value; i++)", "for (int i = 0; i < \$OPERAND\$; i++) {\n\t$0\n}"),
    ) + blocks(" {") + listOf(
        statement("switch", "switch (value)", "switch (\$VALUE\$) {\n\tcase $1:\n\t\t$0\n\t\tbreak;\n\tdefault:\n\t\tbreak;\n}"),
        statement("return", "return value;", "return \$VALUE\$;$0"),
        statement("cout", "C++: std::cout << value", "std::cout << \$OPERAND\$ << std::endl;$0"),
        last("cast", "((type) value)", "((\${1:int}) \$VALUE\$)$0"),
        last("sizeof", "sizeof(value)", "sizeof(\$VALUE\$)$0"),
        last("move", "C++: std::move(value)", "std::move(\$VALUE\$)$0"),
    ) + COMMON

    private val SCRIPT = listOf(
        statement("const", "const name = value", "const \${1:\$NAME\$} = \$VALUE\$;$0"),
        statement("let", "let name = value", "let \${1:\$NAME\$} = \$VALUE\$;$0"),
        statement("for", "for (const item of value)", "for (const \${1:\$ITEM\$} of \$VALUE\$) {\n\t$0\n}"),
        statement("forin", "for (const key in value)", "for (const \${1:key} in \$VALUE\$) {\n\t$0\n}"),
    ) + blocks(" {") + nulls(" {", "== null", "!= null") + listOf(
        statement("switch", "switch (value)", "switch (\$VALUE\$) {\n\tcase $1:\n\t\t$0\n\t\tbreak\n}"),
        statement("return", "return value", "return \$VALUE\$;$0"),
        statement("throw", "throw value", "throw \$VALUE\$;$0"),
        statement("log", "console.log(value)", "console.log(\$VALUE\$);$0"),
        expression("await", "await value", "await \$VALUE\$$0"),
        last("typeof", "typeof value", "typeof \$VALUE\$$0"),
        last("new", "new value()", "new \$VALUE\$($0)"),
    ) + COMMON

    private val GO = listOf(
        statement("var", "name := value", "\${1:\$NAME\$} := \$VALUE\$$0"),
        statement("varerr", "name, err := value", "\${1:\$NAME\$}, err := \$VALUE\$\nif err != nil {\n\treturn $0\n}"),
        statement("for", "for _, item := range value", "for \${1:_}, \${2:\$ITEM\$} := range \$VALUE\$ {\n\t$0\n}"),
        statement("fori", "for i := 0; i < value; i++", "for i := 0; i < \$OPERAND\$; i++ {\n\t$0\n}"),
        statement("if", "if value", "if \$VALUE\$ {\n\t$0\n}"),
        statement("else", "if !value", "if \$NOT\$ {\n\t$0\n}"),
        statement("nil", "if value == nil", "if \$OPERAND\$ == nil {\n\t$0\n}"),
        statement("nn", "if value != nil", "if \$OPERAND\$ != nil {\n\t$0\n}"),
        statement("switch", "switch value", "switch \$VALUE\$ {\ncase $1:\n\t$0\n}"),
        statement("return", "return value", "return \$VALUE\$$0"),
        statement("append", "value = append(value, item)", "\$VALUE\$ = append(\$VALUE\$, $1)$0"),
        expression("len", "len(value)", "len(\$VALUE\$)$0"),
    ) + COMMON

    private val RUST = listOf(
        statement("let", "let name = value;", "let \${1:\$NAME\$} = \$VALUE\$;$0"),
        statement("letm", "let mut name = value;", "let mut \${1:\$NAME\$} = \$VALUE\$;$0"),
        statement("for", "for item in value", "for \${1:\$ITEM\$} in \$VALUE\$ {\n\t$0\n}"),
        statement("if", "if value", "if \$VALUE\$ {\n\t$0\n}"),
        statement("else", "if !value", "if \$NOT\$ {\n\t$0\n}"),
        statement("while", "while value", "while \$VALUE\$ {\n\t$0\n}"),
        statement("match", "match value", "match \$VALUE\$ {\n\t$1 => $0,\n}"),
        statement("return", "return value;", "return \$VALUE\$;$0"),
        expression("ok", "Ok(value)", "Ok(\$VALUE\$)$0"),
        expression("err", "Err(value)", "Err(\$VALUE\$)$0"),
        expression("some", "Some(value)", "Some(\$VALUE\$)$0"),
        expression("box", "Box::new(value)", "Box::new(\$VALUE\$)$0"),
        expression("dbg", "dbg!(value)", "dbg!(\$VALUE\$)$0"),
        last("ref", "&value", "&\$VALUE\$$0"),
        last("refm", "&mut value", "&mut \$VALUE\$$0"),
        last("deref", "*value", "*\$VALUE\$$0"),
    ) + COMMON

    private val PYTHON = listOf(
        statement("var", "name = value", "\${1:\$NAME\$} = \$VALUE\$$0"),
        statement("for", "for item in value:", "for \${1:\$ITEM\$} in \$VALUE\$:\n\t$0"),
        statement("fori", "for i in range(value):", "for \${1:i} in range(\$VALUE\$):\n\t$0"),
        statement("if", "if value:", "if \$VALUE\$:\n\t$0"),
        statement("else", "if not value:", "if not \$OPERAND\$:\n\t$0"),
        statement("none", "if value is None:", "if \$OPERAND\$ is None:\n\t$0"),
        statement("nn", "if value is not None:", "if \$OPERAND\$ is not None:\n\t$0"),
        statement("while", "while value:", "while \$VALUE\$:\n\t$0"),
        statement("return", "return value", "return \$VALUE\$$0"),
        statement("raise", "raise value", "raise \$VALUE\$$0"),
        statement("print", "print(value)", "print(\$VALUE\$)$0"),
        expression("len", "len(value)", "len(\$VALUE\$)$0"),
        last("not", "not value", "not \$VALUE\$$0"),
        expression("par", "(value)", "(\$VALUE\$)$0"),
        last("arg", "function(value)", "\${1:function}(\$VALUE\$)$0"),
    )
}

/** An expression: where it starts, and whether nothing but it stands in its statement. */
internal class ExpressionBefore(val from: Int, val isStatement: Boolean)

/**
 * The code before the dot at [dot], read backwards from there: only as much of it as the
 * expression takes, since this runs while somebody types in a file of any length.
 */
internal class CodeBefore(private val highlighter: Highlighter, private val dot: Int, private val language: Tokenizer) {
    private enum class Kind { Name, Word, Value, Sign }

    private class Piece(val kind: Kind, val text: String, val from: Int, val until: Int, val line: Int, val lastLine: Int = line)

    private val rope = highlighter.rope

    // The last one first.
    private val pieces = ArrayList<Piece>()
    private var line = rope.lineOf(dot) + 1
    private val tokens = Tokens()

    // `user?.if` means `user`; in Rust the sign belongs to the value.
    private val start = if (language != RustTokenizer && piece(0)?.let { it.text == "?" && it.until == dot } == true) 1 else 0

    /** Where the value before the dot ends. */
    val end: Int get() = piece(start)?.until ?: dot

    /** The whole expression before the dot, or `null` where none can stand or it is not written right. */
    fun expression(): ExpressionBefore? {
        var i = start
        var first = -1
        var isStatement = true
        while (true) {
            val piece = piece(i) ?: break
            val next = if (i > start) piece(i - 1) else null
            if (next != null && piece.lastLine < next.line && !goesOn(piece, next)) break
            val text = piece.text
            when {
                piece.kind == Kind.Sign && text in CLOSING -> {
                    val open = opening(i) ?: return null
                    // `if (ready) user.return`: what stands behind the condition is a statement.
                    if (next != null && next.kind != Kind.Sign && piece(open + 1)?.text in CONTROLS) break
                    first = open
                    i = open + 1
                    continue
                }
                piece.kind == Kind.Sign && text in OPENING -> {
                    isStatement = text == "{"
                    break
                }
                piece.kind == Kind.Sign && text == ";" -> break
                piece.kind == Kind.Sign && (text == "," || text == ":" || text in ASSIGNS) -> {
                    isStatement = false
                    break
                }
                piece.kind == Kind.Sign && (text == "=>" || text == "->" && language != CTokenizer) -> {
                    isStatement = language == KotlinTokenizer
                    break
                }
                piece.kind == Kind.Word && text !in VALUES -> {
                    if (text in NO_CODE) return null
                    isStatement = text in CONTROLS
                    break
                }
                // `String name`: a declaration, whose name is no value yet. Kotlin has `a to b`.
                next != null && piece.kind != Kind.Sign && next.kind != Kind.Sign && language != KotlinTokenizer &&
                    piece.kind != Kind.Word && next.kind != Kind.Word -> {
                    isStatement = false
                    break
                }
            }
            first = i++
        }
        // A sign alone, or at its start one that needs something before it, is no expression.
        if (first < start || pieces[start].kind == Kind.Word && pieces[start].text !in STANDS_ALONE) return null
        if (pieces[first].kind == Kind.Sign && pieces[first].text !in STARTS) return null
        return ExpressionBefore(pieces[first].from, isStatement)
    }

    /** Where the last value before the dot starts: a name, a call, all that is chained to it; `null` for none. */
    fun lastValue(): Int? {
        var i = start
        var first = -1
        while (true) {
            val piece = piece(i) ?: break
            when {
                piece.kind == Kind.Sign && (piece.text == "!!" || piece.text == "?" || piece.text == "!") && first < 0 -> i++
                piece.kind == Kind.Sign && piece.text in CLOSING -> {
                    i = opening(i) ?: return null
                    first = i
                    val open = pieces[i++]
                    // What is called or indexed stands right before it, or before the lambda of a call.
                    if (open.text == "(") skipTypes(i)?.let { i = it }
                    val called = piece(i) ?: break
                    val touches = called.until == pieces[i - 1].from || open.text == "{" && language == KotlinTokenizer && called.line == open.line
                    val canBeCalled = called.kind == Kind.Name || called.kind == Kind.Value || called.text in CLOSING ||
                        called.text == "!!" || called.kind == Kind.Word && called.text in STANDS_ALONE
                    if (!touches || !canBeCalled) break
                    if (called.text == "!!") i++
                }
                piece.kind != Kind.Sign && (piece.kind != Kind.Word || piece.text in STANDS_ALONE) -> {
                    first = i++
                    val before = piece(i) ?: break
                    if (before.text in CHAINS || before.text == "->" && language == CTokenizer) {
                        i++
                        // `!!.`, `?.` of a run of signs.
                        while (piece(i)?.text == "!!") i++
                    } else {
                        if (before.kind == Kind.Word && before.text == "new") first = i
                        break
                    }
                }
                else -> break
            }
        }
        return if (first < 0) null else pieces[first].from
    }

    // Whether what ends a line and what starts the next one are of one expression.
    private fun goesOn(last: Piece, first: Piece): Boolean {
        // Go and Python end a statement with its line, but for what is in brackets or ends with a sign.
        if (first.kind == Kind.Sign && language != PythonTokenizer) {
            if (first.text in CHAINS) return true
            if (first.text in JOINS && language != GoTokenizer && language != KotlinTokenizer) return true
            if (language == KotlinTokenizer && first.text in KOTLIN_JOINS) return true
        }
        if (last.kind == Kind.Word) return last.text in VALUES && last.text !in STANDS_ALONE
        return last.kind == Kind.Sign && language != PythonTokenizer &&
            (last.text in CHAINS || last.text in JOINS || last.text in OPENING || last.text in ASSIGNS || last.text == ",")
    }

    // The bracket that opens the one at [at], or null.
    private fun opening(at: Int): Int? {
        val open = ArrayList<String>()
        var i = at
        while (true) {
            val piece = piece(i) ?: return null
            if (piece.kind == Kind.Sign) {
                if (piece.text in CLOSING) open += PAIRS.getValue(piece.text)
                if (piece.text in OPENING) {
                    if (open.removeLastOrNull() != piece.text) return null
                    if (open.isEmpty()) return i
                }
            }
            i++
        }
    }

    // Past the `<Int, String>` that ends at [at], or null where there is none.
    private fun skipTypes(at: Int): Int? {
        if (piece(at)?.text != ">") return null
        var depth = 0
        var i = at
        while (true) {
            val piece = piece(i) ?: return null
            when {
                piece.text == ">" -> depth++
                piece.text == "<" -> if (--depth == 0) return i + 1
                piece.kind == Kind.Sign && piece.text !in TYPE_SIGNS || piece.kind == Kind.Value -> return null
            }
            i++
        }
    }

    // The piece [at] steps before the dot, or null at the start of the text or where it gets too long.
    private fun piece(at: Int): Piece? {
        while (at >= pieces.size) {
            if (line == 0 || pieces.size > MOST) return null
            line--
            read()
        }
        return pieces[at]
    }

    private fun read() {
        val text = highlighter.tokens(line, tokens)
        val lineStart = rope.lineStart(line)
        val here = ArrayList<Piece>()
        // Whether the last piece is a string that this one can go on.
        var inString = highlighter.startsInside(line)
        var stringFrom = 0
        // How deep in the `${ }` of a string whose code is read as code: that is of the string as well.
        var inner = 0
        fun endString(until: Int) {
            if (inString && until > stringFrom) here += Piece(Kind.Value, "\"", lineStart + stringFrom, lineStart + until, line)
            inString = false
        }
        for (i in 0 until tokens.count) {
            val from = tokens.start(i)
            // The dot ends what is read.
            val until = minOf(tokens.end(i), (dot - lineStart).coerceAtLeast(0))
            if (from >= until) break
            val kind = tokens.kind(i)
            if (kind == TokenKind.Template) {
                if (text[tokens.end(i) - 1] == '{') inner++ else if (text[from] == '}' && inner > 0) inner--
            }
            if (kind == TokenKind.String || kind == TokenKind.Template || inner > 0) {
                if (!inString) {
                    inString = true
                    stringFrom = from
                }
                continue
            }
            endString(from)
            when (kind) {
                TokenKind.Whitespace, TokenKind.Comment -> {}
                TokenKind.Punctuation, TokenKind.Operator -> signs(text, from, until, lineStart, here)
                TokenKind.Keyword -> here += Piece(Kind.Word, text.substring(from, until), lineStart + from, lineStart + until, line)
                TokenKind.Annotation -> here += Piece(Kind.Sign, "@", lineStart + from, lineStart + until, line)
                TokenKind.Number -> here += Piece(Kind.Value, text.substring(from, until), lineStart + from, lineStart + until, line)
                else -> here += Piece(Kind.Name, text.substring(from, until), lineStart + from, lineStart + until, line)
            }
        }
        endString(minOf(text.length, (dot - lineStart).coerceAtLeast(0)))
        // A string over several lines is one value, its empty lines too.
        val below = pieces.lastOrNull()
        if (below != null && below.text == "\"" && highlighter.startsInside(below.line) && below.from == rope.lineStart(below.line)) {
            val end = if (text.isEmpty()) Piece(Kind.Value, "\"", lineStart, lineStart, line) else here.removeLastOrNull()
            if (end != null) pieces[pieces.size - 1] = Piece(Kind.Value, "\"", end.from, below.until, line, below.lastLine)
        }
        for (i in here.indices.reversed()) pieces += here[i]
    }

    // A run of signs, one after the other: `)!!.` is three.
    private fun signs(text: String, from: Int, until: Int, lineStart: Int, out: ArrayList<Piece>) {
        var at = from
        while (at < until) {
            val sign = SIGNS.firstOrNull { at + it.length <= until && text.startsWith(it, at) } ?: text.substring(at, at + 1)
            out += Piece(Kind.Sign, sign, lineStart + at, lineStart + at + sign.length, line)
            at += sign.length
        }
    }

    companion object {
        // More than any expression has that somebody wants a postfix behind.
        private const val MOST = 4_000

        val OPENING = setOf("(", "[", "{")
        val CLOSING = setOf(")", "]", "}")
        val PAIRS = mapOf(")" to "(", "]" to "[", "}" to "{")

        // The long ones first. No `>>`, which can end two lists of types.
        val SIGNS = listOf(
            "===", "!==", "...", "..<", "??=", "<<=", ">>=", "..", "?.", "?:", "??", "!!", "->", "=>", "::", ":=", "<-", "&&", "||",
            "==", "!=", "<=", ">=", "+=", "-=", "*=", "/=", "%=", "&=", "|=", "^=", "++", "--",
        )
        val ASSIGNS = setOf("=", "??=", "<<=", ">>=", ":=", "<-", "+=", "-=", "*=", "/=", "%=", "&=", "|=", "^=", "@")
        val CHAINS = setOf(".", "?.", "::")
        val JOINS = setOf("===", "!==", "?:", "??", "&&", "||", "==", "!=", "<=", ">=", "<", ">", "+", "-", "*", "/", "%", "&", "|", "^", "?", "..")
        val KOTLIN_JOINS = setOf("?:", "&&", "||")

        // What an expression can start with.
        val STARTS = setOf("(", "[", "{", "!", "-", "+", "~", "&", "*", "::", "++", "--", "<", "|")
        val TYPE_SIGNS = setOf(".", ",", "?", "*", "::", "&", "[", "]")

        // The words that are, or can stand in, a value.
        val STANDS_ALONE = setOf("this", "super", "self", "true", "false", "null", "nil", "None", "True", "False", "it", "field", "value", "undefined")
        val VALUES = STANDS_ALONE + setOf(
            "new", "is", "as", "in", "instanceof", "typeof", "sizeof", "nameof", "await", "and", "or", "not", "with", "of", "to", "mut", "ref",
            "int", "long", "short", "byte", "char", "double", "float", "bool", "boolean", "string", "object", "decimal", "unsigned", "signed", "move",
        )

        // What a statement can follow at once: `else user.return`.
        val CONTROLS = setOf("if", "while", "for", "foreach", "using", "lock", "else", "do")

        // Lines with dots in them that say no value.
        val NO_CODE = setOf("import", "package", "using", "namespace", "use", "from")
    }
}
