package dev.kpui.editor.model

/**
 * Something to put around lines of code, as IntelliJ's Surround With has it: its [name] in the
 * list, and the [body], written like a [Template]'s, in which `$SELECTION$` on a line of its own
 * stands for the lines.
 */
data class Surround(val name: String, val body: String)

/**
 * What surrounds some lines: the [edits] that do it, which leave the lines themselves in place,
 * and with them made, the [stops] to visit and where the [caret] ends.
 */
class Surrounded(val edits: List<Edit>, val stops: List<IntRange>, val caret: Int)

/** Surround With (Ctrl+Alt+T): what there is for each language, which lines it takes, and how they come to stand inside. */
object SurroundWith {
    private const val SELECTION = "\$SELECTION\$"

    // Stands for the lines while the rest is written out; no text has it.
    private const val HERE = "\uE000"

    /** What can be put around lines of the language [tokenizer] reads; nothing for plain text. */
    fun of(tokenizer: Tokenizer): List<Surround> = when (tokenizer) {
        KotlinTokenizer -> KOTLIN
        JavaTokenizer -> JAVA
        CSharpTokenizer -> CSHARP
        CTokenizer -> C_CPP
        is ScriptTokenizer -> SCRIPT
        RustTokenizer -> RUST
        GoTokenizer -> GO
        PythonTokenizer -> PYTHON
        else -> emptyList()
    }

    /**
     * The lines of [rope] that are meant by a selection from [from] to [to]: whole ones, without
     * the empty ones at its ends, and as many more as it takes for each bracket to have its
     * partner: the first line of a loop means all of it. `null` where there is only empty space.
     */
    fun lines(rope: Rope, from: Int, to: Int, highlighter: Highlighter? = null): IntRange? {
        val lines = inBrackets(rope, from, to, highlighter) ?: return null
        return if (highlighter?.languageAt(0) == PythonTokenizer) PythonBlocks(rope).whole(lines) else lines
    }

    private fun inBrackets(rope: Rope, from: Int, to: Int, highlighter: Highlighter?): IntRange? {
        var first = rope.lineOf(from)
        var last = rope.lineOf(to)
        // A selection of whole lines ends at the start of the next one.
        if (last > first && to == rope.lineStart(last)) last--
        while (first < last && rope.line(first).isBlank()) first++
        while (last > first && rope.line(last).isBlank()) last--
        if (first == last && rope.line(first).isBlank()) return null
        // Each round takes in at least one more line.
        while (true) {
            val before = Brackets.enclosing(rope, rope.lineStart(first), highlighter)
            val after = Brackets.enclosing(rope, rope.lineEnd(last), highlighter)
            if (before == after) return first..last
            if (after != null && after >= rope.lineStart(first)) {
                // One that is opened here and never closed is left as it is.
                val partner = Brackets.match(rope, after + 1, highlighter)?.second ?: return first..last
                if (rope.lineOf(partner) <= last) return first..last
                last = rope.lineOf(partner)
            } else {
                first = rope.lineOf(before ?: return first..last)
            }
        }
    }

    /**
     * Puts [with] around [lines] of the text that [highlighter] reads. They go in by one
     * [indentUnit], but for what must stay where it is: the inside of a string over several
     * lines, and what is for the preprocessor.
     */
    fun surround(highlighter: Highlighter, lines: IntRange, with: Surround, indentUnit: String): Surrounded {
        val rope = highlighter.rope
        val start = rope.lineStart(lines.first)
        val end = rope.lineEnd(lines.last)
        val indent = rope.line(lines.first).takeWhile { it == ' ' || it == '\t' }
        val template = Template("", with.name, with.body.replace(SELECTION, HERE))
        val written = Templates.expand(template, indent, indentUnit, Generate.lineBreakOf(rope))
        // The lines have their indentation already.
        val at = written.text.indexOf(indent + HERE)
        val behind = at + indent.length + HERE.length
        val edits = ArrayList<Edit>()
        var before = indent + written.text.substring(0, at)
        var grown = 0
        val tokens = Tokens()
        val hasDirectives = highlighter.languageAt(0).let { it == CTokenizer || it == CSharpTokenizer }
        for (line in lines) {
            val text = highlighter.tokens(line, tokens)
            val stays = text.isBlank() || hasDirectives && text.startsWith("#") ||
                line > lines.first && highlighter.startsInside(line) && tokens.count > 0 && tokens.kind(0) in IN_STRING
            val put = if (stays) before else before + indentUnit
            if (!stays) grown += indentUnit.length
            if (put.isNotEmpty()) edits += Edit(rope.lineStart(line), rope.lineStart(line), put)
            before = ""
        }
        edits += Edit(end, end, written.text.substring(behind))
        val longer = end - start + grown - (behind - at)
        fun moved(offset: Int) = start + indent.length + if (offset > at) offset + longer else offset
        return Surrounded(edits, written.stops.map { moved(it.first)..moved(it.last + 1) - 1 }, moved(written.end))
    }

