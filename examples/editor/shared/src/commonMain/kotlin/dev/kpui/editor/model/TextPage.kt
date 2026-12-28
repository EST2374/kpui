package dev.kpui.editor.model

/** What a stretch of a [PageText] is. */
enum class PageStyle { Bold, Italic, Code, Strike, Highlight, Link, Picture }

/**
 * A stretch of a [PageText], from [start] up to [end]: where a link leads and where a picture is
 * read from is its [target], as the file says it.
 */
data class PageSpan(val start: Int, val end: Int, val style: PageStyle, val target: String? = null)

/** Characters as a reader sees them, without the marks of the format, and which of them are bold, a link and so on. A picture stands in it with its description. */
data class PageText(val text: String, val spans: List<PageSpan> = emptyList()) {
    /** Whether there is nothing to see. */
    val isBlank: Boolean get() = text.isBlank() && spans.none { it.style == PageStyle.Picture }

    companion object {
        /** No text. */
        val Empty = PageText("")
    }
}

/** The kinds of notes that Markdown (GitHub's) and AsciiDoc know. */
enum class NoteKind { Note, Tip, Important, Warning, Caution }

/** Where a column of a table puts what is in its cells. */
enum class ColumnAlign { Start, Center, End }

/** A picture on a page: read from [source], described by [alt], leading to [link] where it is one, as wide as [width] says if the file does. */
data class PagePicture(val source: String, val alt: String, val link: String? = null, val width: Int? = null)

/** One part of a [TextPage], below the one before it. [line] is the line of the file it begins on, counted from 0. */
sealed interface PageBlock {
    val line: Int

    /** A heading, from [level] 1 to 6; links inside the file find it by its [anchor]. */
    data class Heading(override val line: Int, val level: Int, val text: PageText, val anchor: String) : PageBlock

    /** Running text, in the middle of the page where the file has it so. */
    data class Paragraph(override val line: Int, val text: PageText, val centered: Boolean = false) : PageBlock

    /** The name over a picture, a table or a piece of code. */
    data class Caption(override val line: Int, val text: PageText) : PageBlock

    /** An item of a list: what stands before it ([marker]: a bullet or its number), whether it is ticked, if it can be, and what is in it, further lists too. */
    data class Item(override val line: Int, val marker: String, val checked: Boolean?, val blocks: List<PageBlock>) : PageBlock

    /** A term with what is said about it. */
    data class Term(override val line: Int, val text: PageText, val blocks: List<PageBlock>) : PageBlock

    /** Words of somebody else, and whose if the file says so. */
    data class Quote(override val line: Int, val blocks: List<PageBlock>, val by: PageText = PageText.Empty) : PageBlock

    /** A note beside the text, with a title of its own or that of its [kind]. */
    data class Note(override val line: Int, val kind: NoteKind, val title: PageText?, val blocks: List<PageBlock>) : PageBlock

    /** Blocks that belong together in a box of their own. */
    data class Box(override val line: Int, val blocks: List<PageBlock>) : PageBlock

    /** Text as it was typed, coloured as [language] (what a file of it ends with, `kt`, or its name, `kotlin`). */
    data class Code(override val line: Int, val text: String, val language: String) : PageBlock

    /** A line across the page. */
    data class Rule(override val line: Int) : PageBlock

    /** A table; [header] is empty where it has none, and a row may have fewer cells than the others. */
    data class Table(override val line: Int, val header: List<PageText>, val rows: List<List<PageText>>, val align: List<ColumnAlign>) : PageBlock

    /** Pictures side by side, one or several. */
    data class Pictures(override val line: Int, val pictures: List<PagePicture>, val centered: Boolean = false) : PageBlock
}

/**
 * A file of text with marks for headings, lists and so on, read into what it looks like as a
 * page. [read] never fails: what it does not know stays the text it is.
 */
class TextPage(val blocks: List<PageBlock>) {
    /** The index of the block that shows line [line] of the file, or the one before it. */
    fun blockAt(line: Int): Int {
        var low = 0
        var high = blocks.size - 1
        while (low < high) {
            val middle = (low + high + 1) / 2
            if (blocks[middle].line <= line) low = middle else high = middle - 1
        }
        return low
    }

    /** The index of the block that the anchor [name] is in, or `null` where the page has none of that name. */
    fun find(name: String): Int? {
        val wanted = name.lowercase()
        return blocks.indices.firstOrNull { holds(blocks[it], wanted) }
    }

