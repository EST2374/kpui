package dev.kpui.examples.apps.pdf

import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.Rect

/** A page's size in points (a 72nd of an inch), as the document gives it. */
data class PdfPage(val width: Float, val height: Float)

/**
 * A link on a page: where it lies ([boxes], in the page's points from its top left corner, more
 * than one where its text runs over the end of a line) and where it leads.
 */
sealed class PdfLink(val boxes: List<Rect>) {
    /** Whether the point [x], [y] (in the page's points) is on the link. */
    fun contains(x: Float, y: Float): Boolean = boxes.any { x >= it.x && x <= it.x + it.width && y >= it.y && y <= it.y + it.height }

    /** To [page] of the same document (a table of contents, a "see page 4"). */
    class ToPage(boxes: List<Rect>, val page: Int) : PdfLink(boxes)

    /** Out of the document: a web or mail address, as the document writes it. */
    class ToAddress(boxes: List<Rect>, val address: String) : PdfLink(boxes)
}

/**
 * One place a search found its words: on [page], the [boxes] around them (more than one where
 * the words run over the end of a line), in the page's points from its top left corner.
 */
data class PdfMatch(val page: Int, val boxes: List<Rect>)

/**
 * A PDF the platform opened: how many pages of which size, each page as a picture, and a search
 * through its text where the platform can read text. Android's is in `examples/android`
 * (`PdfRenderer`); the desktop and the tests use [SamplePdf].
 */
interface PdfDocument {
    /** Names the document across openings, to find the page it was left at. */
    val id: String

    /** What the top bar calls it: the file's name. */
    val name: String

    val pages: List<PdfPage>

    /** Whether [search] can find anything: the platform gives the text. */
    val searchable: Boolean

    /** Page [page] as a picture, drawn at the size it is shown at. */
    fun picture(page: Int): ImageRequest = tile(page, WHOLE_PAGE)

    /**
     * The part [region] of page [page] as a picture of its own, drawn at the size it is shown
     * at; [region] is in fractions of the page's width and height from its top left corner. A
     * page zoomed into is a grid of these over its [picture], each as sharp as the zoom, of
     * which only those in sight are drawn: one picture of the whole page that sharp would not
     * fit in memory.
     */
    fun tile(page: Int, region: Rect): ImageRequest

    /** Every place [text] stands at, in reading order; capitals do not matter. */
    suspend fun search(text: String): List<PdfMatch>

    /** The links on [page]; none where the platform cannot read them (Android below 15). */
    suspend fun links(page: Int): List<PdfLink> = emptyList()

    /** Gives back what the platform holds for it. Its pictures can no longer be drawn then. */
    fun close() {}
}

/** The [PdfDocument.tile] that is the whole page. */
val WHOLE_PAGE = Rect(0f, 0f, 1f, 1f)

/** What opening a document came to. */
sealed interface PdfOpening {
    class Opened(val document: PdfDocument) : PdfOpening

    /** The document wants a password: none was given, or the one given is wrong. */
    data object Locked : PdfOpening

    /** It is no PDF, it is damaged, or it could not be read; [reason] in the user's words. */
    class Failed(val reason: String) : PdfOpening
}

/** A document that can be opened: a file another app sent, or one the user picked. */
fun interface PdfSource {
    /** Opens it, with [password] when it was asked for one. */
    suspend fun open(password: String?): PdfOpening
}

/** The platform's way to choose a PDF; answers `null` when the user chose none. */
fun interface PdfPicker {
    suspend fun pick(): PdfSource?
}

/**
 * A made-up document for the desktop, the screenshots and the tests: a handbook of a dozen
 * upright pages and one lying on its side, each a few lines of text. [pictures] draws a part of
 * a page (the desktop does with Skia, from [lines]); the tests leave the paper empty.
 *
 * Its text is set in cells [Line.advance] wide, whatever the letter, so that the place of a
 * word is known without a font: [search] and whoever draws the page agree on it.
 */
