package dev.kpui.editor.model

/**
 * Turns one line into tokens. What a line hands on to the next (inside a comment, a string) is
 * an int; 0 is the state of the first line.
 */
interface Tokenizer {
    /** Tokenizes [line], which starts in [state], into [out]; returns the state it ends in. */
    fun tokenize(line: CharSequence, state: Int, out: Tokens): Int

    /** The language's keywords, which completion without a server proposes as well. */
    val keywords: Set<String> get() = emptySet()

    /** What starts a comment that runs to the end of the line (`//`), or `null` if the language has none. */
    val lineComment: String? get() = null

    /** What opens and closes a comment inside a line (`/*`, `*/`), or `null` if the language has none. */
    val blockComment: Pair<String, String>? get() = null

    companion object {
        /** The tokenizer for a file named [name]: Kotlin for `.kt` and `.kts`, Java for `.java`, C# for `.cs` and `.csx`, C and C++ for theirs, else plain text. */
        fun forFile(name: String): Tokenizer = when {
            name.endsWith(".kt") || name.endsWith(".kts") -> KotlinTokenizer
            name.endsWith(".java") -> JavaTokenizer
            name.endsWith(".cs") || name.endsWith(".csx") -> CSharpTokenizer
            ImportLanguage.of(name) == ImportLanguage.C || ImportLanguage.of(name) == ImportLanguage.Cpp -> CTokenizer
            else -> PlainTokenizer
        }
    }
}

/** Text without a language: words and the spaces between them. */
object PlainTokenizer : Tokenizer {
    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        var i = 0
        while (i < line.length) {
            val start = i
            val space = line[i] == ' ' || line[i] == '\t'
            while (i < line.length && (line[i] == ' ' || line[i] == '\t') == space) i++
            out.add(start, i, if (space) TokenKind.Whitespace else TokenKind.Identifier)
        }
        return 0
    }
}

/**
 * The tokens of any line of a [Rope], incrementally. A line's tokens depend only on its text
 * and the state the line starts in, so this keeps the start states of the lines it has seen,
 * from the first line on: asking for line 50 000 of a file opened a moment ago tokenizes the
 * lines before it once, after that each line costs only itself. An edit forgets the states
 * from the edited line on ([edited]); they are worked out again when a line after it is asked
 * for, so a change only costs the lines in view.
 */
class Highlighter(rope: Rope, private val tokenizer: Tokenizer) {
    /** The text whose lines are tokenized; setting it keeps nothing. */
    var rope: Rope = rope
        set(value) {
            field = value
            known = 1
        }

    // starts[i] is the state line i starts in, for i < known.
    private var starts = IntArray(1024)
    private var known = 1
    private val scratch = Tokens()

    /** The state line [line] starts in. */
    fun stateAt(line: Int): Int {
        require(line in 0 until rope.lineCount) { "Line $line outside 0..<${rope.lineCount}" }
        while (known <= line) {
            val previous = known - 1
            val end = tokenizer.tokenize(rope.line(previous), starts[previous], scratch)
            if (known == starts.size) starts = starts.copyOf(starts.size * 2)
            starts[known++] = end
        }
        return starts[line]
    }

    /** Tokenizes line [line] into [out] and returns its text. */
    fun tokens(line: Int, out: Tokens): String {
        val text = rope.line(line)
        tokenizer.tokenize(text, stateAt(line), out)
        return text
    }

    /** Tells that [newRope] replaced the text, which changed from line [fromLine] on. */
    fun edited(newRope: Rope, fromLine: Int) {
        val keep = minOf(known, fromLine + 1)
        rope = newRope
        known = maxOf(1, keep)
    }

    /** How many lines' start states are known; tests check that work stays incremental. */
    internal val knownLines: Int get() = known
}
