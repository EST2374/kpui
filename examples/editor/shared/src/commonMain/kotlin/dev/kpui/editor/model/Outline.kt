package dev.kpui.editor.model

import dev.kpui.editor.model.language.DescribedOutline
import dev.kpui.editor.model.language.DescribedTokenizer
import dev.kpui.editor.model.language.LanguageDescription
import dev.kpui.editor.model.language.Languages
import dev.kpui.editor.model.language.PhpTokenizer

/** What a declaration of the outline is, which decides its mark in the list. */
enum class SymbolKind { Namespace, Class, Interface, Object, Enum, Function, Property }

/**
 * A declaration of a file: its [name], where the name starts ([offset]) and how many classes
 * (or namespaces) it is declared in ([depth]). [owner] is the class that it belongs to where the
 * text puts it outside of that, as C++ does with `int Cart::total()`, and Rust and Go always do.
 */
data class OutlineSymbol(val name: String, val kind: SymbolKind, val offset: Int, val depth: Int, val owner: String? = null)

/**
 * The declarations of a file from the tokenizer's tokens, without a language server (stage
 * EM3): classes, interfaces, objects and enums, and the functions and properties declared in
 * them or at the top. What a function declares inside its body is left out, as IntelliJ's
 * file structure leaves it out. It reads tokens, not a syntax tree, so it follows the usual
 * shape of Kotlin, Java, C# and, each with a reader of its own, C and C++, JavaScript and
 * TypeScript, Python, Rust and Go, and of the languages that are only described ([DescribedOutline]); code it does not understand costs entries, not the rest of the list.
 */
object Outline {
    /** The declarations of [rope], read with [tokenizer], in the order of the text. */
    fun of(rope: Rope, tokenizer: Tokenizer): List<OutlineSymbol> = when (tokenizer) {
        KotlinTokenizer -> Reader(rope, tokenizer, kotlin = true).read()
        JavaTokenizer -> Reader(rope, tokenizer, kotlin = false, java = true).read()
        CSharpTokenizer -> Reader(rope, tokenizer, kotlin = false).read()
        CTokenizer -> COutline(rope).read()
        is ScriptTokenizer -> ScriptOutline(rope, tokenizer).read()
        PythonTokenizer -> PythonOutline(rope).read()
        RustTokenizer -> RustOutline(rope).read()
        GoTokenizer -> GoOutline(rope).read()
        else -> described(tokenizer)?.let { DescribedOutline(rope, tokenizer, it).read() } ?: emptyList()
    }

    // The description that a language is read by, if it says what declares something.
    private fun described(tokenizer: Tokenizer): LanguageDescription? =
        (if (tokenizer === PhpTokenizer) Languages.Php else (tokenizer as? DescribedTokenizer)?.description)?.takeIf { it.declares.isNotEmpty() || it.assigned.isNotEmpty() || it.signature != null }

    /** Whether files that [tokenizer] reads have an outline. */
    fun reads(tokenizer: Tokenizer): Boolean = when (tokenizer) {
        KotlinTokenizer, JavaTokenizer, CSharpTokenizer, CTokenizer, PythonTokenizer, RustTokenizer, GoTokenizer, is ScriptTokenizer -> true
        else -> described(tokenizer) != null
    }

    private class Reader(private val rope: Rope, private val tokenizer: Tokenizer, private val kotlin: Boolean, private val java: Boolean = false) {
        private val symbols = ArrayList<OutlineSymbol>()

        // Per open brace, whether what it holds is listed: a class's body is, a function's or a
        // block's is not.
        private val braces = ArrayList<Boolean>()
        private var depth = 0
        private var parentheses = 0

        // The keyword that waits for its name (`fun`, `class`, ...), and the keyword before it.
        private var awaiting: String? = null
        private var before: String? = null

        // What the next `{` opens: a class whose body is listed (true), a function (false), or
        // nothing declared (null).
        private var opens: Boolean? = null

        // The last significant token of the line: its kind and text.
        private var lastKind: TokenKind? = null
        private var lastText = ""

        private val listing: Boolean get() = parentheses == 0 && (braces.isEmpty() || braces.last())

        fun read(): List<OutlineSymbol> {
            val tokens = Tokens()
            var state = 0
            for (line in 0 until rope.lineCount) {
                val text = rope.line(line)
                state = tokenizer.tokenize(text, state, tokens)
                val start = rope.lineStart(line)
                // A declaration's header may go on in the next line (`: Base {`, `where`), but
                // a line that starts anew means the declaration had no body.
                if (opens != null && parentheses == 0 && !continues(text)) opens = null
                lastKind = null
                for (i in 0 until tokens.count) {
                    val kind = tokens.kind(i)
                    if (kind == TokenKind.Whitespace || kind == TokenKind.Comment) continue
                    val from = tokens.start(i)
                    val word = text.substring(from, tokens.end(i))
                    token(kind, word, start + from, text, tokens, i)
                    lastKind = kind
                    lastText = word
                }
                // A declaration's name is on the line of its keyword.
                awaiting = null
            }
            return symbols
        }

        private fun continues(line: String): Boolean {
            val trimmed = line.trimStart()
            return trimmed.isEmpty() || trimmed[0] in ":,{)=" || trimmed.startsWith("where") ||
                trimmed.startsWith("//") || trimmed.startsWith("/*") || trimmed.startsWith("*") ||
                trimmed.startsWith("@") || trimmed.startsWith("[")
        }

