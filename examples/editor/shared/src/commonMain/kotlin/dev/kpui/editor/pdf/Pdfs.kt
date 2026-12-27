package dev.kpui.editor.pdf

import dev.kpui.Image
import dev.kpui.Rect
import dev.kpui.decodeImage
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/** The size of a page in points, of which an inch has 72. One that [isTurned] was written lying on its side. */
class PdfPage(val width: Float, val height: Float, internal val isTurned: Boolean = false)

/** A PDF file that was opened. */
interface PdfDocument : AutoCloseable {
    val pages: List<PdfPage>

    /**
     * The [part] of the page numbered [page], from 0 on, as a picture of [width] × [height]
     * pixels. The part is in points from the page's upper left corner. `null` when it cannot be drawn.
     */
    suspend fun draw(page: Int, part: Rect, width: Int, height: Int): Image?

    /** Whether [text] knows what the pages say, so that it can be searched and copied. */
    val tellsText: Boolean get() = false

    /** What the [pages] say, one after the other, a page without text as an empty one. */
    suspend fun text(pages: IntRange): List<PdfText> = pages.map { PdfText(emptyList()) }

    override fun close() {}
}

/**
 * What draws PDF files. kpui has nothing for it; each platform has a program or a library of its
 * own, which who starts the editor hands in.
 */
fun interface Pdfs {
    /** Opens the file that is [bytes]. Throws an [IllegalStateException] that tells the user why it cannot be shown. */
    suspend fun open(bytes: ByteArray): PdfDocument

    companion object {
        /** The largest file that is read as one: all of it is kept while it is open. */
        const val MAX_BYTES: Int = 64 * 1024 * 1024

        /** Whether a file called [name] is one by its ending. */
        fun canRead(name: String): Boolean = name.substringAfterLast('.', "").lowercase() == "pdf"
    }
}

/** What a program printed, and whether it ended well. */
class Printed(val isFine: Boolean, val bytes: ByteArray)

/** Starts programs that take a file from their input and print what they made of it. */
fun interface Converters {
    /**
     * Starts [program] with [arguments], gives it [input] and waits for its end, which comes at
     * the latest after half a minute. With [complaints] what it complains about is in what it
     * printed. `null` when it is not installed.
     */
    suspend fun run(program: String, arguments: List<String>, input: ByteArray, complaints: Boolean): Printed?
}

/** [Pdfs] with the programs of poppler, which nearly every Linux desktop has for its own viewer. */
class PopplerPdfs(private val converters: Converters) : Pdfs {
    override suspend fun open(bytes: ByteArray): PdfDocument {
        val said = converters.run("pdfinfo", listOf("-f", "1", "-l", "$MOST_PAGES", "-"), bytes, complaints = true)
            ?: throw IllegalStateException("To show PDF files the editor needs poppler's programs (pdfinfo and pdftoppm), which are not installed here.")
        val info = said.bytes.decodeToString()
        if (!said.isFine) {
            throw IllegalStateException(if ("password" in info) "The file is locked with a password." else "The file is no PDF, or it is damaged.")
        }
        return Document(bytes, pages(info))
    }

    // Each page is a program of its own that reads the whole file: a few of them keep a machine busy.
    private val room = Semaphore(3)

    private inner class Document(bytes: ByteArray, override val pages: List<PdfPage>) : PdfDocument {
        // Pictures that are kept of its pages name the document, long after it was closed.
        private var bytes: ByteArray? = bytes

        override fun close() {
            bytes = null
        }

        override val tellsText: Boolean get() = true

        // One at a time: the pages somebody looks at are drawn beside it.
        private val reading = Mutex()

        override suspend fun text(pages: IntRange): List<PdfText> {
            val printed = reading.withLock {
                bytes?.let {
                    converters.run(
                        "pdftotext",
                        listOf("-q", "-enc", "UTF-8", "-bbox-layout", "-cropbox", "-f", "${pages.first + 1}", "-l", "${pages.last + 1}", "-", "-"),
                        it, complaints = false,
                    )
                }
            }
            val found = PdfText.pages(printed?.bytes?.decodeToString().orEmpty())
            return pages.mapIndexed { i, _ -> found.getOrNull(i) ?: PdfText(emptyList()) }
        }

        override suspend fun draw(page: Int, part: Rect, width: Int, height: Int): Image? {
            val bytes = bytes ?: return null
            val number = "${page + 1}"
            val x = (part.x * width / part.width).roundToInt()
            val y = (part.y * height / part.height).roundToInt()
            // What lies beside the page would be cut off, and the picture smaller than asked for.
            val wide = max((pages[page].width * width / part.width).roundToInt(), x + width)
            val high = max((pages[page].height * height / part.height).roundToInt(), y + height)
            // The two sizes are asked for by the page's sides as it was written, the part by those it shows.
            val isTurned = pages[page].isTurned
            val drawn = room.withPermit {
                converters.run(
                    "pdftoppm",
                    listOf(
                        "-q", "-png", "-cropbox", "-f", number, "-l", number, "-scale-to-x", "${if (isTurned) high else wide}", "-scale-to-y", "${if (isTurned) wide else high}",
                        "-x", "$x", "-y", "$y", "-W", "$width", "-H", "$height", "-",
                    ),
                    bytes, complaints = false,
                )
            }
            if (drawn == null || drawn.bytes.isEmpty()) return null
            return try {
                decodeImage(drawn.bytes)
            } catch (broken: IllegalArgumentException) {
                null
            }
        }
    }

    internal companion object {
        const val MOST_PAGES = 20_000
        private val SIZE = Regex("^Page +(\\d+) size: +([\\d.]+) x ([\\d.]+) pts.*")
        private val TURN = Regex("^Page +(\\d+) rot: +(\\d+)")

        /** The pages in what `pdfinfo` prints. A page that lies on its side is printed as it was before it was turned. */
        fun pages(info: String): List<PdfPage> {
            val out = ArrayList<PdfPage>()
            for (line in info.lineSequence()) {
                if (!line.startsWith("Page ")) continue
                val size = SIZE.find(line)
                if (size != null) {
                    val width = size.groupValues[2].toFloatOrNull() ?: continue
                    val height = size.groupValues[3].toFloatOrNull() ?: continue
                    // One of no size still has its place among the others.
                    out.add(PdfPage(width.coerceIn(1f, 1e5f), height.coerceIn(1f, 1e5f)))
                } else if (out.isNotEmpty() && TURN.find(line)?.groupValues?.get(2)?.toIntOrNull()?.let { it % 180 == 90 } == true) {
                    out.add(out.removeAt(out.size - 1).let { PdfPage(it.height, it.width, isTurned = true) })
                }
            }
            return out
        }
    }
}
