package dev.kpui.examples.apps.notes.markdown

/**
 * How a note's Markdown is split into a title and a body, and the body into [NoteBlock]s, and
 * written back. A note that starts with a level-one heading has that as its title; a checklist
 * item is a line `- [ ] text` or `- [x] text` (also with `*` or `+`). Everything else is text and
 * stays as it was written: reading a note and writing it back changes nothing.
 */
object NoteText {
    private val item = Regex("^[-*+] \\[([ xX])] ?(.*)$")

    // The picture files the app keeps itself, `pictures/note-1765022400000-1.png`, and no others:
    // no path leads out of the folder, and a file somebody else put there is never the app's.
    private const val OWN_PICTURE = "pictures/note-\\d+(?:-\\d+)?\\.[a-z0-9]{1,5}"
    private val ownPicture = Regex(OWN_PICTURE)
    private val picture = Regex("!\\[([^]\\n]*)]\\(($OWN_PICTURE)\\)")

    /** Whether [source], what a picture in a note names, is a file the app put there. */
    fun isOwnPicture(source: String): Boolean = ownPicture.matches(source)

    /** The picture [line] is when it holds one the app keeps and nothing else, or `null`. */
    fun pictureOf(line: String): NotePicture? {
        if (!line.startsWith("![")) return null
        val match = picture.matchEntire(line) ?: return null
        return NotePicture(match.groupValues[1], match.groupValues[2])
    }

    /** The files of the pictures in [text] that the app keeps, each once. */
    fun pictures(text: String): Set<String> = picture.findAll(text).mapTo(LinkedHashSet()) { it.groupValues[2] }

