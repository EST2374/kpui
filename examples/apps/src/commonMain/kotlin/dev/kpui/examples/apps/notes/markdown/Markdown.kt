package dev.kpui.examples.apps.notes.markdown

/**
 * A piece of a note's Markdown as the reading view and the presentation show it. [line] is the
 * index of the block's first line in the text it was read from, so that a tap on a checklist
 * item can tick that line in the file.
 */
sealed interface MdBlock {
    /** Where the block starts in the text, as a line index. */
    val line: Int

    /** `# text` to `###### text`. */
    data class Heading(override val line: Int, val level: Int, val text: String) : MdBlock

    /**
     * Lines of text, kept as they were broken: a note is written on a phone, line by line, and
     * joining its lines as Markdown does would run them together.
     */
    data class Paragraph(override val line: Int, val lines: List<String>) : MdBlock

    /**
     * An item of a list: `- text` ([number] `null`), `1. text`, or a checklist item `- [ ] text`
     * ([checked] not `null`). [depth] counts the indent in steps of two spaces or a tab.
     */
    data class Item(
        override val line: Int,
        val depth: Int,
        val text: String,
        val number: String? = null,
        val checked: Boolean? = null,
    ) : MdBlock

    /** `> text`: its lines, read as Markdown of their own. */
    data class Quote(override val line: Int, val blocks: List<MdBlock>) : MdBlock

    /**
     * A callout, `> [!NOTE] text`: a quote that opens with one of [MdCallout]'s markers, shown as
     * a card of its own. [title] is what the marker's line holds after the marker, empty when it
     * holds nothing and the card takes the kind's name; [blocks] is the rest of the quote, read as
     * Markdown of its own.
     */
    data class Callout(override val line: Int, val kind: MdCallout, val title: String, val blocks: List<MdBlock>) : MdBlock

    /** A fenced code block (```` ``` ````), shown as written; [language] is what follows the fence. */
    data class Code(override val line: Int, val language: String, val text: String) : MdBlock

    /** `---`, `***` or `___` on a line of its own. */
    data class Rule(override val line: Int) : MdBlock

    /** A table of [header] and [rows], each cell in its column's [align]. */
    data class Table(override val line: Int, val header: List<String>, val align: List<MdAlign>, val rows: List<List<String>>) : MdBlock

    /** `![alt](source)` on a line of its own. */
    data class Image(override val line: Int, val alt: String, val source: String) : MdBlock
}

/** How a table's column is aligned (`:--`, `:-:`, `--:`). */
enum class MdAlign { Start, Center, End }

/**
 * The kinds of callout (`> [!NOTE]`, GitHub's alerts), with the name a card shows when its
 * marker's line has no title of its own.
 */
enum class MdCallout { Note, Tip, Important, Warning, Caution }

/**
 * A run of inline text with one look: [bold] (`**`), [italic] (`*` or `_`), [code] (`` ` ``),
 * [strike] (`~~`), [highlight] (`==`, shown as a wash behind the words), and [link], the address
 * it opens (`[text](url)`, `<url>`, or a bare `https://` address).
 */
data class MdSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
    val strike: Boolean = false,
    val highlight: Boolean = false,
    val link: String? = null,
) {
    /** Whether it looks like plain text. */
    val plain: Boolean get() = !bold && !italic && !code && !strike && !highlight && link == null
}

/**
 * The part of Markdown that notes use (CommonMark's blocks and GitHub's tables, strikethrough and
 * task lists), read leniently: whatever is not understood stays text. The note's file is never
 * changed by reading it; [toggleItem] is the one edit made from the reading view.
 */
object Markdown {
    private val heading = Regex("^ {0,3}(#{1,6})\\s+(.*?)\\s*#*\\s*$")
    private val bullet = Regex("^(\\s*)[-*+]\\s+(.*)$")
    private val ordered = Regex("^(\\s*)(\\d{1,9})[.)]\\s+(.*)$")
    private val task = Regex("^\\[([ xX])]\\s?(.*)$")
    private val fence = Regex("^ {0,3}(```+|~~~+)\\s*(\\S*).*$")
    private val image = Regex("^\\s*!\\[([^]]*)]\\(([^)\\s]+)(?:\\s+\"[^\"]*\")?\\)\\s*$")
    private val callout = Regex("^\\s*\\[!\\s*([A-Za-z]+)\\s*]\\s*(.*)$")

    /** Quotes in each other that are shown as quotes; mail that was answered back and forth has a dozen. */
    private const val MAX_QUOTES = 32

    /** Marks in each other (bold in a link in a highlight) that are read as marks. */
    private const val MAX_MARKS = 32

