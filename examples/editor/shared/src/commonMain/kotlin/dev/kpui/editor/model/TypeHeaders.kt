package dev.kpui.editor.model

import dev.kpui.editor.model.language.DescribedTokenizer
import dev.kpui.editor.model.language.PhpTokenizer

/**
 * A type and what its header says it extends or implements, [supers], as plain names. [offset] is
 * where the type is declared; in Rust there is one more for each `impl Brew for Cup`, with where
 * `Cup` stands there, which is no declaration ([isDeclaration]).
 */
class TypeHeader(val name: String, val offset: Int, val supers: List<Super>, val isDeclaration: Boolean = true) {
    /** A type that is extended, [name], and where the header says so. */
    data class Super(val name: String, val offset: Int)
}

/**
 * Reads the headers of the types in a file, for a type hierarchy where no language server tells
 * one. Like the [Outline] it reads tokens and knows no imports: two types of one name are the same
 * to it. Types inside a function are left out, as there. In Go a type does not say what it
 * implements, so there is none.
 */
object TypeHeaders {
    /** Whether the types in files that [tokenizer] reads say what they extend. */
    fun reads(tokenizer: Tokenizer): Boolean = Outline.reads(tokenizer) && tokenizer !== GoTokenizer && tokenizer !is DescribedTokenizer && tokenizer !== PhpTokenizer

    /** Whether a type in one of the languages can extend one in the other. */
    fun mix(one: Tokenizer, other: Tokenizer): Boolean = family(one) == family(other)

    private fun family(tokenizer: Tokenizer): Any = when (tokenizer) {
        JavaTokenizer -> KotlinTokenizer
        is ScriptTokenizer -> ScriptTokenizer.JavaScript
        else -> tokenizer
    }

    /** The types of [rope] in the order of the text, read with [tokenizer]. */
    fun of(rope: Rope, tokenizer: Tokenizer): List<TypeHeader> {
        if (!reads(tokenizer)) return emptyList()
        val types = Outline.of(rope, tokenizer).filter { it.kind in TYPES }
        val code = CodeTokens(rope, tokenizer)
        val found = ArrayList<TypeHeader>(types.size)
        var at = 0
        for (type in types) {
            while (at < code.size && code.offset(at) < type.offset) at++
            if (at < code.size && code.offset(at) == type.offset) found += TypeHeader(type.name, type.offset, Header(code, tokenizer).read(at))
        }
        if (tokenizer === RustTokenizer) {
            implementations(code, found)
            found.sortBy { it.offset }
        }
        return found
    }

    // What stands behind a type's name, up to its body.
    private class Header(private val code: CodeTokens, private val tokenizer: Tokenizer) {
        private val supers = ArrayList<TypeHeader.Super>()

        fun read(name: Int): List<TypeHeader.Super> {
            if (tokenizer === PythonTokenizer) {
                if (code.text(name + 1) == "(") names(name + 2, code.close(name + 1))
                return supers
            }
            // Only a trait asks for others there; a struct's are in its `impl`s.
            if (tokenizer === RustTokenizer && code.text(name - 1) != "trait") return supers
            var i = name + 1
            var angles = 0
            // Whether what follows are types that this one extends.
            var extends = false
            while (i < code.size) {
                val text = code.text(i)
                if (angles == 0) {
                    if (text == "{" || text == ";" || text == "}" || text == "=") break
                    if (ends(i)) break
                    when {
                        text == "extends" || text == "implements" -> extends = true
                        // Only in these does a colon come before them; TypeScript and Java have words for it.
                        text == ":" && !isDouble(i) && !extends -> extends = tokenizer !is ScriptTokenizer && tokenizer !== JavaTokenizer
                        text == "where" || text == "permits" -> break
                        // `Shape by other`: the other is a value.
                        text == "by" && tokenizer === KotlinTokenizer -> {
                            while (i < code.size && code.text(i) != "," && code.text(i) != "{" && !(i > name && ends(i))) i = code.after(i)
                            continue
                        }
                        extends -> add(i)
                    }
                }
                angles = maxOf(0, angles + code.angles(i))
                i = code.after(i)
            }
            return supers
        }

        // In Kotlin a type may have no body: its header ends with the line, unless something is still to come.
        private fun ends(at: Int): Boolean = tokenizer === KotlinTokenizer && code.line(at) != code.line(at - 1) &&
            code.text(at - 1) != "," && code.text(at - 1) != ":" && code.text(at) != ":" && code.text(at) != "," && code.text(at) != "where"

        // `class Cup(tea.Base, metaclass=Meta)`: the word before a `=` is no type, nor is what is behind it.
        private fun names(from: Int, to: Int) {
            var i = from
            while (i < to) {
                if (code.text(i + 1) == "=") {
                    while (i < to && code.text(i) != ",") i = code.after(i)
                } else {
                    add(i)
                    i = code.after(i)
                }
            }
        }

        private fun add(at: Int) {
            // Of `shop.Item` and `shop::Item` the last is the type.
            if (code.isName(at) && code.text(at + 1) != "." && code.text(at + 1) != "::" && !(code.text(at + 1) == ":" && isDouble(at + 1))) {
                supers += TypeHeader.Super(code.text(at), code.offset(at))
            }
        }

        private fun isDouble(at: Int): Boolean =
            code.text(at + 1) == ":" && code.offset(at + 1) == code.offset(at) + 1 || code.text(at - 1) == ":" && code.offset(at - 1) == code.offset(at) - 1
    }

    // `impl<T> tea::Brew for Cup<T> { ... }` says what a type implements.
    private fun implementations(code: CodeTokens, out: ArrayList<TypeHeader>) {
        var i = 0
        while (i < code.size) {
            if (code.text(i) != "impl") {
                // An impl can be in a module, `mod a { impl ... }`, so what is in brackets counts too.
                i++
                continue
            }
            var angles = 0
            var last = -1
            var trait = -1
            var at = i + 1
            while (at < code.size && code.text(at) != "{" && code.text(at) != ";" && code.text(at) != "where") {
                if (angles == 0) {
                    if (code.text(at) == "for") trait = last
                    else if (code.isName(at)) last = at
                }
                angles = maxOf(0, angles + code.angles(at))
                at = code.after(at)
            }
            if (trait >= 0 && last > trait) out += TypeHeader(code.text(last), code.offset(last), listOf(TypeHeader.Super(code.text(trait), code.offset(trait))), isDeclaration = false)
            i = maxOf(at, i + 1)
        }
    }

    private val TYPES = setOf(SymbolKind.Class, SymbolKind.Interface, SymbolKind.Object, SymbolKind.Enum)
}
