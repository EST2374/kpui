package dev.kpui.editor.model

/** What stays as it is in the text of a [Document] that is edited otherwise ([Document.fixed]). */
interface FixedText {
    /** What is left of [edits] made in [rope] without what they would do to a fixed place; [edits] itself when all of them may be made. */
    fun allowed(rope: Rope, edits: List<Edit>): List<Edit>
}

/** Edits made in the file [path], sorted, in the offsets of its text [before] them. */
class SourceEdits(val path: String, val before: Rope, val edits: List<Edit>)

/**
 * Stretches of several files in one text, each under a line that names its file: the places a
 * search found, to be edited together with the lines around them (Zed calls it a multibuffer).
 * The text is that of a [Document], so that carets, undo and everything else go across files.
 *
 * What is changed in the text is changed in the files: [changed] turns the document's edits into
 * edits of the files. The way back is [follow], for what was changed in a file elsewhere. The
 * lines with the names are fixed.
 */
class Excerpts private constructor(private val sources: List<Source>, private val parts: List<Part>, first: Int, truncated: Boolean) : FixedText {
    /** A file with places in the text; [name] is what its line says. */
    private class Source(val path: String, val name: String, var rope: Rope, val tokenizer: Tokenizer) {
        // Lines end with one character in the text, as the caret would stop between the two. Its other one is left out wherever it stands.
        val isWindows = Generate.lineBreakOf(rope) == "\r\n"
    }

    // The lines of [source] from [start] up to [end], without the break after the last; [label] is the line above it.
    private class Part(val source: Source, val label: String, var start: Int, var end: Int, val state: Int)

    /** Where the first of the places that were asked for is in the text. */
    val first: Int

    /** Whether there were more places than are shown. */
    val isTruncated: Boolean = truncated

    /** Has the file [path], whose text is that of [rope], share it with its editor: the two are compared faster then. */
    fun share(path: String, rope: Rope) {
        sources.firstOrNull { it.path == path }?.rope = rope
    }

    /** The files, in the order of the text. */
    val paths: List<String> get() = sources.map { it.path }

    /** The text of the file [path] with all that was changed in it, or `null` for a file that is not in this text. */
    fun textOf(path: String): Rope? = sources.firstOrNull { it.path == path }?.rope

    /** The text at the start. */
    val text: Rope

    // How long the text of each part is in the text now, and for every text the document may go back to.
    private var lengths: IntArray
    private var current: Rope
    private val known = ArrayList<Pair<Rope, IntArray>>()
    private var most = KNOWN

    /** The texts that undo and redo may bring back ([Document.textsKept]); the others are forgotten. */
    var history: () -> List<Rope> = { emptyList() }

    init {
        val out = StringBuilder()
        lengths = IntArray(parts.size)
        for ((i, part) in parts.withIndex()) {
            if (i > 0) out.append('\n')
            out.append(part.label).append('\n')
            val from = out.length
            out.append(shown(part.source, part.start, part.end))
            lengths[i] = out.length - from
        }
        text = Rope.of(out.toString())
        this.first = parts.firstOrNull()?.let { it.label.length + 1 + shown(it.source, it.start, first).length } ?: 0
        current = text
        remember(text, lengths)
    }

    private fun remember(rope: Rope, lengths: IntArray) {
        known.add(rope to lengths)
        if (known.size < most) return
        val kept = history()
        known.retainAll { (text, _) -> text === rope || kept.any { it === text } }
        most = maxOf(KNOWN, 2 * known.size)
    }

    private fun shown(source: Source, start: Int, end: Int): String {
        val text = source.rope.substring(start, end)
        return if (source.isWindows) text.replace("\r", "") else text
    }

    // -----------------------------------------------------------------------------------------
    // Where the parts are
    // -----------------------------------------------------------------------------------------

    // The offsets in [rope] at which the parts' texts start, for its [lengths].
    private fun starts(lengths: IntArray): IntArray {
        val starts = IntArray(parts.size)
        var at = 0
        for (i in parts.indices) {
            at += parts[i].label.length + 1
            starts[i] = at
            at += lengths[i] + 1
        }
        return starts
    }

    private var placesOf: Rope? = null
    private var places = IntArray(0)
    private var lines = IntArray(0)

    // Keeps where the parts of the text now start, as offsets and as lines, until it changes.
    private fun place() {
        if (placesOf === current) return
        places = starts(lengths)
        lines = IntArray(places.size) { current.lineOf(places[it]) }
        placesOf = current
    }

