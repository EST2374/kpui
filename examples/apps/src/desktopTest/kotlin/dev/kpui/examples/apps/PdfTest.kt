package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.pdf.PdfLink
import dev.kpui.examples.apps.pdf.PdfModel
import dev.kpui.examples.apps.pdf.PdfOpening
import dev.kpui.examples.apps.pdf.PdfPage
import dev.kpui.examples.apps.pdf.PdfPicker
import dev.kpui.examples.apps.pdf.PdfScreen
import dev.kpui.examples.apps.pdf.PdfSource
import dev.kpui.examples.apps.pdf.PdfStatus
import dev.kpui.examples.apps.pdf.PdfView
import dev.kpui.examples.apps.pdf.SamplePdf
import dev.kpui.examples.apps.pdf.WHOLE_PAGE
import dev.kpui.examples.apps.pdf.fitted
import dev.kpui.examples.apps.pdf.pdfThemes
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * W7 of APPS-ROADMAP.md: the PDF reader turns pages, jumps to one by its number or from the
 * overview, remembers where a document was left, searches the text where there is one, and
 * says so plainly when a document is locked or cannot be read. The document is a made-up one
 * ([SamplePdf]) without pictures: the pages are their paper.
 */
class PdfTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private class Opened(val window: HeadlessWindow, val model: PdfModel, val view: PdfView)

    private fun open(
        source: PdfSource? = PdfSource { PdfOpening.Opened(SamplePdf()) },
        settings: SettingsStore = SettingsStore.inMemory(),
        picker: PdfPicker? = null,
        openAddress: ((String) -> Unit)? = null,
        scale: Float = 1f,
    ): Opened {
        val model = PdfModel(source, settings, picker, openAddress)
        val view = PdfView(model, pdfThemes(ThemeMode.Light))
        val window = HeadlessWindow(390, 800, scale, clock = VirtualClock()) { view }
        host = window
        model.start()
        window.settle()
        return Opened(window, model, view)
    }

    private fun HeadlessWindow.slide() {
        advance(Nav.SLIDE_MILLIS.toLong())
        renderFrame()
    }

    @Test
    fun linksLeadToAPageOrOutAfterAYes() {
        val document = SamplePdf()
        val left = ArrayList<String>()
        val (window, model) = open(PdfSource { PdfOpening.Opened(document) }, openAddress = { left.add(it) }).let { it.window to it.model }
        val links = document.pageLinks(0)
        assertEquals(listOf(1, 2, 3), links.filterIsInstance<PdfLink.ToPage>().map { it.page }, "the chapters' names")
        val site = links.filterIsInstance<PdfLink.ToAddress>().single()
        assertEquals("https://est2374.github.io/kpui/", site.address)
        assertEquals(links.size, model.linksOn(0).size, "the links of the page shown are read")

        // Where a point of the first page lies on the screen.
        fun at(x: Float, y: Float): Pair<Float, Float> {
            val area = window.boundsOf("links")
            val page = document.pages[0]
            val paper = fitted(page, area.width, area.height)
            val scale = paper.width / page.width
            return area.x + paper.x + x * scale to area.y + paper.y + y * scale
        }
        fun tap(link: PdfLink) {
            val box = link.boxes.first()
            val (x, y) = at(box.x + box.width / 2f, box.y + box.height / 2f)
            window.click(x, y)
            window.settle()
        }

        // A chapter's name leads to its page.
        tap(links.filterIsInstance<PdfLink.ToPage>()[1])
        assertEquals(2, model.page)
        assertTrue(window.shows("3 / 12"))
        model.show(0)
        window.settle()

        // An address out of the document says where it goes and waits for a yes.
        tap(site)
        window.advance(400)
        window.renderFrame()
        assertEquals(site.address, model.leaving)
        assertTrue(window.shows("Open this link?") && window.shows(site.address))
        assertEquals(emptyList(), left)
        window.click("confirm-cancel")
        window.settle()
        assertNull(model.leaving)
        assertEquals(emptyList(), left)
        tap(site)
        window.advance(400)
        window.renderFrame()
        window.click("confirm-action")
        window.settle()
        assertEquals(listOf(site.address), left)
        assertNull(model.leaving)

        // Back closes the question; a tap beside the links is the page's own.
        tap(site)
        assertTrue(model.back())
        assertNull(model.leaving)
        val (x, y) = at(300f, 700f)
        window.click(x, y)
        window.settle()
        assertEquals(0, model.page)
        assertNull(model.leaving)

        // Only web and mail addresses leave the document.
        model.follow(PdfLink.ToAddress(emptyList(), "file:///data/data/secret"))
        model.follow(PdfLink.ToAddress(emptyList(), "intent://open#Intent;end"))
        assertNull(model.leaving)
        model.follow(PdfLink.ToAddress(emptyList(), "mailto:someone@example.org"))
        assertEquals("mailto:someone@example.org", model.leaving)
    }

    @Test
    fun withoutAWayOutLinksStayInTheDocument() {
        val document = SamplePdf()
        val (window, model) = open(PdfSource { PdfOpening.Opened(document) }).let { it.window to it.model }
        model.follow(document.pageLinks(0).filterIsInstance<PdfLink.ToAddress>().single())
        assertNull(model.leaving, "no platform to open it with: nothing to ask")
        model.follow(document.pageLinks(0).filterIsInstance<PdfLink.ToPage>().first())
        window.settle()
        assertEquals(1, model.page)
    }

    @Test
    fun aDocumentOpensAtItsFirstPageAndTurns() {
        val (window, model) = open().let { it.window to it.model }
        assertTrue(window.shows("kpui handbook.pdf"))
        assertTrue(window.shows("1 / 12"))
        window.click("next-page")
        window.settle()
        assertTrue(window.shows("2 / 12"))
        window.click("previous-page")
        window.click("previous-page") // at the first page the button is dead
        window.settle()
        assertEquals(0, model.page)
        model.show(99)
        window.settle()
        assertTrue(window.shows("12 / 12"), "a page past the end is the last")
        window.click("next-page")
        assertEquals(11, model.page)
    }

    @Test
    fun aDocumentOpensWhereItWasLeft() {
        val settings = SettingsStore.inMemory()
        val first = open(settings = settings)
        first.model.show(5)
        first.window.dispose()

        val again = open(settings = settings)
        assertEquals(5, again.model.page)
        assertTrue(again.window.shows("6 / 12"))
        again.window.dispose()

        // Another document starts at its own beginning, and a shorter one never past its end.
        val other = open(PdfSource { PdfOpening.Opened(SamplePdf("Invoice.pdf", pageCount = 2)) }, settings)
        assertEquals(0, other.model.page)
        other.window.dispose()
        settings.setLines("places", listOf("30\t${SamplePdf().id}"))
        assertEquals(11, open(settings = settings).model.page)
    }

    @Test
    fun thePageNumberOpensAJumpByNumber() {
        val (window, model) = open().let { it.window to it.model }
        window.click("page-number")
        window.settle()
        assertTrue(window.shows("Go to page"))
        model.jumpText = "13"
        window.settle()
        assertTrue(window.shows("This document has 12 pages."))
        assertNull(model.jumpTarget)
        model.jump()
        assertTrue(model.jumping, "a page that is none keeps the dialog")
        model.jumpText = "7"
        window.settle()
        window.click("jump")
        window.settle()
        assertFalse(model.jumping)
        assertEquals(6, model.page)
        assertTrue(window.shows("7 / 12"))
    }

    @Test
    fun allPagesShowSmallAndATapGoesThere() {
        // As sharp as a phone: with one point each to a pixel, no stroke of Windows' small "1" fills one.
        val (window, model) = open(scale = 3f).let { it.window to it.model }
        window.click("all-pages")
        window.slide()
        assertEquals(PdfScreen.Pages, model.nav.top)
        assertTrue(window.shows("Pages"))
        // The number of the page one comes from, on the accent's wash, in the text's colour.
        val number = window.find(within = "tile-0") { it.text == "1" }.last()
        assertTrue(window.drawsNearly(rgb(0x111111), number.bounds), "the chosen page's number can be read")
        window.click("tile-7")
        window.slide()
        assertEquals(PdfScreen.Reader, model.nav.top)
        assertEquals(7, model.page)
        assertTrue(window.shows("8 / 12"))
    }

    @Test
    fun theSearchMarksWhatItFindsAndWalksThroughIt() {
        val sample = SamplePdf()
        val (window, model) = open(PdfSource { PdfOpening.Opened(sample) }).let { it.window to it.model }
        window.click("search")
        window.settle()
        assertTrue(model.searching)

        model.search("LIST")
        window.settle()
        assertEquals(emptyList<String>(), sample.searched, "the document is read a moment after the last key")
        assertTrue(window.shows("…"))
        window.advance(PdfModel.SEARCH_DELAY_MILLIS + 10)
        window.renderFrame()
        assertEquals(listOf("LIST"), sample.searched)
        val matches = model.matches!!
        assertTrue(matches.size > 2, "the handbook speaks of lists on several pages")
        assertEquals(matches.first().page, model.page, "the reader goes to the first place")
        assertTrue(window.shows("1 of ${matches.size}"))
        assertEquals(matches.count { it.page == model.page }, model.matchesOn(model.page).size)

        window.click("match-next")
        window.settle()
        assertEquals(1, model.found)
        assertEquals(matches[1].page, model.page)
        window.click("match-previous")
        window.click("match-previous")
        window.settle()
        assertEquals(matches.lastIndex, model.found, "back from the first is the last")
        assertEquals(matches.last().page, model.page)

        model.search("zebra")
        window.advance(PdfModel.SEARCH_DELAY_MILLIS + 10)
        window.renderFrame()
        assertTrue(window.shows("None"))

        window.click("search-close")
        window.settle()
        assertFalse(model.searching)
        assertNull(model.matches)
        assertEquals("", model.query)
    }

    @Test
    fun aSearchStartsFromThePageShown() {
        val sample = SamplePdf()
        val (window, model) = open(PdfSource { PdfOpening.Opened(sample) }).let { it.window to it.model }
        model.show(6)
        model.openSearch()
        model.search("list")
        window.advance(PdfModel.SEARCH_DELAY_MILLIS + 10)
        val matches = model.matches!!
        assertTrue(matches.first().page < 6)
        assertTrue(model.match!!.page >= 6)
        assertEquals(matches.indexOfFirst { it.page >= 6 }, model.found)
    }

    @Test
    fun aPhoneThatCannotReadTextSaysSo() {
        val sample = SamplePdf(searchable = false)
        val (window, model) = open(PdfSource { PdfOpening.Opened(sample) }).let { it.window to it.model }
        window.click("search")
        window.settle()
        assertTrue(window.shows("Searching the text needs Android 15."))
        window.click("search-close")
        assertFalse(model.searching)
    }

    @Test
    fun aLockedDocumentAsksForItsPassword() {
        val source = PdfSource { password -> if (password == "open sesame") PdfOpening.Opened(SamplePdf()) else PdfOpening.Locked }
        val (window, model) = open(source).let { it.window to it.model }
        assertTrue(window.shows("This document is locked"))
        assertTrue(window.shows("It opens with its password."))
        model.unlock("")
        assertIs<PdfStatus.Locked>(model.status, "no password is no try")
        model.unlock("guess")
        window.settle()
        assertTrue(window.shows("That password did not open it."))
        model.unlock("open sesame")
        window.settle()
        assertTrue(window.shows("1 / 12"))
    }

    @Test
    fun whatCannotBeOpenedSaysWhy() {
        val failed = open(PdfSource { PdfOpening.Failed("It is not a PDF.") })
        assertTrue(failed.window.shows("This document cannot be opened"))
        assertTrue(failed.window.shows("It is not a PDF."))
        failed.window.dispose()

        val broken = open(PdfSource { throw java.io.IOException("EBADF") })
        assertTrue(broken.window.shows("It could not be read."))
        assertFalse(broken.window.shows("EBADF"))
        broken.window.dispose()

        val empty = open(PdfSource { PdfOpening.Opened(SamplePdf(pageCount = 0)) })
        assertTrue(empty.window.shows("It has no pages."))
    }

    @Test
    fun startedByItselfItOffersToChooseADocument() {
        var picks = 0
        val picker = PdfPicker {
            picks++
            if (picks == 1) null else PdfSource { PdfOpening.Opened(SamplePdf("Ticket.pdf", pageCount = 1)) }
        }
        val (window, model) = open(source = null, picker = picker).let { it.window to it.model }
        assertTrue(window.shows("No document open"))
        window.click("pick")
        window.settle()
        assertIs<PdfStatus.Empty>(model.status, "the picker left without a choice")
        window.click("pick")
        window.settle()
        assertTrue(window.shows("Ticket.pdf"))
        assertTrue(window.shows("1 / 1"))
    }

    @Test
    fun anotherDocumentTakesThePlaceOfTheOpenOne() {
        val first = SamplePdf()
        val (window, model) = open(PdfSource { PdfOpening.Opened(first) }).let { it.window to it.model }
        model.show(3)
        model.openSearch()
        model.openPages()
        window.slide()
        model.open(PdfSource { PdfOpening.Opened(SamplePdf("Invoice.pdf", pageCount = 2)) })
        window.slide()
        assertTrue(first.closed)
        assertEquals(PdfScreen.Reader, model.nav.top)
        assertFalse(model.searching)
        assertTrue(window.shows("Invoice.pdf"))
        assertTrue(window.shows("1 / 2"))

        val second = model.document as SamplePdf
        model.release()
        assertTrue(second.closed)
    }

    @Test
    fun aDroppedFileOpensWhereThePlatformReadsFiles() {
        val read = ArrayList<String>()
        val model = PdfModel(null, SettingsStore.inMemory(), fromFile = { file ->
            read += file.name
            PdfSource { if (file.name.endsWith(".pdf", ignoreCase = true)) PdfOpening.Opened(SamplePdf(file.name, pageCount = 2)) else PdfOpening.Failed("It is not a PDF.") }
        })
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { PdfView(model, pdfThemes(ThemeMode.Light)) }
        host = window
        model.start()
        window.settle()
        fun file(name: String) = PickedFile(name, 3) { ByteArray(3) }
        // Of several the document is meant, wherever it is among them.
        assertTrue(window.window.dropFiles(195f, 400f, emptyList(), files = listOf(file("note.txt"), file("Ticket.PDF"), file("other.pdf"))))
        window.settle()
        assertEquals(listOf("Ticket.PDF"), read)
        assertTrue(window.shows("Ticket.PDF"))
        assertTrue(window.shows("1 / 2"))
        // What is none says so itself, in place of a drop that does nothing.
        assertTrue(window.window.dropFiles(195f, 400f, emptyList(), files = listOf(file("note.txt"))))
        window.settle()
        assertTrue(window.shows("It is not a PDF."))

        // A reader that is not given files leaves them to whatever is around it.
        val other = open()
        assertFalse(other.model.takesFiles)
        assertFalse(other.window.window.dropFiles(195f, 400f, emptyList(), files = listOf(file("Ticket.pdf"))))
        window.dispose()
    }

    @Test
    fun insideAnotherAppItsBarLeadsBackThere() {
        var closed = 0
        val model = PdfModel(PdfSource { PdfOpening.Opened(SamplePdf()) }, SettingsStore.inMemory())
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { PdfView(model, pdfThemes(ThemeMode.Light), onClose = { closed++ }) }
        host = window
        model.start()
        window.settle()
        assertTrue(window.shows("kpui handbook.pdf"))
        window.click("back")
        assertEquals(1, closed)
        // Its own pages keep their own way back.
        model.openPages()
        window.slide()
        window.click("pages-back")
        window.slide()
        assertEquals(PdfScreen.Reader, model.nav.top)
        assertEquals(1, closed)

        val alone = open()
        assertTrue(runCatching { alone.window.boundsOf("back") }.isFailure, "by itself the reader has nowhere to go back to")
        window.dispose()
    }

    // Lets the pictures asked for load: the loader works off the UI thread.
    private fun HeadlessWindow.loaded() {
        awaitUntil {
            renderFrame()
            Kpui.images.pendingCount == 0
        }
        renderFrame()
    }

    // Two taps of a finger, as a phone sends them, and the zoom they start glided to its end.
    private fun HeadlessWindow.doubleTap(x: Float, y: Float) {
        repeat(2) {
            renderFrame()
            val t = timeNanos / 1_000_000L
            window.touchDown(0, x, y, t)
            window.touchUp(0, x, y, t + 40)
            advance(50)
        }
        renderFrame()
        advance(1000)
    }

    @Test
    fun aPageIsDrawnAtTheSizeItShowsAtUprightAndOnItsSide() {
        val asked = ArrayList<Pair<Int, Int>>()
        Kpui.images.clear()
        val sample = SamplePdf(name = "turned.pdf", pictures = { document, page, region ->
            object : ImageRequest() {
                override val key: Any = Triple(document.id, page, region)
                override suspend fun load(width: Int, height: Int): Image? {
                    if (page == 0 && region == WHOLE_PAGE) asked.add(width to height)
                    return null
                }
            }
        })
        val opened = open(PdfSource { PdfOpening.Opened(sample) })
        val window = opened.window
        window.loaded()
        // On its side the page is as high as the screen and far narrower than it. Asked for the
        // whole box, it came several times too large, and shown that much smaller upright again
        // its letters broke up.
        Kpui.images.clear()
        window.resize(800, 390)
        window.loaded()
        val page = sample.pages[0]
        assertTrue(asked.size >= 2, "$asked")
        for ((width, height) in asked) {
            assertTrue(abs(width.toFloat() / height - page.width / page.height) < 0.02f, "the page's shape, not the box's: $asked")
        }
        assertTrue(asked.last().second <= 390, "no higher than the screen on its side: $asked")
    }

    @Test
    fun aZoomedPageIsTiledWhereItIsSeen() {
        val asked = ArrayList<Pair<Int, Rect>>()
        // What is drawn, not what is made: a tile out of view is an element, but loads nothing.
        Kpui.images.clear()
        val sample = SamplePdf(name = "tiles.pdf", pictures = { document, page, region ->
            object : ImageRequest() {
                override val key: Any = Triple(document.id, page, region)
                override suspend fun load(width: Int, height: Int): Image? {
                    asked.add(page to region)
                    return null
                }
            }
        })
        val opened = open(PdfSource { PdfOpening.Opened(sample) })
        val window = opened.window
        window.loaded()
        assertTrue(0 to WHOLE_PAGE in asked, "the page's picture: $asked")
        assertTrue(asked.all { it.second == WHOLE_PAGE }, "at the screen's size one picture is enough")

        // A double tap near the page's top left corner zooms there; the tiles in view are asked
        // for, the rest of the page is not.
        asked.clear()
        val page = window.boundsOf("pager")
        val x = page.x + page.width * 0.25f
        val y = page.y + page.height * 0.2f
        window.doubleTap(x, y)
        window.loaded()
        val tiles = asked.filter { it.second != WHOLE_PAGE }
        assertTrue(tiles.isNotEmpty(), "tiles in view: $asked")
        assertTrue(tiles.all { it.first == 0 }, "$tiles")
        // The zoom is 2.5, so tiles for 3: five columns of seven rows on this phone's page.
        assertTrue(tiles.all { abs(it.second.width - 1f / 5) < 1e-4f && abs(it.second.height - 1f / 7) < 1e-4f }, "$tiles")
        assertTrue(tiles.size < 35 / 2, "only the tiles in view, not ${tiles.size} of 35")
        assertTrue(tiles.all { it.second.x < 0.6f && it.second.y < 0.6f }, "around the tap: $tiles")

        // A little more zoom is the same step; back at the page's size there are no tiles.
        asked.clear()
        opened.view.sharpen(0, 2.9f)
        window.loaded()
        assertTrue(asked.none { it.second.width != 1f / 5 && it.second != WHOLE_PAGE }, "the same tiles: $asked")
        window.doubleTap(x, y)
        window.renderFrame()
        assertTrue(runCatching { window.boundsOf("tiles") }.isFailure, "no tiles at the page's size")
    }

    @Test
    fun aPageZoomedWithTwoFingersIsTiledToo() {
        val asked = ArrayList<Pair<Int, Rect>>()
        Kpui.images.clear()
        val sample = SamplePdf(name = "pinched.pdf", pictures = { document, page, region ->
            object : ImageRequest() {
                override val key: Any = Triple(document.id, page, region)
                override suspend fun load(width: Int, height: Int): Image? {
                    asked.add(page to region)
                    return null
                }
            }
        })
        val window = open(PdfSource { PdfOpening.Opened(sample) }).window
        window.loaded()
        asked.clear()

        // Two fingers move apart to four times their distance, frame by frame, and lift: the
        // zoom ends where the page is painted large already, unlike a double tap's, which is
        // known before the page has grown.
        val page = window.boundsOf("pager")
        val x = page.x + page.width * 0.25f
        val y = page.y + page.height * 0.2f
        fun now() = window.timeNanos / 1_000_000L
        window.window.touchDown(0, x - 20f, y, now())
        window.window.touchDown(1, x + 20f, y, now())
        for (step in 1..10) {
            window.advance(16)
            window.window.touchMove(0, x - 20f - 6f * step, y, now())
            window.window.touchMove(1, x + 20f + 6f * step, y, now())
            window.renderFrame()
        }
        window.window.touchUp(0, x - 80f, y, now())
        window.window.touchUp(1, x + 80f, y, now())
        window.loaded()
        val tiles = asked.filter { it.second != WHOLE_PAGE }
        assertTrue(tiles.isNotEmpty(), "tiles in view: $asked")
        // Tiles for a zoom of 4, which the steps' sum may miss by a hair: six columns of nine
        // rows, of which those around the fingers load.
        assertTrue(tiles.all { abs(it.second.width - 1f / 6) < 1e-4f && abs(it.second.height - 1f / 9) < 1e-4f }, "$tiles")
        assertTrue(tiles.size < 54 / 2 && tiles.all { it.second.x < 0.6f && it.second.y < 0.6f }, "$tiles")

        // Further in from there, the page painted at its zoom all the while.
        asked.clear()
        window.window.touchDown(0, x - 20f, y, now())
        window.window.touchDown(1, x + 20f, y, now())
        for (step in 1..10) {
            window.advance(16)
            window.window.touchMove(0, x - 20f - step, y, now())
            window.window.touchMove(1, x + 20f + step, y, now())
            window.renderFrame()
        }
        window.window.touchUp(0, x - 30f, y, now())
        window.window.touchUp(1, x + 30f, y, now())
        window.loaded()
        // Half as much again: the reader's most, a zoom of 6.
        val finer = asked.filter { it.second != WHOLE_PAGE }
        assertTrue(finer.isNotEmpty() && finer.all { abs(it.second.width - 1f / 9) < 1e-4f }, "$finer")
    }

    @Test
    fun backClosesWhatIsOpenFromTheTopDown() {
        val (window, model) = open().let { it.window to it.model }
        model.openSearch()
        model.openPages()
        window.slide()
        model.openJump()
        window.slide()
        // The system's back, not the model's: it must find its way there from the first screen too.
        fun back() {
            assertTrue(window.window.handlesBack, "Android asks before it calls")
            assertTrue(window.window.back())
            window.slide()
        }
        back()
        assertFalse(model.jumping)
        assertEquals(PdfScreen.Pages, model.nav.top)
        back()
        assertEquals(PdfScreen.Reader, model.nav.top)
        assertTrue(model.searching)
        back()
        assertFalse(model.searching)
        assertFalse(window.window.handlesBack, "nothing left to close: the app goes")
        assertFalse(window.window.back())
    }

    @Test
    fun aPageLiesAsLargeAsFitsInTheMiddle() {
        val upright = fitted(PdfPage(595f, 842f), 400f, 842f)
        assertEquals(Rect(0f, (842f - 400f * 842f / 595f) / 2f, 400f, 400f * 842f / 595f), upright)
        val lying = fitted(PdfPage(842f, 595f), 842f, 1000f)
        assertEquals(Rect(0f, 202.5f, 842f, 595f), lying)
        assertEquals(Rect(0f, 0f, 0f, 0f), fitted(PdfPage(0f, 0f), 100f, 100f))
    }
}
