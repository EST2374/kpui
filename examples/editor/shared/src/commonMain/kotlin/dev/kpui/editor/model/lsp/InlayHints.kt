package dev.kpui.editor.model.lsp

import dev.kpui.editor.model.Edit
import dev.kpui.editor.model.Rope

/**
 * What a language server adds to the code for the reader, shown between the characters without
 * being a part of the text: the names of parameters before the values given for them, and the
 * types that the code leaves out.
 *
 * Kept by offset, in the order of the text. Edits made before the server's next answer move the
 * hints with the text ([shifted]).
 */
class InlayHints private constructor(private val offsets: IntArray, private val labels: Array<String>, private val leading: BooleanArray) {
    val count: Int get() = offsets.size

    /** The first hint at [offset] or after it; [count] when there is none. */
    fun indexFrom(offset: Int): Int {
        var low = 0
        var high = offsets.size
        while (low < high) {
            val middle = (low + high) / 2
            if (offsets[middle] < offset) low = middle + 1 else high = middle
        }
        return low
    }

    /** Where hint [index] stands: before the character at this offset. */
    fun offset(index: Int): Int = offsets[index]

    /** What hint [index] says. */
    fun label(index: Int): String = labels[index]

    /**
     * Whether hint [index] belongs to what comes after it, as a parameter's name does: what is
     * typed there goes behind it. A type belongs to the name before it.
     */
    fun isLeading(index: Int): Boolean = leading[index]

    /** These hints after [edits] (in the offsets of the text before, in the order of the text), without those an edit went over. */
    fun shifted(edits: List<Edit>): InlayHints {
        if (count == 0 || edits.isEmpty()) return this
        val moved = IntArray(count)
        val kept = BooleanArray(count) { true }
        var edit = 0
        var by = 0
        for (i in 0 until count) {
            val at = offsets[i]
            // What is typed at a leading hint comes after it, so that edit does not move it.
            while (edit < edits.size && edits[edit].let { it.end < at || it.end == at && !(leading[i] && it.start == it.end) }) {
                by += edits[edit].text.length - (edits[edit].end - edits[edit].start)
                edit++
            }
            if (edit < edits.size && edits[edit].start < at) kept[i] = false
            moved[i] = at + by
        }
        val left = (0 until count).filter { kept[it] }
        return InlayHints(IntArray(left.size) { moved[left[it]] }, Array(left.size) { labels[left[it]] }, BooleanArray(left.size) { leading[left[it]] })
    }

    /** The hints of the lines, as `offset:label`, for tests. */
    override fun toString(): String = (0 until count).joinToString(prefix = "[", postfix = "]") { "${offsets[it]}:${labels[it]}" }

    companion object {
        private const val TYPE = 1
        private const val PARAMETER = 2

        // A type can go on for lines; what it begins with says enough.
        private const val LONGEST = 40

        /** No hints. */
        val Empty = InlayHints(IntArray(0), emptyArray(), BooleanArray(0))

        /**
         * Reads what the server answers for the text [rope]. A parameter's name stays only before
         * a value that does not say what it is, `true` or `10`, as in IntelliJ: before a variable
         * it would mostly say the same again.
         */
        fun from(json: Any?, rope: Rope): InlayHints {
            class Found(val offset: Int, val label: String, val leading: Boolean)

            val found = json.asList()?.mapNotNull { hint ->
                val at = LspPosition.from(hint["position"]) ?: return@mapNotNull null
                if (at.line >= rope.lineCount) return@mapNotNull null
                val label = (hint["label"].asString() ?: hint["label"].asList()?.joinToString("") { it["value"].asString() ?: "" })?.trim()
                if (label.isNullOrEmpty()) return@mapNotNull null
                val offset = rope.offsetOf(at)
                val isParameter = hint["kind"].asInt() == PARAMETER
                if (isParameter && !isLiteral(rope, offset)) return@mapNotNull null
                val short = if (label.length > LONGEST) label.take(LONGEST - 1) + "…" else label
                Found(offset, short.replace('\n', ' '), isParameter || hint["kind"].asInt() != TYPE && hint["paddingRight"].asBoolean() == true)
            }?.sortedBy { it.offset } ?: return Empty
            if (found.isEmpty()) return Empty
            return InlayHints(IntArray(found.size) { found[it].offset }, Array(found.size) { found[it].label }, BooleanArray(found.size) { found[it].leading })
        }

        // Where a literal begins: a number, a text with the letters that some languages put before
        // one (`f"..."`, `$@"..."`, `r#"..."`), or a word like `true`.
        private val LITERAL = Regex("[-+.]?\\d|[$@&]{0,2}[A-Za-z]{0,2}#{0,2}[\"'`]|(?:true|false|null|nil|nullptr|undefined|None|True|False|NULL)\\b")

        private fun isLiteral(rope: Rope, offset: Int): Boolean {
            val end = minOf(rope.lineEnd(rope.lineOf(offset)), offset + 12)
            return LITERAL.matchAt(rope.substring(offset, end), 0) != null
        }
    }
}