    // The part with [line], or the one under it where it is a name's; -1 past the end.
    private fun partAt(line: Int): Int {
        place()
        val found = lines.asList().binarySearch(line)
        // A part starts below its name.
        val at = if (found >= 0) found else -found - 2
        return if (at + 1 < lines.size && line == lines[at + 1] - 1) at + 1 else at
    }

    /** Whether [line] of the text names a file, or stands between two places of one. */
    fun isLabel(line: Int): Boolean = partAt(line).let { it >= 0 && line < lines[it] }

    /** Whether [line] of the text is the name of a file whose first place is under it. */
    fun namesFile(line: Int): Boolean = partAt(line).let { it >= 0 && line < lines[it] && (it == 0 || parts[it - 1].source !== parts[it].source) }

    /** The line of its file that [line] of the text is, from 0, or -1 for a line that is in none. */
    fun sourceLine(line: Int): Int {
        val at = partAt(line)
        if (at < 0 || line < lines[at]) return -1
        return parts[at].source.rope.lineOf(parts[at].start) + line - lines[at]
    }

    /** The largest number that [sourceLine] gives. */
    fun lastSourceLine(): Int = parts.maxOfOrNull { it.source.rope.lineOf(it.end) } ?: 0

    /** The file and the offset in it of [offset] in the text; for a name, the first place under it. */
    fun sourceAt(offset: Int): Pair<String, Int>? {
        val line = current.lineOf(offset.coerceIn(0, current.length))
        val at = partAt(line)
        val part = parts.getOrNull(at) ?: return null
        return part.source.path to inSource(part, offset.coerceIn(places[at], places[at] + lengths[at]) - places[at])
    }

    // Where the character [at] of the text of [part] is in the part's file.
    private fun inSource(part: Part, at: Int): Int {
        if (!part.source.isWindows) return part.start + at
        val rope = part.source.rope
        var offset = part.start
        repeat(at) {
            while (rope[offset] == '\r') offset++
            offset++
        }
        return offset
    }

    // -----------------------------------------------------------------------------------------
    // From the text to the files
    // -----------------------------------------------------------------------------------------

    /**
     * What the change of the text from [before] to [after] changes in the files, one entry for each.
     * [edits] is the change as [Document.onEdit] tells it: `null` for undo and redo, which go
     * back to a text that was there before.
     */
    fun changed(before: Rope, after: Rope, edits: List<Edit>?): List<SourceEdits> {
        if (before !== current) return emptyList()
        val coming = followed
        followed = null
        if (coming != null) {
            lengths = coming
            current = after
            remember(after, lengths)
            return emptyList()
        }
        val starts = starts(lengths)
        val found = HashMap<Source, ArrayList<Edit>>()
        // By how much each part becomes longer in its file.
        val grown = IntArray(parts.size)
        fun add(i: Int, start: Int, end: Int, text: String) {
            val part = parts[i]
            val edit = Edit(inSource(part, start), inSource(part, end), if (part.source.isWindows) text.replace("\n", "\r\n") else text)
            grown[i] += edit.text.length - (edit.end - edit.start)
            found.getOrPut(part.source) { ArrayList() } += edit
        }
        val next: IntArray
        if (edits != null) {
            next = lengths.copyOf()
            var at = 0
            for (edit in edits) {
                while (at + 1 < parts.size && edit.start > starts[at] + lengths[at]) at++
                next[at] += edit.text.length - (edit.end - edit.start)
                add(at, edit.start - starts[at], edit.end - starts[at], edit.text)
            }
            remember(after, next)
        } else {
            next = known.lastOrNull { it.first === after }?.second ?: error("A text that was not there before")
            val now = starts(next)
            val shared = before.sharedEnds(after)
            val same = (shared ushr 32).toInt()
            val sameEnd = before.length - (shared and 0xFFFFFFFFL).toInt()
            for (i in parts.indices) {
                // Where a line goes from several alike, the texts begin to differ only below it, maybe in another part.
                val isBefore = starts[i] == now[i] && starts[i] + lengths[i] <= same
                val isBehind = before.length - starts[i] == after.length - now[i] && starts[i] >= sameEnd
                if (lengths[i] == next[i] && (isBefore || isBehind)) continue
                val old = before.substring(starts[i], starts[i] + lengths[i])
                val new = after.substring(now[i], now[i] + next[i])
                if (old == new) continue
                val change = difference(old, new)
                add(i, change.start, change.end, change.text)
            }
        }
        lengths = next
        current = after
        return sources.mapNotNull { source ->
            val own = found[source] ?: return@mapNotNull null
            SourceEdits(source.path, source.rope, own).also { move(source, own, grown) }
        }
    }