    private val IN_STRING = setOf(TokenKind.String, TokenKind.Template)

    private val KOTLIN = listOf(
        Surround("if", "if ($1) {\n$SELECTION\n}$0"),
        Surround("if / else", "if ($1) {\n$SELECTION\n} else {\n\t$0\n}"),
        Surround("while", "while ($1) {\n$SELECTION\n}$0"),
        Surround("for", "for (\${1:item} in \${2:items}) {\n$SELECTION\n}$0"),
        Surround("try / catch", "try {\n$SELECTION\n} catch (e: \${1:Exception}) {\n\t$0\n}"),
        Surround("try / finally", "try {\n$SELECTION\n} finally {\n\t$0\n}"),
        Surround("try / catch / finally", "try {\n$SELECTION\n} catch (e: \${1:Exception}) {\n\t$2\n} finally {\n\t$0\n}"),
        Surround("run { }", "run {\n$SELECTION\n}$0"),
        Surround("{ }", "\${1:name} {\n$SELECTION\n}$0"),
    )

    private val JAVA = listOf(
        Surround("if", "if ($1) {\n$SELECTION\n}$0"),
        Surround("if / else", "if ($1) {\n$SELECTION\n} else {\n\t$0\n}"),
        Surround("while", "while ($1) {\n$SELECTION\n}$0"),
        Surround("do / while", "do {\n$SELECTION\n} while ($1);$0"),
        Surround("for", "for (\${1:int i = 0}; \${2:i < count}; \${3:i++}) {\n$SELECTION\n}$0"),
        Surround("for each", "for (\${1:var} \${2:item} : \${3:items}) {\n$SELECTION\n}$0"),
        Surround("try / catch", "try {\n$SELECTION\n} catch (\${1:Exception} e) {\n\t$0\n}"),
        Surround("try / finally", "try {\n$SELECTION\n} finally {\n\t$0\n}"),
        Surround("try / catch / finally", "try {\n$SELECTION\n} catch (\${1:Exception} e) {\n\t$2\n} finally {\n\t$0\n}"),
        Surround("synchronized", "synchronized (\${1:this}) {\n$SELECTION\n}$0"),
        Surround("{ }", "{\n$SELECTION\n}$0"),
    )

    private val CSHARP = listOf(
        Surround("if", "if ($1)\n{\n$SELECTION\n}$0"),
        Surround("if / else", "if ($1)\n{\n$SELECTION\n}\nelse\n{\n\t$0\n}"),
        Surround("while", "while ($1)\n{\n$SELECTION\n}$0"),
        Surround("do / while", "do\n{\n$SELECTION\n} while ($1);$0"),
        Surround("for", "for (\${1:int i = 0}; \${2:i < length}; \${3:i++})\n{\n$SELECTION\n}$0"),
        Surround("foreach", "foreach (var \${1:item} in \${2:collection})\n{\n$SELECTION\n}$0"),
        Surround("try / catch", "try\n{\n$SELECTION\n}\ncatch (\${1:Exception} e)\n{\n\t$0\n}"),
        Surround("try / finally", "try\n{\n$SELECTION\n}\nfinally\n{\n\t$0\n}"),
        Surround("using", "using ($1)\n{\n$SELECTION\n}$0"),
        Surround("lock", "lock ($1)\n{\n$SELECTION\n}$0"),
        Surround("{ }", "{\n$SELECTION\n}$0"),
    )

