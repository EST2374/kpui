package dev.kpui.editor.pdf

import dev.kpui.Rect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A word of a page and the [place] it takes, in points from the page's upper left corner. */
class PdfWord(val text: String, val place: Rect, val startsLine: Boolean, val startsBlock: Boolean = false)

/**
 * The text of a page as somebody reads it, line after line, and where each word stands. A place
 * in it is an offset in [text], in which the words of a line have a space between them.
 */
class PdfText(words: List<PdfWord>) {
    /** The whole text; a paragraph ends in an empty line. */
    val text: String

    // Packed, since a long file has some hundred thousand words: where each starts and ends in the
    // text, its four edges, and the line it is in.
    private val starts = IntArray(words.size)
    private val ends = IntArray(words.size)
    private val edges = FloatArray(words.size * 4)
    private val lines = IntArray(words.size)

    init {
        val all = StringBuilder()
        var line = -1
        for ((i, word) in words.withIndex()) {
            if (i > 0) all.append(if (word.startsBlock) "\n\n" else if (word.startsLine) "\n" else " ")
            if (word.startsLine || word.startsBlock || i == 0) line++
            starts[i] = all.length
            all.append(word.text)
            ends[i] = all.length
            edges[4 * i] = word.place.x
            edges[4 * i + 1] = word.place.y
            edges[4 * i + 2] = word.place.x + word.place.width
            edges[4 * i + 3] = word.place.y + word.place.height
            lines[i] = line
        }
        text = all.toString()
    }

    private fun left(i: Int) = edges[4 * i]
    private fun top(i: Int) = edges[4 * i + 1]
    private fun right(i: Int) = edges[4 * i + 2]
    private fun bottom(i: Int) = edges[4 * i + 3]

    // Written up or down the page: nobody says which, so such a word is taken whole.
    private fun isUpright(i: Int) = ends[i] - starts[i] > 2 && bottom(i) - top(i) > 1.5f * (right(i) - left(i))

    /** The offset of the letter's edge that is nearest to ([x], [y]), or -1 on a page without text. */
    fun offsetAt(x: Float, y: Float): Int {
        var best = -1
        var least = Float.MAX_VALUE
        for (i in starts.indices) {
            val across = max(0f, max(left(i) - x, x - right(i)))
            val down = max(0f, max(top(i) - y, y - bottom(i)))
            // What stands beside is nearer than what stands above: a line goes on into the margin.
            val far = across + 6f * down
            if (far < least) {
                least = far
                best = i
            }
        }
        if (best < 0) return -1
        val part = if (isUpright(best)) (y - top(best)) / max(1f, bottom(best) - top(best)) else (x - left(best)) / max(0.1f, right(best) - left(best))
        val length = ends[best] - starts[best]
        if (isUpright(best)) return if (part < 0.5f) starts[best] else ends[best]
        return starts[best] + (part.coerceIn(0f, 1f) * length).roundToInt()
    }

    /** The word at ([x], [y]), from its start to its end, or `null` where none is. */
    fun wordAt(x: Float, y: Float): IntRange? {
        for (i in starts.indices) if (x >= left(i) && x <= right(i) && y >= top(i) && y <= bottom(i)) return starts[i] until ends[i]
        return null
    }

    /** The places of the text from [from] to [to], one for each line. */
    fun places(from: Int, to: Int): List<Rect> {
        val out = ArrayList<Rect>()
        var line = -1
        var x0 = 0f
        var y0 = 0f
        var x1 = 0f
        var y1 = 0f
        fun end() {
            if (line >= 0) out += Rect(x0, y0, x1 - x0, y1 - y0)
        }
        for (i in first(from) until starts.size) {
            if (starts[i] >= to) break
            val length = max(1, ends[i] - starts[i])
            val wide = right(i) - left(i)
            val a = if (isUpright(i)) left(i) else left(i) + wide * (max(from, starts[i]) - starts[i]) / length
            val b = if (isUpright(i)) right(i) else left(i) + wide * (min(to, ends[i]) - starts[i]) / length
            if (lines[i] != line) {
                end()
                line = lines[i]
                x0 = a
                y0 = top(i)
                x1 = b
                y1 = bottom(i)
            } else {
                x0 = min(x0, a)
                y0 = min(y0, top(i))
                x1 = max(x1, b)
                y1 = max(y1, bottom(i))
            }
        }
        end()
        return out
    }