    // The one edit that makes [new] of [old].
    private fun difference(old: String, new: String): Edit {
        val most = minOf(old.length, new.length)
        var head = 0
        while (head < most && old[head] == new[head]) head++
        // The two halves of an emoji go together.
        if (head > 0 && old[head - 1].isHighSurrogate()) head--
        var tail = 0
        while (tail < most - head && old[old.length - 1 - tail] == new[new.length - 1 - tail]) tail++
        if (tail > 0 && old[old.length - tail].isLowSurrogate()) tail--
        return Edit(head, old.length - tail, new.substring(head, new.length - tail))
    }

    // Applies [edits] to their file, whose parts go along; [grown] says by how much each part became longer.
    private fun move(source: Source, edits: List<Edit>, grown: IntArray) {
        var above = 0
        for ((i, part) in parts.withIndex()) {
            if (part.source !== source) continue
            part.start += above
            above += grown[i]
            part.end += above
        }
        source.rope = applyEdits(source.rope, edits)
    }

    // -----------------------------------------------------------------------------------------
    // From the files to the text
    // -----------------------------------------------------------------------------------------

    // The lengths after a change that [follow] told of and that the document is making.
    private var followed: IntArray? = null

    /**
     * What [edits] made elsewhere in the text of [path] change in this one, which takes them over
     * right after ([Document.takeOver]) when there are any. A change outside of the places only
     * moves them. [now] is the text after them where there is one already.
     */
    fun follow(path: String, edits: List<Edit>, now: Rope? = null): List<Edit> {
        val source = sources.firstOrNull { it.path == path } ?: return emptyList()
        val own = parts.indices.filter { parts[it].source === source }
        val old = own.map { shown(source, parts[it].start, parts[it].end) }
        val taken = BooleanArray(edits.size)
        for (i in own) follow(parts[i], edits, taken)
        source.rope = now ?: applyEdits(source.rope, edits)
        val starts = starts(lengths)
        val next = lengths.copyOf()
        val out = ArrayList<Edit>()
        for ((k, i) in own.withIndex()) {
            val new = shown(source, parts[i].start, parts[i].end)
            if (new == old[k]) continue
            val change = difference(old[k], new)
            out += Edit(starts[i] + change.start, starts[i] + change.end, change.text)
            next[i] = new.length
        }
        if (out.isNotEmpty()) followed = next else placesOf = null
        return out
    }

    // [taken] says whose text a part above has already, where one place ends at the beginning of the next.
    private fun follow(part: Part, edits: List<Edit>, taken: BooleanArray) {
        var before = 0
        var inside = 0
        for ((i, edit) in edits.withIndex()) {
            val isAbove = edit.end < part.start || edit.end == part.start && (taken[i] || edit.start < edit.end || edit.text.endsWith('\n'))
            if (isAbove) {
                // Lines that come above the first one of the part are not in it, as nothing is that ends before it.
                before += edit.text.length - (edit.end - edit.start)
                continue
            }
            if (edit.start > part.end) break
            if (edit.start < part.start || taken[i]) {
                // It begins above, where its text goes.
                before += edit.text.length - (part.start - edit.start)
                inside -= minOf(edit.end, part.end) - part.start
            } else {
                inside += edit.text.length - (minOf(edit.end, part.end) - edit.start)
                taken[i] = true
            }
        }
        part.start += before
        part.end += before + inside
    }

    // -----------------------------------------------------------------------------------------
    // The lines that stay
    // -----------------------------------------------------------------------------------------