    private fun holds(block: PageBlock, anchor: String): Boolean = when (block) {
        is PageBlock.Heading -> block.anchor.lowercase() == anchor
        is PageBlock.Item -> block.blocks.any { holds(it, anchor) }
        is PageBlock.Term -> block.blocks.any { holds(it, anchor) }
        is PageBlock.Quote -> block.blocks.any { holds(it, anchor) }
        is PageBlock.Note -> block.blocks.any { holds(it, anchor) }
        is PageBlock.Box -> block.blocks.any { holds(it, anchor) }
        else -> false
    }

    companion object {
        /** Whether a file named [name] can be shown as a page. */
        fun canRead(name: String): Boolean = reader(name) != null

        /** Reads [text], the content of a file named [name], or gives `null` for one that is no page. */
        fun read(name: String, text: String): TextPage? = reader(name)?.invoke(text)

        private fun reader(name: String): ((String) -> TextPage)? = when (name.lowercase().substringAfterLast('.', "")) {
            "md", "markdown", "mdown", "mkd" -> { text -> TextPage(MarkdownReader(text).read()) }
            "adoc", "asciidoc", "asc" -> { text -> TextPage(AsciiDocReader(text).read()) }
            else -> null
        }
    }
}

/** How many lists, quotes and notes are read inside each other; deeper ones stay text, so that a line of a thousand `>` does no harm. */
internal const val PAGE_DEPTH = 12

/** Puts a [PageText] together: characters one after the other, spans opened and closed around them. */
internal class PageTextBuilder {
    private val out = StringBuilder()
    private val spans = ArrayList<PageSpan>()

    val length: Int get() = out.length

    fun append(char: Char) { out.append(char) }
    fun append(text: String) { out.append(text) }

    /** Marks what was added since [start]. */
    fun mark(start: Int, style: PageStyle, target: String? = null) {
        if (out.length > start) spans.add(PageSpan(start, out.length, style, target))
    }

    /** The last character so far, or a space. */
    val last: Char get() = if (out.isEmpty()) ' ' else out[out.length - 1]

    /** The text without spaces around it. */
    fun build(): PageText {
        var from = 0
        var to = out.length
        while (from < to && out[from].isWhitespace()) from++
        while (to > from && out[to - 1].isWhitespace()) to--
        if (spans.isEmpty()) return PageText(out.substring(from, to))
        return PageText(
            out.substring(from, to),
            spans.mapNotNull { span ->
                val start = maxOf(span.start, from) - from
                val end = minOf(span.end, to) - from
                if (start < end) span.copy(start = start, end = end) else null
            }.sortedBy { it.start },
        )
    }
}

/** The pictures of [text] when there is nothing else in it, else `null`. */
internal fun onlyPictures(text: PageText, widths: Map<String, Int> = emptyMap()): List<PagePicture>? {
    val pictures = text.spans.filter { it.style == PageStyle.Picture }
    if (pictures.isEmpty()) return null
    var at = 0
    for (picture in pictures) {
        for (i in at until picture.start) if (!text.text[i].isWhitespace()) return null
        at = picture.end
    }
    for (i in at until text.text.length) if (!text.text[i].isWhitespace()) return null
    return pictures.map { picture ->
        val link = text.spans.firstOrNull { it.style == PageStyle.Link && it.start <= picture.start && it.end >= picture.end }?.target
        val source = picture.target.orEmpty()
        PagePicture(source, text.text.substring(picture.start, picture.end), link, widths[source])
    }
}

/** What the characters `&name;` stand for, for the names that turn up in texts. */
internal fun entity(name: String): String? {
    if (name.startsWith("#")) {
        val code = if (name.startsWith("#x") || name.startsWith("#X")) name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull()
        return when {
            code == null || code <= 0 || code > 0x10FFFF || code in 0xD800..0xDFFF -> null
            code < 0x10000 -> code.toChar().toString()
            else -> charArrayOf((0xD800 + ((code - 0x10000) shr 10)).toChar(), (0xDC00 + ((code - 0x10000) and 0x3FF)).toChar()).concatToString()
        }
    }
    return entities[name]
}

private val entities = mapOf(
    "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to "\u00A0", "copy" to "©", "reg" to "®",
    "trade" to "™", "hellip" to "…", "ndash" to "–", "mdash" to "—", "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”",
    "laquo" to "«", "raquo" to "»", "bull" to "•", "middot" to "·", "times" to "×", "larr" to "←", "rarr" to "→", "uarr" to "↑",
    "darr" to "↓", "deg" to "°", "euro" to "€", "sect" to "§", "auml" to "ä", "ouml" to "ö", "uuml" to "ü", "Auml" to "Ä",
    "Ouml" to "Ö", "Uuml" to "Ü", "szlig" to "ß", "zwj" to "\u200D",
)
