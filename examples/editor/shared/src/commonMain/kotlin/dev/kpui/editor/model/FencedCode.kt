package dev.kpui.editor.model

import dev.kpui.editor.model.language.DescribedTokenizer
import dev.kpui.editor.model.language.DiffTokenizer
import dev.kpui.editor.model.language.Languages
import dev.kpui.editor.model.language.MakeTokenizer
import dev.kpui.editor.model.language.TexTokenizer

/**
 * What a line of a Markdown or AsciiDoc text hands on within a block of code: the code's
 * language, and the state that language's own line ended in.
 *
 * It has 30 bits: 25 of the inner state, with its sign, and 5 of the language, where 0 is none.
 * A language that is only described has the last of those numbers, shares it with the others of
 * its kind and says which one it is in the upper 7 of the 25, for its own states are smaller.
 */
internal object FencedCode {
    private const val BITS = 25
    private const val LANGUAGE = 31
    private const val DESCRIBED = 31
    private const val DESCRIBED_BITS = 18
    private const val MOST_DESCRIBED = 1 shl (BITS - DESCRIBED_BITS)

    // An order that changes changes nothing: states are not kept in files.
    private val languages: List<Tokenizer> by lazy {
        listOf(
            PlainTokenizer, KotlinTokenizer, JavaTokenizer, CSharpTokenizer, CTokenizer, ScriptTokenizer.JavaScript, ScriptTokenizer.TypeScript,
            ScriptTokenizer.TypeScriptTags, PythonTokenizer, RustTokenizer, GoTokenizer, ShellTokenizer.Posix, ShellTokenizer.Fish, SqlTokenizer, JsonTokenizer, YamlTokenizer,
            ConfigTokenizer.Toml, ConfigTokenizer.Properties, ConfigTokenizer.Ini, ConfigTokenizer.Lines, DockerTokenizer, MarkupTokenizer.Xml,
            MarkupTokenizer.Html, StyleTokenizer.Css, StyleTokenizer.Scss, MakeTokenizer, DiffTokenizer, TexTokenizer,
        )
    }

    // The user's own languages come and go; a text is read anew when they do.
    private val described: List<DescribedTokenizer> get() = Languages.numbered

    /** A small number, from 1 on, for the language [tokenizer] reads; 1 for one that has none. */
    fun numberOf(tokenizer: Tokenizer): Int {
        val index = if (tokenizer is DescribedTokenizer) described.indexOf(tokenizer) else -1
        // One for which no number is left is not coloured between fences.
        return if (index in 0 until MOST_DESCRIBED) (index shl 5) or DESCRIBED else languages.indexOf(tokenizer).coerceAtLeast(0) + 1
    }

    /** The state in which code in the language of [number] begins. */
    fun begin(number: Int): Int = ((number and LANGUAGE) shl BITS) or ((number ushr 5) shl DESCRIBED_BITS)

    /** Whether [state] is one within a block of code. */
    fun isIn(state: Int): Boolean = numberIn(state) != 0

    /** The language of the code. */
    fun languageOf(state: Int): Tokenizer {
        val number = numberIn(state)
        // A state from before the user's languages changed may name one that is gone.
        return if (number == DESCRIBED) described.getOrElse((state ushr DESCRIBED_BITS) and (MOST_DESCRIBED - 1)) { PlainTokenizer } else languages[number - 1]
    }

    /** The state of that language, with its sign: some count below zero. */
    fun innerOf(state: Int): Int = (32 - bitsIn(state)).let { if (numberIn(state) == DESCRIBED) (state shl it) ushr it else (state shl it) shr it }

    /** [state] after a line that the code's language ended in [inner]. */
    fun with(state: Int, inner: Int): Int {
        val mask = (1 shl bitsIn(state)) - 1
        return state and mask.inv() or (inner and mask)
    }

    private fun numberIn(state: Int): Int = (state ushr BITS) and LANGUAGE

    private fun bitsIn(state: Int): Int = if (numberIn(state) == DESCRIBED) DESCRIBED_BITS else BITS
}