    override fun allowed(rope: Rope, edits: List<Edit>): List<Edit> {
        if (rope !== current) return emptyList()
        val starts = starts(lengths)
        // Nearly every edit is inside of one part.
        if (edits.all { edit -> starts.indices.any { edit.start >= starts[it] && edit.end <= starts[it] + lengths[it] } && '\r' !in edit.text }) return edits
        val out = ArrayList<Edit>()
        for (edit in edits) {
            // Several lines in place of lines of several files belong to none of them.
            if (edit.start < edit.end && '\n' in edit.text && starts.indices.none { edit.start >= starts[it] && edit.end <= starts[it] + lengths[it] }) continue
            var text = edit.text.replace("\r", "")
            for (i in parts.indices) {
                var from = maxOf(edit.start, starts[i])
                val to = minOf(edit.end, starts[i] + lengths[i])
                if (from > to || from == to && (edit.start < edit.end || text.isEmpty())) continue
                // Lines that are deleted with the break behind the last of them leave no empty one.
                if (edit.end > to && from > starts[i] && text.isEmpty() && rope[from - 1] == '\n' && from > (out.lastOrNull()?.end ?: 0)) from--
                // What was selected across several files goes from all of them, and what is typed goes to the first.
                out += Edit(from, to, text)
                text = ""
            }
        }
        return out
    }

    // -----------------------------------------------------------------------------------------
    // Colours
    // -----------------------------------------------------------------------------------------

    /** Colours each place as its file. */
    val tokenizer: Tokenizer = object : Tokenizer {
        // A state is a language and that language's own state, numbered as they come.
        private val states = ArrayList<Pair<Tokenizer, Int>>().apply { add(PlainTokenizer to 0); add(PlainTokenizer to 1) }
        private val numbers = HashMap<Pair<Tokenizer, Int>, Int>()

        private fun number(language: Tokenizer, state: Int): Int = numbers.getOrPut(language to state) { states.add(language to state); states.size - 1 }

        override fun startOf(line: Int): Int {
            val at = partAt(line)
            return when {
                at < 0 -> -1
                line < lines[at] -> LABEL
                line == lines[at] -> number(parts[at].source.tokenizer, parts[at].state)
                else -> -1
            }
        }

        override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
            if (state == LABEL) {
                out.clear()
                if (line.isNotEmpty()) out.add(0, line.length, if (line.contentEquals(BETWEEN)) TokenKind.Comment else TokenKind.Identifier)
                return LABEL
            }
            val (language, own) = states[state]
            return number(language, language.tokenize(line, own, out))
        }

        override fun languageAt(state: Int): Tokenizer = states[state].let { (language, own) -> language.languageAt(own) }

        override fun isInside(state: Int): Boolean = states[state].let { (language, own) -> state == LABEL || language.isInside(own) }

        override val completes: Boolean get() = false
    }

    companion object {
        private const val LABEL = 1
        private const val KNOWN = 256

        /** How many places are shown at most; each is in a file of its own maybe. */
        const val MOST = 500

        /** What stands between two places of one file. */
        const val BETWEEN = "⋯"

        /**
         * The lines of [found], each with [around] lines before and behind it; what touches is one
         * place. [read] gives a file's text, or `null` for one that is gone. At most [most] places are shown.
         */
        fun of(found: List<ProjectFileHits>, around: Int = 2, most: Int = MOST, read: (path: String) -> Rope?): Excerpts {
            val sources = ArrayList<Source>()
            val parts = ArrayList<Part>()
            var truncated = false
            var first = 0
            for (file in found) {
                if (parts.size >= most) {
                    truncated = true
                    break
                }
                val rope = read(file.file.path) ?: continue
                val source = Source(file.file.path, file.file.relative, rope, Tokenizer.forFile(file.file.name))
                val lines = Highlighter(rope, source.tokenizer)
                // Behind the last break there is a line only for who writes there.
                val last = if (rope.lineCount > 1 && rope.lineStart(rope.lineCount - 1) == rope.length) rope.lineCount - 2 else rope.lineCount - 1
                val before = parts.size
                var from = -1
                var to = -1
                fun add() {
                    if (from < 0) return
                    if (parts.size >= most) truncated = true
                    else parts += Part(source, if (parts.size == before) source.name else BETWEEN, rope.lineStart(from), rope.lineEnd(to), lines.stateAt(from))
                }
                for (hit in file.hits) {
                    // The file may have become shorter since it was searched.
                    if (hit.offset + hit.length > rope.length) break
                    if (sources.isEmpty() && from < 0) first = hit.offset
                    val top = rope.lineOf(hit.offset)
                    val bottom = rope.lineOf(hit.offset + hit.length)
                    val below = maxOf(bottom, minOf(bottom + around, last))
                    if (from >= 0 && top - around <= to + 1) {
                        to = maxOf(to, below)
                        continue
                    }
                    add()
                    from = maxOf(0, top - around)
                    to = below
                }
                add()
                if (parts.size > before) sources += source
            }
            return Excerpts(sources, parts, first, truncated)
        }
    }
}