    // The first word that ends behind [offset].
    private fun first(offset: Int): Int {
        var low = 0
        var high = ends.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (ends[middle] <= offset) low = middle + 1 else high = middle
        }
        return low
    }

    /**
     * Where [what] stands, capital letters or not. The end of a line is a space like any other,
     * and a word that is divided there is found whole.
     */
    fun find(what: String): List<IntRange> {
        val asked = what.trim().replace(SPACES, " ").lowercase()
        if (asked.isEmpty() || text.isEmpty()) return emptyList()
        // The text on one line, and for each of its letters where it is in the other.
        val flat = StringBuilder(text.length)
        val at = IntArray(text.length + 1)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '-' && i > 0 && i + 2 < text.length && text[i + 1] == '\n' && text[i - 1].isLetter() && text[i + 2].isLowerCase()) {
                i += 2
                continue
            }
            if (c.isWhitespace()) {
                at[flat.length] = i
                flat.append(' ')
                while (i < text.length && text[i].isWhitespace()) i++
                continue
            }
            at[flat.length] = i++
            // By letters, since a word in small letters can be longer ("İ").
            flat.append(c.lowercaseChar())
        }
        val out = ArrayList<IntRange>()
        var from = flat.indexOf(asked)
        while (from >= 0) {
            out += at[from]..at[from + asked.length - 1]
            from = flat.indexOf(asked, from + asked.length)
        }
        return out
    }

    companion object {
        private val SPACES = Regex("\\s+")
        private const val MOST_WORDS = 100_000
        private const val FARTHEST = 1e5f

        /** The pages in what `pdftotext -bbox-layout` prints. */
        fun pages(printed: String): List<PdfText> {
            val out = ArrayList<PdfText>()
            var words: ArrayList<PdfWord>? = null
            var line = false
            var block = false
            for (raw in printed.lineSequence()) {
                val at = raw.trimStart()
                when {
                    at.startsWith("<page ") -> words = ArrayList()
                    at.startsWith("</page>") -> {
                        out += PdfText(words ?: continue)
                        words = null
                    }
                    at.startsWith("<block ") -> block = true
                    at.startsWith("<line ") -> line = true
                    at.startsWith("<word ") && words != null && words.size < MOST_WORDS -> {
                        val open = at.indexOf('>')
                        val close = at.lastIndexOf("</word>")
                        if (open < 0 || close <= open) continue
                        val text = readable(at.substring(open + 1, close))
                        if (text.isEmpty()) continue
                        words += PdfWord(text, place(at.substring(0, open)) ?: continue, line, block)
                        line = false
                        block = false
                    }
                }
            }
            return out
        }

        private fun place(tag: String): Rect? {
            fun edge(name: String): Float? {
                val at = tag.indexOf("$name=\"").takeIf { it >= 0 } ?: return null
                val from = at + name.length + 2
                return tag.substring(from, tag.indexOf('"', from).takeIf { it >= 0 } ?: return null).toFloatOrNull()?.takeIf { abs(it) <= FARTHEST }
            }
            val x = edge("xMin") ?: return null
            val y = edge("yMin") ?: return null
            return Rect(x, y, max(0f, (edge("xMax") ?: return null) - x), max(0f, (edge("yMax") ?: return null) - y))
        }

        // Letters that a font draws as one are two for who looks for them.
        private val LIGATURES = mapOf('\uFB00' to "ff", '\uFB01' to "fi", '\uFB02' to "fl", '\uFB03' to "ffi", '\uFB04' to "ffl", '\uFB05' to "st", '\uFB06' to "st")
        private val ENTITIES = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'")

        private fun readable(text: String): String {
            val out = StringBuilder(text.length)
            var i = 0
            while (i < text.length) {
                val c = text[i]
                if (c == '&') {
                    val end = text.indexOf(';', i)
                    val stands = if (end in 0..i + 6) ENTITIES[text.substring(i + 1, end)] else null
                    if (stands != null) {
                        out.append(stands)
                        i = end + 1
                        continue
                    }
                }
                // A soft hyphen says where a word may be divided, and is nothing to read.
                if (!c.isISOControl() && c != '\u00AD' && !c.isWhitespace()) LIGATURES[c]?.let { out.append(it) } ?: out.append(c)
                i++
            }
            return out.toString()
        }
    }
}
