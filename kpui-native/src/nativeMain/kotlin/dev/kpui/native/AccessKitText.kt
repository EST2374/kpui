package dev.kpui.native

/**
 * A text field's text as AccessKit wants it for AT-SPI's Text interface: cut into characters and
 * those into runs, which become child nodes of the field (roles `TextRun`).
 *
 * A character is a code point, as [dev.kpui.TextInput]'s caret steps, so a surrogate pair is
 * one. AccessKit stores the word starts of a run as bytes, so a run holds at most
 * [MAX_RUN] characters; a longer text is cut before the last word that fits. A text of several
 * lines ([lineStarts], UTF-16 offsets) is cut at each line's start too: a run is on one line,
 * and its last character is the line break, as AccessKit wants it.
 */
internal class AccessKitTextRuns(val text: String, lineStarts: IntArray = SINGLE_LINE) {
    /** Where each character starts in [text] (UTF-16 units); one more at the end, the text's length. */
    val starts: IntArray

    /** The first character of each run; one more at the end, the number of characters. */
    val runFirsts: IntArray

    /** The line each run is on: a run never goes past the end of a line, which ends after its line break. */
    val runLines: IntArray

    init {
        val starts = ArrayList<Int>(text.length + 1)
        var i = 0
        while (i < text.length) {
            starts.add(i)
            i += if (i + 1 < text.length && text[i].isHighSurrogate() && text[i + 1].isLowSurrogate()) 2 else 1
        }
        starts.add(text.length)
        this.starts = starts.toIntArray()

        val count = starts.size - 1
        val firsts = ArrayList<Int>()
        val lines = ArrayList<Int>()
        var character = 0
        for (line in lineStarts.indices) {
            // The characters of this line: up to where the next one starts.
            val end = if (line + 1 < lineStarts.size) characterAt(lineStarts[line + 1]) else count
            var first = character
            firsts.add(first)
            lines.add(line)
            while (end - first > MAX_RUN) {
                var cut = first + MAX_RUN
                while (cut > first + 1 && !isWordStart(cut)) cut--
                if (cut == first + 1) cut = first + MAX_RUN
                firsts.add(cut)
                lines.add(line)
                first = cut
            }
            character = end
        }
        firsts.add(count)
        runFirsts = firsts.toIntArray()
        runLines = lines.toIntArray()
    }

    // The character that starts at the UTF-16 offset [offset], or the next one.
    private fun characterAt(offset: Int): Int {
        var low = 0
        var high = starts.size - 1
        while (low < high) {
            val mid = (low + high) ushr 1
            if (starts[mid] < offset) low = mid + 1 else high = mid
        }
        return low
    }

    /** How many characters the text has. */
    val count: Int get() = starts.size - 1

    /** How many runs; an empty text has one, empty, as AccessKit wants a caret to have a place. */
    val runCount: Int get() = runFirsts.size - 1

    /** The text of [run]. */
    fun runText(run: Int): String = text.substring(starts[runFirsts[run]], starts[runFirsts[run + 1]])

    /** Whether the character [character] starts a word: a letter or digit after none. */
    fun isWordStart(character: Int): Boolean {
        if (character >= count) return false
        if (!text[starts[character]].isLetterOrDigit()) return false
        return character == 0 || !text[starts[character - 1]].isLetterOrDigit()
    }

    /** How many bytes the character [character] takes in UTF-8, as AccessKit counts a run's value. */
    fun utf8Length(character: Int): Int {
        val start = starts[character]
        if (starts[character + 1] - start == 2) return 4
        val c = text[start].code
        return when {
            c < 0x80 -> 1
            c < 0x800 -> 2
            else -> 3
        }
    }

    /**
     * The run and the character in it where the caret before [offset] stands, packed as
     * `run shl 32 or character`. At the border of two runs it is the start of the later one;
     * the end of the text is after the last run's last character.
     */
    fun position(offset: Int): Long {
        var character = 0
        while (character < count && starts[character] < offset) character++
        var run = runCount - 1
        while (run > 0 && runFirsts[run] > character) run--
        return (run.toLong() shl 32) or (character - runFirsts[run]).toLong()
    }

    /** The offset in [text] of the character [character] of [run]; past the end, the run's end. */
    fun offset(run: Int, character: Int): Int {
        if (run !in 0 until runCount) return text.length
        val index = (runFirsts[run] + character).coerceAtMost(runFirsts[run + 1])
        return starts[index]
    }

    companion object {
        /** The most characters in one run: AccessKit keeps a run's word starts in bytes. */
        const val MAX_RUN = 255

        private val SINGLE_LINE = intArrayOf(0)
    }
}

/** The AccessKit id of the [run]th text run of the node [field]: the field's id with the run above it. */
internal fun accessKitRunId(field: Int, run: Int): ULong = ((run + 1).toULong() shl 32) or field.toUInt().toULong()

/** The run an AccessKit id names, or -1 when it names a semantics node itself. */
internal fun accessKitRunOf(id: ULong): Int = (id shr 32).toInt() - 1
