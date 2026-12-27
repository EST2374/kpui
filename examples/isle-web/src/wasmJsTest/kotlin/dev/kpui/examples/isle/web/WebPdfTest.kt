package dev.kpui.examples.isle.web

import dev.kpui.*
import dev.kpui.examples.apps.pdf.PdfDocument
import dev.kpui.examples.apps.pdf.PdfLink
import dev.kpui.examples.apps.pdf.PdfModel
import dev.kpui.examples.apps.pdf.PdfOpening
import dev.kpui.examples.apps.pdf.PdfView
import dev.kpui.web.BrowserRenderer
import dev.kpui.web.BrowserWindow
import kotlinx.coroutines.await
import kotlinx.coroutines.test.runTest
import kotlin.js.Promise
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Real PDFs in the page: read and drawn by PDF.js in the browser that runs the test. The
 * documents are in the tests' `pdfs` folder, with the script that wrote them.
 */
class WebPdfTest {
    private val pdfs = WebPdfs("/kpui-page/")

    private suspend fun open(name: String, password: String? = null, change: (JsAny) -> JsAny = { it }): PdfOpening =
        pdfs.source(name) { change(fetched("/kpui-page/pdfs/$name").await()) }.open(password)

    private suspend fun handbook(): PdfDocument = assertIs<PdfOpening.Opened>(open("handbook.pdf")).document

    /** A page's picture, a pixel to a point. */
    private class Picture(val image: Image) {
        private val pixels = image.platformImage as ByteArray

        private fun channel(x: Int, y: Int, which: Int): Int = pixels[(y * image.width + x) * 4 + which].toInt() and 0xff

        /** How many pixels of the box are darker than paper can be. */
        fun ink(left: Float, top: Float, width: Float, height: Float): Int {
            var count = 0
            for (y in top.toInt().coerceAtLeast(0) until (top + height).toInt().coerceAtMost(image.height))
                for (x in left.toInt().coerceAtLeast(0) until (left + width).toInt().coerceAtMost(image.width))
                    if (channel(x, y, 0) + channel(x, y, 1) + channel(x, y, 2) < 450) count++
            return count
        }

        fun ink(box: Rect): Int = ink(box.x, box.y, box.width, box.height)

        fun isBlue(left: Float, top: Float, width: Float, height: Float): Boolean {
            for (y in top.toInt() until (top + height).toInt()) for (x in left.toInt() until (left + width).toInt())
                if (channel(x, y, 2) > channel(x, y, 0) + 80) return true
            return false
        }
    }

    private suspend fun PdfDocument.shown(page: Int): Picture {
        val size = pages[page]
        return Picture(checkNotNull(picture(page).load(size.width.toInt(), size.height.toInt())))
    }

    @Test
    fun aDocumentHasItsPagesAsTheyShow() = runTest {
        val document = handbook()
        // A4, A4, A4 on its side, Letter, and an upright A4 that the document turns.
        assertEquals(listOf(595 to 842, 595 to 842, 842 to 595, 612 to 792, 842 to 595), document.pages.map { it.width.roundToInt() to it.height.roundToInt() })
        assertEquals("handbook.pdf", document.name)
        assertTrue(document.searchable)
        assertTrue(document.id.length > 10, document.id)
        // Where it was left is found again under any name.
        val again = assertIs<PdfOpening.Opened>(pdfs.source("copy.pdf") { fetched("/kpui-page/pdfs/handbook.pdf").await() }.open(null)).document
        assertEquals(document.id, again.id)
        document.close()
        again.close()
    }

    @Test
    fun aPageIsDrawnWholeAndInParts() = runTest {
        val document = handbook()
        val page = document.shown(0)
        assertTrue(abs(page.image.width - 595) <= 2 && abs(page.image.height - 842) <= 2, "${page.image.width} x ${page.image.height}")
        // The title in a font the document does not bring, on white paper, and a link in blue.
        assertTrue(page.ink(56f, 58f, 250f, 26f) > 500, "${page.ink(56f, 58f, 250f, 26f)}")
        assertEquals(0, page.ink(0f, 0f, 50f, 50f))
        assertEquals(0, page.ink(330f, 58f, 250f, 26f))
        assertTrue(page.isBlue(56f, 288f, 100f, 14f))

        // Its top left corner at twice the size, as a zoomed page asks for it.
        val part = Picture(checkNotNull(document.tile(0, Rect(0f, 0f, 0.5f, 0.25f)).load(595, 421)))
        assertTrue(abs(part.image.width - 595) <= 2 && abs(part.image.height - 421) <= 2, "${part.image.width} x ${part.image.height}")
        assertTrue(part.ink(112f, 116f, 480f, 52f) > 2000, "${part.ink(112f, 116f, 480f, 52f)}")
        assertEquals(0, part.ink(0f, 0f, 100f, 100f))

        // More than the page's memory can hold is drawn smaller, in the same shape.
        val huge = checkNotNull(document.picture(0).load(5950, 8420))
        assertTrue(huge.width * huge.height <= 8_100_000, "${huge.width} x ${huge.height}")
        assertEquals(595f / 842f, huge.width.toFloat() / huge.height, 0.01f)
        document.close()
    }