    private val C_CPP = listOf(
        Surround("if", "if ($1) {\n$SELECTION\n}$0"),
        Surround("if / else", "if ($1) {\n$SELECTION\n} else {\n\t$0\n}"),
        Surround("while", "while ($1) {\n$SELECTION\n}$0"),
        Surround("do / while", "do {\n$SELECTION\n} while ($1);$0"),
        Surround("for", "for (\${1:int i = 0}; \${2:i < n}; \${3:i++}) {\n$SELECTION\n}$0"),
        Surround("C++: for each", "for (const auto& \${1:item} : \${2:items}) {\n$SELECTION\n}$0"),
        Surround("C++: try / catch", "try {\n$SELECTION\n} catch (const \${1:std::exception}& e) {\n\t$0\n}"),
        Surround("{ }", "{\n$SELECTION\n}$0"),
    )

    private val SCRIPT = listOf(
        Surround("if", "if ($1) {\n$SELECTION\n}$0"),
        Surround("if / else", "if ($1) {\n$SELECTION\n} else {\n\t$0\n}"),
        Surround("while", "while ($1) {\n$SELECTION\n}$0"),
        Surround("do / while", "do {\n$SELECTION\n} while ($1);$0"),
        Surround("for", "for (\${1:let i = 0}; \${2:i < length}; \${3:i++}) {\n$SELECTION\n}$0"),
        Surround("for each", "for (const \${1:item} of \${2:items}) {\n$SELECTION\n}$0"),
        Surround("try / catch", "try {\n$SELECTION\n} catch (\${1:error}) {\n\t$0\n}"),
        Surround("try / finally", "try {\n$SELECTION\n} finally {\n\t$0\n}"),
        Surround("try / catch / finally", "try {\n$SELECTION\n} catch (\${1:error}) {\n\t$2\n} finally {\n\t$0\n}"),
        Surround("arrow function", "const \${1:name} = ($2) => {\n$SELECTION\n};$0"),
        Surround("{ }", "{\n$SELECTION\n}$0"),
    )

    private val RUST = listOf(
        Surround("if", "if $1 {\n$SELECTION\n}$0"),
        Surround("if / else", "if $1 {\n$SELECTION\n} else {\n\t$0\n}"),
        Surround("if let", "if let \${1:Some(value)} = \${2:option} {\n$SELECTION\n}$0"),
        Surround("for", "for \${1:item} in \${2:items} {\n$SELECTION\n}$0"),
        Surround("while", "while $1 {\n$SELECTION\n}$0"),
        Surround("while let", "while let \${1:Some(value)} = \${2:option} {\n$SELECTION\n}$0"),
        Surround("loop", "loop {\n$SELECTION\n}$0"),
        Surround("unsafe", "unsafe {\n$SELECTION\n}$0"),
        Surround("closure", "let \${1:name} = |$2| {\n$SELECTION\n};$0"),
        Surround("{ }", "{\n$SELECTION\n}$0"),
    )

    private val GO = listOf(
        Surround("if", "if $1 {\n$SELECTION\n}$0"),
        Surround("if / else", "if $1 {\n$SELECTION\n} else {\n\t$0\n}"),
        Surround("for", "for \${1:i := 0}; \${2:i < n}; \${3:i++} {\n$SELECTION\n}$0"),
        Surround("for range", "for \${1:_, item} := range \${2:items} {\n$SELECTION\n}$0"),
        Surround("for (while)", "for $1 {\n$SELECTION\n}$0"),
        Surround("go func", "go func() {\n$SELECTION\n}()$0"),
        Surround("defer func", "defer func() {\n$SELECTION\n}()$0"),
        Surround("func", "\${1:name} := func($2) {\n$SELECTION\n}$0"),
        Surround("{ }", "{\n$SELECTION\n}$0"),
    )

    private val PYTHON = listOf(
        Surround("if", "if $1:\n$SELECTION$0"),
        Surround("if / else", "if $1:\n$SELECTION\nelse:\n\t$0"),
        Surround("for", "for \${1:item} in \${2:items}:\n$SELECTION$0"),
        Surround("while", "while $1:\n$SELECTION$0"),
        Surround("with", "with \${1:open(path)} as \${2:file}:\n$SELECTION$0"),
        Surround("try / except", "try:\n$SELECTION\nexcept \${1:Exception} as error:\n\t$0"),
        Surround("try / finally", "try:\n$SELECTION\nfinally:\n\t$0"),
        Surround("try / except / finally", "try:\n$SELECTION\nexcept \${1:Exception} as error:\n\t$2\nfinally:\n\t$0"),
        Surround("def", "def \${1:name}($2):\n$SELECTION$0"),
    )
}