    // The lines below are told by hand and not by patterns: a pattern that repeats a group goes
    // one call deeper with every repeat, and one with two runs of spaces side by side tries
    // every way to share them out. A line of five thousand dashes ended the app, and a line of
    // thirty thousand spaces under a table's header held it up for nine seconds.

    /** What a pattern's `\s` is. */
    internal fun isSpace(c: Char): Boolean = c == ' ' || c in '\t'..'\r'

    /**
     * Whether [line] is a thematic break: at most three spaces, then three or more of one of
     * `-`, `*` and `_` with nothing but space between and after them; only blanks count as
     * that space where [blanksOnly].
     */
    internal fun isRule(line: String, blanksOnly: Boolean = false): Boolean {
        var i = 0
        while (i < 3 && i < line.length && line[i] == ' ') i++
        val mark = line.getOrNull(i) ?: return false
        if (mark != '-' && mark != '*' && mark != '_') return false
        var marks = 0
        while (i < line.length) {
            val c = line[i++]
            if (c == mark) marks++ else if (if (blanksOnly) c != ' ' else !isSpace(c)) return false
        }
        return marks >= 3
    }

    /** Whether [line] is the line under a table's header: cells of dashes, each with a colon at either end or none. */
    private fun isTableDivider(line: String): Boolean {
        var i = 0
        fun spaces() { while (i < line.length && isSpace(line[i])) i++ }
        fun cell(): Boolean {
            spaces()
            if (i < line.length && line[i] == ':') i++
            val dashes = i
            while (i < line.length && line[i] == '-') i++
            if (i == dashes) return false
            if (i < line.length && line[i] == ':') i++
            spaces()
            return true
        }
        spaces()
        if (i < line.length && line[i] == '|') i++
        if (!cell()) return false
        while (i < line.length && line[i] == '|') {
            i++
            // The pipe that closes the line has only space after it.
            val closing = i
            spaces()
            if (i == line.length) return true
            i = closing
            if (!cell()) return false
        }
        return i == line.length
    }

    /** [text] as blocks. */
    fun parse(text: String): List<MdBlock> = parseLines(text.split('\n'), 0, 0)

