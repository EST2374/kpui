package dev.kpui.editor.model

/** What a stretch of a line is, which decides its colour. */
enum class TokenKind {
    /** Spaces and tabs. */
    Whitespace,
    Keyword,
    Identifier,

    /** An identifier that starts with a capital letter, by Kotlin's naming conventions a type. */
    Type,

    /** An identifier directly followed by `(`, a call or a declaration. */
    Function,
    Number,
    String,

    /** `$name` or `${...}` inside a string, and escapes such as `\n`. */
    Template,
    Comment,
    Annotation,
    Operator,
    Punctuation,

    /** A property or a constant of an enum; only a language server tells these apart (semantic tokens). */
    Property,

    /** A function's parameter, from a language server like [Property]. */
    Parameter,
}

/**
 * The tokens of one line, as the tokenizer wrote them: [count] tokens, each a range of the
 * line's characters and a [TokenKind]. Kept in one int array and reused from line to line, so
 * tokenizing the lines of a scrolled page allocates nothing.
 */
class Tokens {
    private var data = IntArray(3 * 32)

    /** Number of tokens. */
    var count: Int = 0
        private set

    /** Where token [index] starts in its line. */
    fun start(index: Int): Int = data[3 * index]

    /** Where token [index] ends in its line, exclusive. */
    fun end(index: Int): Int = data[3 * index + 1]

    /** What token [index] is. */
    fun kind(index: Int): TokenKind = KINDS[data[3 * index + 2]]

    /** Forgets every token. */
    fun clear() {
        count = 0
    }

    /**
     * Adds a token. One of the same kind that directly continues the last is merged into it
     * (`()` is one token): what draws the tokens needs fewer pieces that way.
     */
    fun add(start: Int, end: Int, kind: TokenKind) {
        if (end <= start) return
        if (count > 0 && data[3 * count - 1] == kind.ordinal && data[3 * count - 2] == start) {
            data[3 * count - 2] = end
            return
        }
        if (3 * count + 3 > data.size) data = data.copyOf(data.size * 2)
        data[3 * count] = start
        data[3 * count + 1] = end
        data[3 * count + 2] = kind.ordinal
        count++
    }

    override fun toString(): String =
        (0 until count).joinToString(prefix = "[", postfix = "]") { "${kind(it)}@${start(it)}..${end(it)}" }

    private companion object {
        val KINDS = TokenKind.entries.toTypedArray()
    }
}
