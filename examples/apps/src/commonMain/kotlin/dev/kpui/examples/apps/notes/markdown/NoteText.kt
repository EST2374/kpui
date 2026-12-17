package dev.kpui.examples.apps.notes.markdown

/**
 * How a note's Markdown is split into a title and a body, and the body into [NoteBlock]s, and
 * written back. A note that starts with a level-one heading has that as its title; a checklist
 * item is a line `- [ ] text` or `- [x] text` (also with `*` or `+`). Everything else is text and
 * stays as it was written: reading a note and writing it back changes nothing.
 */
object NoteText {
    private val item = Regex("^[-*+] \\[([ xX])] ?(.*)$")

    /** The title and the body of [text]. */
    fun split(text: String): Pair<String, String> {
        if (!text.startsWith("# ")) return "" to text
        val end = text.indexOf('\n')
        if (end < 0) return text.substring(2).trim() to ""
        // One empty line after the title belongs to it.
        val rest = text.substring(end + 1)
        return text.substring(2, end).trim() to (if (rest.startsWith("\n")) rest.substring(1) else rest)
    }

    /** [title] and [body] as one Markdown text. */
    fun join(title: String, body: String): String {
        val heading = title.replace('\n', ' ').trim()
        return when {
            heading.isEmpty() -> body
            body.isEmpty() -> "# $heading\n"
            else -> "# $heading\n\n$body"
        }
    }

    /** The checklist item [line] is, or `null` when it is text. */
    fun itemOf(line: String): Pair<Boolean, String>? {
        val match = item.find(line) ?: return null
        return (match.groupValues[1] != " ") to match.groupValues[2]
    }

    /**
     * [body] as blocks: runs of text lines (their empty lines among them, so that reading a note
     * and writing it back changes nothing), each table, and each checklist item on its own. A
     * table becomes a block of its own so that the editor shows it as a grid of cells.
     */
    fun blocks(body: String, ids: () -> Int): List<NoteBlock> {
        val out = ArrayList<NoteBlock>()
        val text = ArrayList<String>()
        fun endText() {
            if (text.isNotEmpty()) out += NoteBlock(ids(), text.joinToString("\n"))
            text.clear()
        }
        val lines = body.split('\n')
        var i = 0
        while (i < lines.size) {
            val table = Markdown.tableAt(lines, i)
            if (table != null) {
                endText()
                out += NoteBlock(ids(), lines.subList(i, table.second).joinToString("\n"))
                i = table.second
                continue
            }
            val item = itemOf(lines[i])
            if (item == null) {
                text += lines[i]
            } else {
                endText()
                out += NoteBlock(ids(), item.second, item = true, checked = item.first)
            }
            i++
        }
        endText()
        return out
    }

    /**
     * [blocks] written as Markdown, each on its own lines. A table is followed by an empty line
     * where what comes next starts with a `|`: read again, the table would take that line as
     * one of its rows (a table inserted after a table would join it).
     */
    fun write(blocks: List<NoteBlock>): String {
        val out = StringBuilder()
        for (i in blocks.indices) {
            val block = blocks[i]
            if (i > 0) {
                out.append('\n')
                val before = blocks[i - 1]
                if (!before.item && Markdown.tableOf(before.text) != null && !block.item &&
                    block.text.substringBefore('\n').contains('|')
                ) out.append('\n')
            }
            out.append(if (block.item) "- [${if (block.checked) "x" else " "}] ${block.text}" else block.text)
        }
        return out.toString()
    }

    /**
     * The first lines of [body] for a note's card in the list, at most [count] of them, without
     * the empty ones: text as it is, checklist items with whether they are done.
     */
    fun preview(body: String, count: Int): List<PreviewLine> {
        val out = ArrayList<PreviewLine>(count)
        for (line in body.split('\n')) {
            if (out.size == count) break
            if (line.isBlank()) continue
            val item = itemOf(line)
            if (item != null) {
                out += PreviewLine(Markdown.plain(item.second), item = true, checked = item.first)
                continue
            }
            // A card shows what the note reads, not its Markdown: no marks, no table rules, and
            // a callout's card by its text, not by its marker.
            val trimmed = line.trim()
            if (fenceOrRule.matches(trimmed)) continue
            val shown = Markdown.plain(
                trimmed.replace(leadingMarks, "").replace(calloutMark, "").trim().trim('|').replace(" | ", "  ·  "),
            )
            if (shown.isNotBlank()) out += PreviewLine(shown)
        }
        return out
    }

    private val leadingMarks = Regex("^(#{1,6}\\s+|>\\s?|[-*+]\\s+)+")
    private val calloutMark = Regex("^\\[!\\w+]\\s*")
    private val fenceOrRule = Regex("^(```.*|~~~.*|([-*_]\\s*){3,}|\\|?[\\s:|-]*-[\\s:|-]*)$")

    /** How many of the checklist items in [body] are done, and how many there are. */
    fun progress(body: String): Pair<Int, Int> {
        var done = 0
        var all = 0
        for (line in body.split('\n')) {
            val item = itemOf(line) ?: continue
            all++
            if (item.first) done++
        }
        return done to all
    }
}

/**
 * A piece of a note in the editor: a run of text, or one checklist [item]. [id] tells the
 * editor's fields apart while blocks come and go; it is not saved.
 */
data class NoteBlock(val id: Int, val text: String, val item: Boolean = false, val checked: Boolean = false)

/** One line of a note's preview in the list. */
data class PreviewLine(val text: String, val item: Boolean = false, val checked: Boolean = false)