    @Test
    fun aSearchFindsWordsWhereTheyStand() = runTest {
        val document = handbook()
        val all = document.search("LIGHTHOUSE")
        // Four chapters and a sentence on the first page, twelve lines on each of the others.
        assertEquals(listOf(5, 12, 12, 12, 12), (0..4).map { page -> all.count { it.page == page } })
        for (page in 0..4) {
            val picture = document.shown(page)
            for (match in all.filter { it.page == page }) {
                val box = match.boxes.single()
                assertTrue(picture.ink(box) > 40, "page $page, $box: ${picture.ink(box)}")
                // Around the word and not around its line: ten letters of 12 points.
                assertTrue(maxOf(box.width, box.height) in 40f..70f && minOf(box.width, box.height) in 8f..18f, "page $page, $box")
            }
        }
        // The turned page's lines run down it.
        assertTrue(all.last().boxes.single().let { it.height > it.width })

        // A word the document draws in two pieces, and a line on its side.
        val split = document.search("beacon").single()
        assertEquals(1, split.page)
        assertEquals(56f, split.boxes.single().x, 1.5f)
        assertEquals(34f, split.boxes.single().width, 4f)
        assertEquals(842f - 300f, split.boxes.single().let { it.y + it.height }, 6f)
        assertTrue(document.search("lantern").single().boxes.single().let { it.height > 2 * it.width })

        // Over the end of a line: a box on each.
        val lines = document.search("fills.  Line 2 of page 2").single().boxes
        assertEquals(2, lines.size)
        assertTrue(lines[1].y > lines[0].y + 10 && lines[1].x < lines[0].x, "$lines")

        assertEquals(emptyList(), document.search("submarine"))
        assertEquals(emptyList(), document.search("  "))
        document.close()
    }

    @Test
    fun linksLeadToPagesAndOut() = runTest {
        val document = handbook()
        val links = document.links(0)
        assertEquals(listOf(1, 2, 3, 4), links.filterIsInstance<PdfLink.ToPage>().map { it.page })
        assertEquals(listOf("https://est2374.github.io/kpui/"), links.filterIsInstance<PdfLink.ToAddress>().map { it.address })
        // Each lies on its words: the chapters one below the other, the address under them.
        val picture = document.shown(0)
        for (link in links) assertTrue(picture.ink(link.boxes.single()) > 100, "${link.boxes}")
        assertTrue(links[0].contains(100f, 115f) && !links[0].contains(100f, 137f) && links[1].contains(100f, 137f))
        assertTrue(links[4].contains(100f, 295f))
        assertEquals(emptyList(), document.links(1))
        document.close()
    }

    @Test
    fun aLockedDocumentOpensWithItsPassword() = runTest {
        assertEquals(PdfOpening.Locked, open("locked.pdf"))
        assertEquals(PdfOpening.Locked, open("locked.pdf", "wrong"))
        val document = assertIs<PdfOpening.Opened>(open("locked.pdf", "kpui")).document
        assertEquals(5, document.pages.size)
        assertTrue(document.shown(0).ink(56f, 58f, 250f, 26f) > 500)
        assertEquals(53, document.search("lighthouse").size)
        document.close()
    }

    @Test
    fun whatIsNoPdfSaysSo() = runTest {
        for (change in listOf(::cutShort, ::otherText)) {
            val failed = assertIs<PdfOpening.Failed>(open("handbook.pdf", change = change))
            assertEquals("It is not a PDF, or it is damaged.", failed.reason)
        }
    }

    /** Waits until [done], for as long as a slow machine may take to load the reader. */
    private suspend fun until(what: String, done: () -> Boolean) {
        repeat(200) {
            if (done()) return
            pause(50).await<JsAny?>()
        }
        error("Waited in vain: $what (${darkPixels("pdf-test", 0, 0, 400, 700)} dark pixels, ${darkPixels("pdf-test", 40, 90, 320, 60)} in the title)")
    }