    private fun parseLines(lines: List<String>, offset: Int, depth: Int): List<MdBlock> {
        val out = ArrayList<MdBlock>()
        var i = 0
        val para = ArrayList<String>()
        var paraStart = 0
        fun endPara() {
            if (para.isNotEmpty()) out += MdBlock.Paragraph(offset + paraStart, para.toList())
            para.clear()
        }
        while (i < lines.size) {
            val line = lines[i]
            val at = offset + i
            if (line.isBlank()) {
                endPara()
                i++
                continue
            }
            val fenced = fence.find(line)
            if (fenced != null) {
                endPara()
                val marker = fenced.groupValues[1]
                val body = ArrayList<String>()
                var j = i + 1
                while (j < lines.size && !lines[j].trimStart().startsWith(marker)) body += lines[j++]
                out += MdBlock.Code(at, fenced.groupValues[2], body.joinToString("\n"))
                i = j + 1
                continue
            }
            // A line of dashes under text would be a heading in CommonMark; in a note it is a rule.
            if (isRule(line)) {
                endPara()
                out += MdBlock.Rule(at)
                i++
                continue
            }
            val head = heading.find(line)
            if (head != null) {
                endPara()
                out += MdBlock.Heading(at, head.groupValues[1].length, head.groupValues[2])
                i++
                continue
            }
            // A quote in a quote is read by this function again: beyond [MAX_QUOTES] the marks stay text.
            if (depth < MAX_QUOTES && line.trimStart().startsWith(">")) {
                endPara()
                val quoted = ArrayList<String>()
                var j = i
                while (j < lines.size && lines[j].trimStart().startsWith(">")) {
                    quoted += lines[j].trimStart().removePrefix(">").removePrefix(" ")
                    j++
                }
                // A quote that opens with a callout's marker is one; an unknown kind stays a quote.
                val marked = quoted.firstOrNull()?.let { callout.find(it) }
                val kind = marked?.groupValues?.get(1)?.let { name -> MdCallout.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } }
                out += if (kind == null) MdBlock.Quote(at, parseLines(quoted, at, depth + 1))
                // The marker has a line of its own: what follows starts on the next.
                else MdBlock.Callout(at, kind, marked!!.groupValues[2].trim(), parseLines(quoted.drop(1), at + 1, depth + 1))
                i = j
                continue
            }
            val picture = image.find(line)
            if (picture != null) {
                endPara()
                out += MdBlock.Image(at, picture.groupValues[1], picture.groupValues[2])
                i++
                continue
            }
            val table = tableAt(lines, i)
            if (table != null) {
                endPara()
                out += table.first
                i = table.second
                continue
            }
            val item = itemOf(line, at)
            if (item != null) {
                endPara()
                out += item
                i++
                continue
            }
            if (para.isEmpty()) paraStart = i
            para += line.trimEnd()
            i++
        }
        endPara()
        return out
    }

    private fun itemOf(line: String, at: Int): MdBlock.Item? {
        bullet.find(line)?.let { match ->
            val depth = depthOf(match.groupValues[1])
            val rest = match.groupValues[2]
            val t = task.find(rest)
            return if (t != null) MdBlock.Item(at, depth, t.groupValues[2], checked = t.groupValues[1] != " ")
            else MdBlock.Item(at, depth, rest)
        }
        ordered.find(line)?.let { match ->
            return MdBlock.Item(at, depthOf(match.groupValues[1]), match.groupValues[3], number = match.groupValues[2])
        }
        return null
    }

    private fun depthOf(indent: String): Int {
        var spaces = 0
        for (c in indent) spaces += if (c == '\t') 4 else 1
        return (spaces / 2).coerceAtMost(6)
    }

    private fun alignOf(cell: String): MdAlign {
        val c = cell.trim()
        return when {
            c.startsWith(":") && c.endsWith(":") -> MdAlign.Center
            c.endsWith(":") -> MdAlign.End
            else -> MdAlign.Start
        }
    }

    private fun cells(line: String): List<String> {
        var s = line.trim()
        if (s.startsWith("|")) s = s.substring(1)
        if (s.endsWith("|") && !s.endsWith("\\|")) s = s.dropLast(1)
        val out = ArrayList<String>()
        val cell = StringBuilder()
        var k = 0
        while (k < s.length) {
            val c = s[k]
            if (c == '\\' && k + 1 < s.length && s[k + 1] == '|') {
                cell.append('|')
                k += 2
                continue
            }
            if (c == '|') {
                out += cell.toString().trim()
                cell.clear()
            } else {
                cell.append(c)
            }
            k++
        }
        out += cell.toString().trim()
        return out
    }

    /**
     * [text] with the checklist item on [line] ticked or unticked, also one in a quote or a
     * callout (`> - [ ] text`); any other line is returned as it was, and so is the text when
     * [line] holds no item.
     */
    fun toggleItem(text: String, line: Int): String {
        val lines = text.split('\n').toMutableList()
        val target = lines.getOrNull(line) ?: return text
        // The marks of quotes and the space around them, a bullet, space, and the box.
        var at = 0
        while (at < target.length && (target[at] == '>' || isSpace(target[at]))) at++
        if (at >= target.length || target[at] !in "-*+") return text
        at++
        val spaces = at
        while (at < target.length && isSpace(target[at])) at++
        if (at == spaces || at + 2 >= target.length || target[at] != '[' || target[at + 1] !in " xX" || target[at + 2] != ']') return text
        val mark = if (target[at + 1] == ' ') "x" else " "
        lines[line] = target.substring(0, at + 1) + mark + target.substring(at + 2)
        return lines.joinToString("\n")
    }

    // -----------------------------------------------------------------------------------------
    // Tables
    // -----------------------------------------------------------------------------------------

    /**
     * The table that begins on [start] of [lines], with the index of the first line after it, or
     * `null` when none begins there: a header, a divider under it with as many columns, then the
     * rows, each padded to the header's width. [NoteText.blocks] uses it to cut a note's tables
     * into blocks of their own, so the editor shows them as grids.
     */
    fun tableAt(lines: List<String>, start: Int): Pair<MdBlock.Table, Int>? {
        val header = lines.getOrNull(start) ?: return null
        val divider = lines.getOrNull(start + 1) ?: return null
        if ('|' !in header || !isTableDivider(divider) || '|' !in divider + header) return null
        val align = cells(divider).map { alignOf(it) }
        val columns = cells(header)
        if (columns.size != align.size) return null
        val rows = ArrayList<List<String>>()
        var j = start + 2
        while (j < lines.size && lines[j].isNotBlank() && '|' in lines[j]) {
            val row = cells(lines[j])
            rows += List(columns.size) { row.getOrElse(it) { "" } }
            j++
        }
        return MdBlock.Table(start, columns, align, rows) to j
    }

    /**
     * The table the whole [text] is, or `null` when text before or after it keeps it from being
     * one: this is what makes the editor show a block as a grid of cells rather than as text.
     */
    fun tableOf(text: String): MdBlock.Table? {
        val lines = text.split('\n')
        val table = tableAt(lines, 0) ?: return null
        return table.first.takeIf { table.second == lines.size }
    }

    /**
     * A table written back as its lines: [header] over the divider of [align] over [rows], each
     * cell's pipe kept out of the shape with a backslash.
     */
    fun writeTable(header: List<String>, align: List<MdAlign>, rows: List<List<String>>): String {
        fun line(cells: List<String>) =
            "| " + cells.joinToString(" | ") { it.replace("|", "\\|").replace("\n", " ") } + " |"
        val divider = "| " + align.joinToString(" | ") {
            when (it) {
                MdAlign.Center -> ":-:"
                MdAlign.End -> "--:"
                MdAlign.Start -> "---"
            }
        } + " |"
        return (listOf(line(header), divider) + rows.map { line(it) }).joinToString("\n")
    }

    // -----------------------------------------------------------------------------------------
    // Inline
    // -----------------------------------------------------------------------------------------

    /** The inline Markdown of [text] as spans of one look each. */
    fun inline(text: String): List<MdSpan> {
        val out = ArrayList<MdSpan>()
        inlineInto(text, MdSpan(""), out, 0)
        return merge(out)
    }

    /** [text] without its Markdown: what a reader sees, for a card's preview and the search. */
    fun plain(text: String): String = inline(text).joinToString("") { it.text }

    // What stands between two marks is read by this function again: [depth] counts how often,
    // and beyond [MAX_MARKS] marks stay text (thirty thousand tildes are fifteen thousand pairs).
    private fun inlineInto(text: String, look: MdSpan, out: MutableList<MdSpan>, depth: Int) {
        val plain = StringBuilder()
        fun flush() {
            if (plain.isNotEmpty()) out += look.copy(text = plain.toString())
            plain.clear()
        }
        var brackets: IntArray? = null
        var i = 0
        while (i < text.length) {
            val c = text[i]
            // A backslash keeps the next mark as it is.
            if (c == '\\' && i + 1 < text.length && text[i + 1] in "\\`*_~[]()#>|=!-+.") {
                plain.append(text[i + 1])
                i += 2
                continue
            }
            if (c == '`' && !look.code) {
                var ticks = run { var n = 0; while (i + n < text.length && text[i + n] == '`') n++; n }
                var end = text.indexOf("`".repeat(ticks), i + ticks)
                if (end < 0 && ticks > 1) {
                    // No run this long closes it: the first ticks stay text, and the rest open
                    // what the longest run after them closes. Found out once and not tick by
                    // tick, which is long in a line of nothing but ticks.
                    val closable = longestTicks(text, i + ticks)
                    repeat(ticks - closable) { plain.append('`') }
                    i += ticks - closable
                    if (closable == 0) continue
                    ticks = closable
                    end = text.indexOf("`".repeat(ticks), i + ticks)
                }
                if (end > i) {
                    flush()
                    out += look.copy(text = text.substring(i + ticks, end).trim().ifEmpty { " " }, code = true)
                    i = end + ticks
                    continue
                }
            }
            if (!look.code) {
                val pair = if (depth >= MAX_MARKS) null else when {
                    text.startsWith("***", i) || text.startsWith("___", i) -> text.substring(i, i + 3)
                    text.startsWith("**", i) || text.startsWith("__", i) || text.startsWith("~~", i) -> text.substring(i, i + 2)
                    // An equals pair marks a highlight; `a == b` opens on nothing and stays text.
                    text.startsWith("==", i) -> "=="
                    c == '*' || c == '_' -> c.toString()
                    else -> null
                }
                if (pair != null && opens(text, i, pair)) {
                    val end = closing(text, i + pair.length, pair)
                    if (end > 0) {
                        flush()
                        val inner = text.substring(i + pair.length, end)
                        val next = when (pair) {
                            "~~" -> look.copy(strike = true)
                            "==" -> look.copy(highlight = true)
                            "**", "__" -> look.copy(bold = true)
                            "*", "_" -> look.copy(italic = true)
                            else -> look.copy(bold = true, italic = true)
                        }
                        inlineInto(inner, next, out, depth + 1)
                        i = end + pair.length
                        continue
                    }
                }
                if (c == '[' && depth < MAX_MARKS) {
                    val close = (brackets ?: closings(text).also { brackets = it })[i]
                    if (close > 0 && close + 1 < text.length && text[close + 1] == '(') {
                        val end = text.indexOf(')', close + 2)
                        if (end > 0) {
                            flush()
                            val url = text.substring(close + 2, end).trim().substringBefore(' ')
                            inlineInto(text.substring(i + 1, close), look.copy(link = url), out, depth + 1)
                            i = end + 1
                            continue
                        }
                    }
                }
                if (c == '<') {
                    val end = text.indexOf('>', i)
                    val inside = if (end > 0) text.substring(i + 1, end) else ""
                    if (inside.startsWith("http://") || inside.startsWith("https://") || inside.startsWith("mailto:")) {
                        flush()
                        out += look.copy(text = inside, link = inside)
                        i = end + 1
                        continue
                    }
                }
                if ((text.startsWith("https://", i) || text.startsWith("http://", i)) && (i == 0 || !text[i - 1].isLetterOrDigit())) {
                    var end = i
                    while (end < text.length && !text[end].isWhitespace() && text[end] != '<') end++
                    // A sentence's full stop or a closing bracket after the address is not part of it.
                    while (end > i && text[end - 1] in ".,;:!?)'\"") end--
                    flush()
                    val url = text.substring(i, end)
                    out += look.copy(text = url, link = url)
                    i = end
                    continue
                }
            }
            plain.append(c)
            i++
        }
        flush()
    }

    // A mark opens when text follows it; `_` only at the start of a word, so snake_case stays.
    private fun opens(text: String, at: Int, mark: String): Boolean {
        val after = text.getOrNull(at + mark.length) ?: return false
        if (after.isWhitespace()) return false
        if (mark[0] == '_' && at > 0 && text[at - 1].isLetterOrDigit()) return false
        return true
    }

    private fun closing(text: String, from: Int, mark: String): Int {
        var k = from
        while (true) {
            val end = text.indexOf(mark, k)
            if (end < 0) return -1
            val before = text[end - 1]
            val after = text.getOrNull(end + mark.length)
            val wordAfter = mark[0] == '_' && after != null && after.isLetterOrDigit()
            // `**a*b**` must not close the italic at the bold's first star.
            val longer = mark.length < 3 && after == mark[0]
            if (end > from && !before.isWhitespace() && before != '\\' && !wordAfter && !longer) return end
            k = end + mark.length + if (longer) 1 else 0
        }
    }

    // The longest run of backticks in [text] from [from] on.
    private fun longestTicks(text: String, from: Int): Int {
        var longest = 0
        var run = 0
        for (k in from until text.length) {
            run = if (text[k] == '`') run + 1 else 0
            if (run > longest) longest = run
        }
        return longest
    }

    // Where the bracket that opens at each place of [text] closes, or -1: all of them in one
    // pass, since looking from every bracket on its own is long in a line of nothing else.
    private fun closings(text: String): IntArray {
        val closes = IntArray(text.length) { -1 }
        val open = IntArray(text.length)
        var depth = 0
        for (k in text.indices) {
            when (text[k]) {
                '[' -> open[depth++] = k
                ']' -> if (depth > 0) closes[open[--depth]] = k
            }
        }
        return closes
    }

    private fun merge(spans: List<MdSpan>): List<MdSpan> {
        val out = ArrayList<MdSpan>(spans.size)
        for (span in spans) {
            if (span.text.isEmpty()) continue
            val last = out.lastOrNull()
            if (last != null && last.copy(text = "") == span.copy(text = "")) out[out.lastIndex] = last.copy(text = last.text + span.text)
            else out += span
        }
        return out
    }
}

/**
 * A note cut into slides for the presentation mode: the note's title has the first to itself
 * with the text below it, and every heading of the first two levels starts the next, as does a
 * rule (`---`), which is not shown. A slide that would hold only headings takes the next
 * slide's content, so that a chapter's title stays with its first section.
 */
object Slides {
    /** The slides of a note with [title] and [body]; never empty. */
    fun of(title: String, body: String): List<List<MdBlock>> {
        val blocks = Markdown.parse(body)
        val slides = ArrayList<MutableList<MdBlock>>()
        var current = ArrayList<MdBlock>()
        if (title.isNotEmpty()) current += MdBlock.Heading(-1, 1, title)
        fun breakHere() {
            if (current.isNotEmpty()) slides += current
            current = ArrayList()
        }
        for (block in blocks) {
            when {
                block is MdBlock.Rule -> breakHere()
                block is MdBlock.Heading && block.level <= 2 -> {
                    // The note's own title keeps its slide to itself.
                    if (current.any { it !is MdBlock.Heading || it.line < 0 }) breakHere()
                    current += block
                }
                else -> current += block
            }
        }
        breakHere()
        return slides.ifEmpty { listOf(mutableListOf()) }
    }
}