    /** [text] with every picture the app keeps written as [replace] says. */
    fun replacePictures(text: String, replace: (NotePicture) -> String): String =
        picture.replace(text) { replace(NotePicture(it.groupValues[1], it.groupValues[2])) }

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
     * and writing it back changes nothing), each table, each picture the app keeps ([pictureOf])
     * and each checklist item on its own. A table becomes a block of its own so that the editor
     * shows it as a grid of cells, and a picture so that it shows it.
     */
    fun blocks(body: String, ids: () -> Int): List<NoteBlock> {
        val out = ArrayList<NoteBlock>()
        val text = ArrayList<String>()
        fun endText() {
            if (text.isNotEmpty()) out += NoteBlock(ids(), text.joinToString("\n"))
            text.clear()
        }
        val lines = body.split('\n')
        // The marks that opened the code the line is in: there a picture is code.
        var fence: String? = null
        var i = 0
        while (i < lines.size) {
            val mark = lines[i].trimStart().take(3).takeIf { it == "```" || it == "~~~" }
            if (mark != null) {
                if (fence == null) fence = mark else if (fence == mark) fence = null
            }
            if (fence == null && pictureOf(lines[i]) != null) {
                endText()
                out += NoteBlock(ids(), lines[i])
                i++
                continue
            }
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
                out += NoteBlock(ids(), item.second, item = true, checked = item.first, bullet = lines[i][0])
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
            out.append(if (block.item) "${block.bullet} [${if (block.checked) "x" else " "}] ${block.text}" else block.text)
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
            if (isFenceOrRule(trimmed)) continue
            val picture = pictureOf(trimmed)
            if (picture != null) {
                out += PreviewLine(picture.description)
                continue
            }
            val shown = Markdown.plain(
                trimmed.substring(leadingMarks(trimmed)).replace(calloutMark, "").trim().trim('|').replace(" | ", "  ·  "),
            )
            if (shown.isNotBlank()) out += PreviewLine(shown)
        }
        return out
    }

    // Where [line]'s text begins, after the marks of headings, quotes and bullets before it:
    // one to six `#` and space, a `>` and maybe a space, a bullet and space, as often as they come.
    // By hand, as the lines in [Markdown] and for their reason.
    private fun leadingMarks(line: String): Int {
        var at = 0
        while (at < line.length) {
            var next = at
            when (line[at]) {
                '#' -> {
                    while (next < line.length && next - at < 6 && line[next] == '#') next++
                    val spaces = next
                    while (next < line.length && Markdown.isSpace(line[next])) next++
                    if (next == spaces) return at
                }
                '>' -> {
                    next++
                    if (next < line.length && Markdown.isSpace(line[next])) next++
                }
                '-', '*', '+' -> {
                    next++
                    val spaces = next
                    while (next < line.length && Markdown.isSpace(line[next])) next++
                    if (next == spaces) return at
                }
                else -> return at
            }
            at = next
        }
        return at
    }

    private val calloutMark = Regex("^\\[!\\w+]\\s*")

    // A line that shows nothing of its own in a preview: a fence, a rule (three marks or more,
    // of any of the three), or the line of dashes, colons and pipes under a table's header.
    private fun isFenceOrRule(line: String): Boolean {
        // A fence's line is one line: the pattern this was took none with a break in it.
        if (line.startsWith("```") || line.startsWith("~~~")) return line.none { it in "\r\n\u0085\u2028\u2029" }
        if (line.isEmpty()) return false
        val marks = line.count { it == '-' || it == '*' || it == '_' }
        if (line[0] in "-*_" && marks >= 3 && line.all { it in "-*_" || Markdown.isSpace(it) }) return true
        return '-' in line && line.all { it == '-' || it == ':' || it == '|' || Markdown.isSpace(it) }
    }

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


    // A Markdown list entry's marker at a line's start: its indent, then a bullet or a number
    // with its `.` or `)`, an optional tick, and the space after them.
    private val listEntry = Regex("^([ \\t]*)(?:([-*+])|(\\d{1,9})([.)]))( \\[[ xX]])? ")

    /**
     * The edit for Enter in a run of [text] whose selection runs from [start] to [end] (the
     * same offset for a caret). When the line the selection starts on is a list entry and the
     * selection starts after the entry's marker, the break goes on with the next entry's marker:
     * a bullet repeats, a number counts on, a tick starts unticked, the indent stays. Enter
     * with the caret on an entry that holds nothing yet leaves the list instead: the marker goes
     * and no break is made. `null` when the line is no list entry, or the selection starts at or
     * inside its marker, as at the line's start: the field then breaks the line plainly.
     */
    fun listEnter(text: String, start: Int, end: Int): ListEdit? {
        val from = start.coerceIn(0, text.length)
        val to = end.coerceIn(from, text.length)
        val lineStart = text.lastIndexOf('\n', from - 1) + 1
        val lineEnd = text.indexOf('\n', from).let { if (it < 0) text.length else it }
        val line = text.substring(lineStart, lineEnd)
        // "- - -" is a rule, not a list: three or more of one mark, maybe with spaces between them.
        if (Markdown.isRule(line, blanksOnly = true)) return null
        val entry = listEntry.find(line) ?: return null
        val markerEnd = lineStart + entry.value.length
        if (from < markerEnd) return null
        if (from == to && text.substring(markerEnd, lineEnd).isBlank()) return ListEdit(lineStart, lineEnd, "")
        val (indent, bullet, number, delimiter, tick) = entry.destructured
        val head = if (bullet.isEmpty()) "${number.toLong() + 1}$delimiter" else bullet
        val marker = if (tick.isEmpty()) head else "$head [ ]"
        return ListEdit(from, to, "\n$indent$marker ")
    }
}

/**
 * The edit [NoteText.listEnter] makes for Enter in a run of text: the text from [start] to
 * [end] is replaced with [replacement], and the caret goes after it.
 */
data class ListEdit(val start: Int, val end: Int, val replacement: String)

/**
 * A piece of a note in the editor: a run of text, or one checklist [item], written with its
 * [bullet] (`-`, `*` or `+`, as the note had it). [id] tells the editor's fields apart while
 * blocks come and go; it is not saved.
 */
data class NoteBlock(val id: Int, val text: String, val item: Boolean = false, val checked: Boolean = false, val bullet: Char = '-')

/** A picture in a note, `![alt](source)`, whose file the app keeps at [source] in the notes' folder. */
data class NotePicture(val alt: String, val source: String) {
    /** What to say where the picture cannot be shown. */
    val description: String get() = alt.ifBlank { "Picture" }
}

/** One line of a note's preview in the list. */
data class PreviewLine(val text: String, val item: Boolean = false, val checked: Boolean = false)