        private fun token(kind: TokenKind, word: String, offset: Int, line: String, tokens: Tokens, index: Int) {
            if (kind == TokenKind.Punctuation || kind == TokenKind.Operator) {
                // `fun <T> T.name(`: a function's name may come after punctuation.
                if (awaiting != null && awaiting != "fun" && word != ".") cancelAwaiting(offset)
                punctuation(word)
                return
            }
            if (kind == TokenKind.Keyword) {
                keyword(word)
                return
            }
            val name = kind == TokenKind.Identifier || kind == TokenKind.Type || kind == TokenKind.Function
            if (!name) return
            when (val waiting = awaiting) {
                null -> if (!kotlin) csharpMember(kind, word, offset, line, tokens, index)
                "fun" -> if (kind == TokenKind.Function) {
                    add(word, SymbolKind.Function, offset)
                    if (parentheses == 0) opens = false
                    awaiting = null
                }
                "val", "var" -> {
                    // `val Foo.bar` is an extension: the name is what follows the last dot.
                    if (nextIs(line, tokens, index, ".")) return
                    add(word, SymbolKind.Property, offset)
                    awaiting = null
                }
                else -> {
                    val symbolKind = when (waiting) {
                        "interface", "@interface" -> SymbolKind.Interface
                        "object" -> SymbolKind.Object
                        "enum" -> SymbolKind.Enum
                        "namespace" -> SymbolKind.Namespace
                        "class" -> if (before == "enum") SymbolKind.Enum else SymbolKind.Class
                        else -> SymbolKind.Class
                    }
                    // A namespace's name has dots in it, `Company.Product`: the last part shows.
                    if (waiting == "namespace" && nextIs(line, tokens, index, ".")) return
                    add(word, symbolKind, offset)
                    if (parentheses == 0) opens = if (waiting == "typealias") null else true
                    awaiting = null
                }
            }
        }

        private fun keyword(word: String) {
            val declares = when {
                kotlin -> word in KOTLIN_DECLARATIONS
                // `Point.class` declares nothing.
                java -> word in JAVA_DECLARATIONS && !lastText.endsWith(".")
                else -> word in CSHARP_DECLARATIONS
            }
            if (declares) {
                // `enum class`, `companion object`, `fun interface`: the word before tells.
                before = lastText
                awaiting = word
                // A `val` in a class header's parentheses is a parameter here.
                if ((word == "val" || word == "var") && !listing) awaiting = null
            }
        }

        // A keyword waited for a name and got punctuation: an anonymous object, a companion
        // object without a name, or a destructuring `val (a, b)`.
        private fun cancelAwaiting(offset: Int) {
            if (awaiting == "object" && before == "companion") {
                add("companion object", SymbolKind.Object, offset)
                opens = true
            }
            awaiting = null
        }

        private fun punctuation(word: String) {
            for (c in word) when (c) {
                '(' -> parentheses++
                ')' -> if (parentheses > 0) parentheses--
                '{' -> {
                    braces.add(opens == true && listing)
                    if (braces.last()) depth++
                    // One in the header's parentheses is a default's, `class Keymap(block: () -> Unit = {}) {`:
                    // the body is still to come.
                    if (parentheses == 0) opens = null
                }
                '}' -> if (braces.isNotEmpty()) {
                    if (braces.removeAt(braces.lastIndex)) depth--
                }
                ';' -> if (parentheses == 0) opens = null
            }
        }

        // C# and Java declare their members without a keyword: a name after a type, followed by
        // `(` (a method), in C# by `{` (a property), in Java by what ends a field's name.
        private fun csharpMember(kind: TokenKind, word: String, offset: Int, line: String, tokens: Tokens, index: Int) {
            if (!listing || braces.isEmpty()) return
            val afterType = when (lastKind) {
                TokenKind.Type, TokenKind.Identifier -> true
                TokenKind.Keyword -> lastText !in NOT_A_TYPE
                TokenKind.Operator -> lastText.endsWith(">") && !lastText.endsWith("=>")
                TokenKind.Punctuation -> lastText.endsWith("]")
                else -> false
            }
            if (!afterType) return
            if (kind == TokenKind.Function) {
                add(word, SymbolKind.Function, offset)
                opens = false
            } else if (java) {
                if (kind == TokenKind.Identifier || kind == TokenKind.Type) {
                    if (FIELD_ENDS.any { nextIs(line, tokens, index, it) }) add(word, SymbolKind.Property, offset)
                }
            } else if (nextIs(line, tokens, index, "{") || nextIs(line, tokens, index, "=>")) {
                add(word, SymbolKind.Property, offset)
                opens = false
            }
        }

        // Whether the next significant token of the line starts with [text].
        private fun nextIs(line: String, tokens: Tokens, index: Int, text: String): Boolean {
            for (j in index + 1 until tokens.count) {
                val kind = tokens.kind(j)
                if (kind == TokenKind.Whitespace || kind == TokenKind.Comment) continue
                return line.startsWith(text, tokens.start(j))
            }
            return false
        }

        private fun add(name: String, kind: SymbolKind, offset: Int) {
            if (!listing) return
            symbols.add(OutlineSymbol(name, kind, offset, depth))
        }
    }

    private val KOTLIN_DECLARATIONS = setOf("class", "interface", "object", "fun", "val", "var", "typealias")
    private val JAVA_DECLARATIONS = setOf("class", "interface", "@interface", "enum", "record")
    private val FIELD_ENDS = listOf(";", "=", ",")
    private val CSHARP_DECLARATIONS = setOf("class", "struct", "interface", "enum", "record", "namespace")

    // Keywords after which a name followed by `(` is a call, not a method being declared.
    private val NOT_A_TYPE = setOf(
        "new", "return", "await", "throw", "in", "is", "as", "case", "nameof", "typeof", "sizeof",
        "yield", "else", "if", "while", "for", "foreach", "switch", "using", "lock", "when", "base", "this", "throws", "extends", "implements", "permits",
    )
}