    // The page's title, in the upper part of a page that fills the window's width.
    private fun titleShows(): Boolean = darkPixels("pdf-test", 40, 90, 320, 60) > 100

    @Test
    fun aDroppedFileShowsInTheReader() = runTest {
        val bytes = bytesIn(fetched("/kpui-page/pdfs/handbook.pdf").await())
        val model = PdfModel(null, SettingsStore.inMemory(), fromFile = pdfs::source)
        makeCanvas("pdf-test")
        val host = BrowserWindow.open("pdf-test", loadFonts("/kpui-page/"), renderer = BrowserRenderer.Cpu) { PdfView(model) }
        val window = host.window
        try {
            model.start()
            until("the empty reader") { window.shows("No document open") }
            // A note and a document: the document is meant.
            val dropped = listOf(PickedFile("note.txt", 4) { ByteArray(4) }, PickedFile("handbook.pdf", bytes.size.toLong()) { bytes })
            assertTrue(window.dropFiles(200f, 350f, emptyList(), files = dropped))
            until("the document") { window.shows("handbook.pdf") && window.shows("1 / 5") }
            until("its first page") { titleShows() }

            assertTrue(window.dropFiles(200f, 350f, emptyList(), files = dropped.take(1)))
            until("what is no document") { window.shows("It is not a PDF, or it is damaged.") }
        } finally {
            model.release()
            host.close()
            removeCanvas("pdf-test")
        }
    }

    @Test
    fun aPdfOfAFolderOpensOverTheFiles() = runTest {
        val folders = diskFolders()
        // Only Chromium's browsers give a page a folder that it finds again; the others' is chosen anew at each visit.
        if (!folders.canPick()) return@runTest
        val folder = emptyFolder("pdf-test").await<JsAny>()
        folders.writeBlob(folder, "handbook.pdf", blobOf(fetched("/kpui-page/pdfs/handbook.pdf").await())).await<JsAny?>()
        folders.keep("files", folder).await<JsAny?>()
        val page = FilesPage(folders, pdfs)
        makeCanvas("pdf-test")
        val host = BrowserWindow.open("pdf-test", loadFonts("/kpui-page/"), renderer = BrowserRenderer.Cpu) { page }
        val window = host.window
        try {
            page.start()
            until("the folder's files") { window.shows("handbook.pdf") }
            window.clickText("handbook.pdf")
            until("the reader") { window.shows("1 / 5") }
            until("its first page") { titleShows() }
            window.click("close")
            until("the files again") { !window.shows("1 / 5") && window.shows("Recent files") }
        } finally {
            host.close()
            removeCanvas("pdf-test")
        }
    }
}

private fun fetched(url: String): Promise<JsAny> = js("fetch(url).then(answer => answer.arrayBuffer()).then(bytes => new Uint8Array(bytes))")

/** The beginning of a document, and then anything. */
private fun cutShort(bytes: JsAny): JsAny = js("bytes.fill(7, 700)")

private fun otherText(bytes: JsAny): JsAny = js("new TextEncoder().encode('This is a text file with a wrong name. '.repeat(20))")

private fun bytesIn(array: JsAny): ByteArray = ByteArray(lengthOf(array)) { byteAt(array, it) }

private fun lengthOf(array: JsAny): Int = js("array.length")

private fun byteAt(array: JsAny, index: Int): Byte = js("array[index] << 24 >> 24")

private fun blobOf(bytes: JsAny): JsAny = js("new Blob([bytes])")

private fun makeCanvas(id: String) {
    js(
        """{
            const canvas = document.createElement('canvas');
            canvas.id = id;
            canvas.style.cssText = 'display: block; width: 400px; height: 700px;';
            const box = document.createElement('div');
            box.appendChild(canvas);
            document.body.appendChild(box);
        }""",
    )
}

private fun removeCanvas(id: String) { js("document.getElementById(id).parentElement.remove()") }

/** How many pixels of a part of the canvas, in its own pixels, are dark as letters are. */
private fun darkPixels(id: String, left: Int, top: Int, width: Int, height: Int): Int = js(
    """(() => {
        const canvas = document.getElementById(id), scale = canvas.width / 400;
        const data = canvas.getContext('2d').getImageData(left * scale, top * scale, width * scale, height * scale).data;
        let dark = 0;
        for (let at = 0; at < data.length; at += 4) if (data[at] + data[at + 1] + data[at + 2] < 450) dark++;
        return dark;
    })()""",
)