class SamplePdf(
    override val name: String = "kpui handbook.pdf",
    val pageCount: Int = 12,
    override val searchable: Boolean = true,
    private val pictures: (SamplePdf, Int, Rect) -> ImageRequest = { document, page, region -> NoPicture(document.id, page, region) },
) : PdfDocument {
    /** A line of a page: [text] from [x], [y] (its top left corner) in letters [size] points high. */
    data class Line(val text: String, val x: Float, val y: Float, val size: Float) {
        /** How far one letter moves the next. */
        val advance: Float get() = size * 0.6f
    }

    override val id: String = "sample:$name:$pageCount"

    override val pages: List<PdfPage> = List(pageCount) { if (it == LANDSCAPE) PdfPage(842f, 595f) else PdfPage(595f, 842f) }

    var closed = false
        private set

    /** The searches asked for, for the tests. */
    val searched = ArrayList<String>()

    override fun tile(page: Int, region: Rect): ImageRequest = pictures(this, page, region)

    /** The text of [page]: a heading, paragraphs, and the page's number at its foot. */
    fun lines(page: Int): List<Line> {
        val size = pages[page]
        // The first page introduces the handbook; the chapters after it take turns.
        val chapter = if (page == 0) 0 else 1 + (page - 1) % TITLES.size
        val body = TEXTS[chapter]
        val lines = ArrayList<Line>()
        lines.add(Line(if (page == 0) "The kpui handbook" else "Chapter $page: ${TITLES[chapter - 1]}", 56f, 64f, 22f))
        var y = 120f
        for (paragraph in body) {
            // Broken into lines that fit the page, as a typesetter would.
            val perLine = ((size.width - 112f) / (11f * 0.6f)).toInt()
            var line = ""
            for (word in paragraph.split(' ')) {
                if (line.isNotEmpty() && line.length + 1 + word.length > perLine) {
                    lines.add(Line(line, 56f, y, 11f))
                    y += 17f
                    line = word
                } else {
                    line = if (line.isEmpty()) word else "$line $word"
                }
            }
            if (line.isNotEmpty()) {
                lines.add(Line(line, 56f, y, 11f))
                y += 17f
            }
            y += 12f
        }
        lines.add(Line("${page + 1}", size.width / 2f - 4f, size.height - 48f, 10f))
        return lines
    }

    /**
     * The first page's links: each chapter's name in its list of chapters leads to the
     * chapter's first page, and the project's address out of the document.
     */
    override suspend fun links(page: Int): List<PdfLink> = pageLinks(page)

    /** The links of [page], for whoever draws it to show them as links. */
    fun pageLinks(page: Int): List<PdfLink> {
        if (page != 0) return emptyList()
        val found = ArrayList<PdfLink>()
        for (line in lines(0)) {
            for ((chapter, title) in TITLES.withIndex()) {
                val at = line.text.indexOf(title)
                if (at >= 0 && chapter + 1 < pageCount) found.add(PdfLink.ToPage(listOf(box(line, at, title.length)), chapter + 1))
            }
            val at = line.text.indexOf(SITE)
            if (at >= 0) found.add(PdfLink.ToAddress(listOf(box(line, at, SITE.length)), "https://$SITE/"))
        }
        return found
    }

    private fun box(line: Line, at: Int, length: Int): Rect = Rect(line.x + at * line.advance, line.y, length * line.advance, line.size * 1.3f)

    override suspend fun search(text: String): List<PdfMatch> {
        searched.add(text)
        if (!searchable || text.isEmpty()) return emptyList()
        val found = ArrayList<PdfMatch>()
        for (page in pages.indices) {
            for (line in lines(page)) {
                var at = line.text.indexOf(text, ignoreCase = true)
                while (at >= 0) {
                    found.add(PdfMatch(page, listOf(box(line, at, text.length))))
                    at = line.text.indexOf(text, at + text.length, ignoreCase = true)
                }
            }
        }
        return found
    }

    override fun close() {
        closed = true
    }

    /** A page without a picture: the reader shows its paper. */
    private class NoPicture(id: String, page: Int, region: Rect) : ImageRequest() {
        override val key: Any = Triple(id, page, region)
        override suspend fun load(width: Int, height: Int): Image? = null
    }

    companion object {
        /** The page that lies on its side, where the document has that many. */
        const val LANDSCAPE = 4

        /** The project's site, which the first page links to. */
        private const val SITE = "est2374.github.io/kpui"

        /** The chapters' headings; [TEXTS] holds the introduction and then a text for each. */
        private val TITLES = listOf("Views and state", "Layout and text", "Lists and images")

        private val TEXTS = listOf(
            listOf(
                "kpui is a UI framework for Kotlin: one tree of elements, drawn by the framework itself on the desktop, on Android and in the browser.",
                "This handbook walks through its parts in the order an app meets them. Every chapter stands for itself; read the ones you need.",
                "The chapters:",
                "Views and state",
                "Layout and text",
                "Lists and images",
                "More on $SITE",
            ),
            listOf(
                "A view renders a tree of elements whenever its state changed. An unchanged view is not rendered again; the framework keeps its elements, their layout and what they painted.",
                "State lives in the view or in an entity beside it. Assigning it is all it takes: the views that read it are drawn again.",
                "Elements are cheap. Build them anew on every render and let the framework find out what stayed the same.",
            ),
            listOf(
                "Layout is flexbox: rows and columns, gaps, growing and shrinking, and wrapping where a row is full.",
                "Text is shaped by the platform and laid out by kpui, so that a caret, a selection and a line break are the same on every platform.",
            ),
            listOf(
                "A list builds only the rows in view. Give its items keys, so that the list follows them when the data changes.",
                "Images load at the size they are shown at and are kept until memory runs short. A page of this handbook is such an image.",
                "Zooming a page asks for a sharper picture of it, which replaces the first once it has come.",
            ),
        )
    }
}
