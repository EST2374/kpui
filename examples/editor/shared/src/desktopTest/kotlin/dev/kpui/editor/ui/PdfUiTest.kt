package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.NioProjectFs
import dev.kpui.editor.pdf.PdfDocument
import dev.kpui.editor.pdf.PdfPage
import dev.kpui.editor.pdf.PdfText
import dev.kpui.editor.pdf.PdfWord
import dev.kpui.editor.pdf.Pdfs
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** PDF files of a project in place of its code: their pages, how large they are, and that nothing is written over them. */
class PdfUiTest {
    private val root = Files.createTempDirectory("kpui-editor-pdf").toFile()
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()

    @AfterTest
    fun reset() {
        host?.dispose()
        root.deleteRecursively()
    }

    private data class Drawn(val page: Int, val part: Rect, val width: Int, val height: Int)

    // Reads what the tests write: a line with a page's size each, and the words on it. A word is
    // 80 points wide, 100 from the one before it, and "/" begins another line.
    private class Paper : Pdfs {
        val drawn = java.util.Collections.synchronizedList(ArrayList<Drawn>())
        val read = java.util.Collections.synchronizedList(ArrayList<IntRange>())
        var open = 0

        override suspend fun open(bytes: ByteArray): PdfDocument {
            val lines = bytes.decodeToString().trim().lines().drop(1)
            check(lines.none { it == "locked" }) { "The file is locked with a password." }
            open++
            return object : PdfDocument {
                override val pages = lines.map { line -> line.split(" ").let { PdfPage(it[0].toFloat(), it[1].toFloat()) } }

                override suspend fun draw(page: Int, part: Rect, width: Int, height: Int): Image {
                    drawn += Drawn(page, part, width, height)
                    val picture = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
                    return decodeImage(ByteArrayOutputStream().also { ImageIO.write(picture, "png", it) }.toByteArray())
                }

                override val tellsText: Boolean get() = lines.any { it.count { c -> c == ' ' } > 1 }

                override suspend fun text(pages: IntRange): List<PdfText> {
                    read += pages
                    return pages.map { page ->
                        var x = 50f
                        var y = 100f
                        var starts = true
                        PdfText(lines[page].split(" ").drop(2).mapNotNull { word ->
                            if (word == "/") {
                                x = 50f
                                y += 40f
                                starts = true
                                null
                            } else PdfWord(word, Rect(x, y, 80f, 20f), starts).also { x += 100f; starts = false }
                        })
                    }
                }

                override fun close() {
                    open--
                }
            }
        }
    }

    private val paper = Paper()

    private fun put(name: String, vararg pages: String): String =
        File(root, name).apply { writeText("%PDF-1.7\n" + pages.joinToString("\n")) }.invariantSeparatorsPath

    private fun window(width: Int = 1000, pdfs: Pdfs? = paper): Pair<IdeView, HeadlessWindow> {
        val ide = IdeView(NioProjectFs, root.invariantSeparatorsPath)
        ide.pdfs = pdfs
        val window = HeadlessWindow(width, 700, clock = clock) { ide }
        host = window
        pass(window)
        return ide to window
    }

    private fun pass(window: HeadlessWindow, millis: Long = 1) {
        clock.advance(millis)
        repeat(5) {
            window.renderFrame()
            clock.advance(1)
            Thread.sleep(3)
        }
        window.renderFrame()
    }

    private fun until(window: HeadlessWindow, what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!done()) {
            assertTrue(System.currentTimeMillis() < end, "waited in vain: $what")
            pass(window)
        }
    }

    private fun open(ide: IdeView, window: HeadlessWindow, path: String): EditorView {
        ide.open(path)
        until(window, path) { ide.activeEditor?.loading == false }
        pass(window)
        return ide.activeEditor!!
    }

    private val a4 = "600 800"

    @Test
    fun thePagesShowInPlaceOfTheCode() {
        val path = put("report.pdf", a4, "800 600", a4, a4, a4)
        val (ide, window) = window()
        val editor = open(ide, window, path)
        assertNotNull(editor.pdf)
        assertNull(editor.error)
        assertTrue(window.shows("5 pages · "))
        assertTrue(window.shows("1 / 5"))
        assertFalse(window.shows("UTF-8"))
        // The widest is as wide as there is room, and the others beside its middle.
        val room = window.boundsOf("pdfPages")
        val first = window.boundsOf("page:0")
        assertEquals((room.width - 24f) / 800f * 600f, first.width, 1f)
        assertTrue(abs(first.center.x - room.center.x) < 1f, "$first in $room")
        // Only what is seen or near is drawn, and in the size it has there.
        until(window, "the first page") { paper.drawn.any { it.page == 0 } }
        assertTrue(paper.drawn.none { it.page > 1 } && paper.drawn.first { it.page == 0 }.width >= first.width.toInt(), "${paper.drawn}")
        // Nothing is typed into it, searched in it or written over it.
        val before = File(path).readBytes()
        editor.focus()
        window.window.textInput("x")
        editor.save()
        editor.openFind()
        pass(window, 5000)
        assertFalse(editor.findOpen)
        assertTrue(before.contentEquals(File(path).readBytes()))
        // The code is back with a file that has some, and closed is what nobody looks at.
        File(root, "Main.kt").writeText("fun main() {}\n")
        assertNull(open(ide, window, File(root, "Main.kt").invariantSeparatorsPath).pdf)
        assertTrue(window.shows("UTF-8"))
        ide.open(path)
        pass(window)
        ide.close(ide.files.paths.indexOf(path))
        pass(window)
        assertEquals(0, paper.open)
    }

    @Test
    fun theKeysGoThroughThePages() {
        val (ide, window) = window()
        open(ide, window, put("report.pdf", a4, a4, a4, a4)).focus()
        pass(window)
        fun press(key: String, says: String) {
            window.window.keyDown(key)
            pass(window)
            assertTrue(window.shows(says), "$says after $key")
        }
        press("right", "2 / 4")
        press("end", "4 / 4")
        press("home", "1 / 4")
        press("pagedown", "1 / 4")
        press("pagedown", "2 / 4")
        press("left", "2 / 4")
        press("left", "1 / 4")
    }

    @Test
    fun thePointUnderTheMouseStaysWhereItIs() {
        val (ide, window) = window()
        open(ide, window, put("report.pdf", a4, a4, a4, a4))
        val room = window.boundsOf("pdfPages")
        window.window.scroll(room.center.x, room.center.y, 0f, 1500f)
        pass(window, 1000)
        val at = Point(room.center.x + 40f, room.y + 200f)
        val before = window.boundsOf("page:1")
        val page = if (before.contains(at)) "page:1" else "page:2"
        val from = window.boundsOf(page)
        // Twice before anything is painted, as a touchpad does.
        repeat(2) { window.window.scroll(at.x, at.y, 0f, -120f, Modifiers(control = true)) }
        pass(window)
        val to = window.boundsOf(page)
        assertTrue(to.width > from.width * 1.5f, "$from to $to")
        assertEquals((at.y - from.y) / from.height, (at.y - to.y) / to.height, 0.003f)
        assertEquals((at.x - from.x) / from.width, (at.x - to.x) / to.width, 0.003f)
        // And it is as wide as the view again, at the same page.
        window.click("whole")
        pass(window)
        assertEquals(from.width, window.boundsOf(page).width, 1f)
    }

    @Test
    fun aNarrowerViewStaysAtItsPage() {
        val (ide, window) = window()
        open(ide, window, put("report.pdf", a4, a4, a4, a4, a4, a4))
        val room = window.boundsOf("pdfPages")
        window.window.scroll(room.center.x, room.center.y, 0f, 3000f)
        pass(window, 1000)
        val from = window.boundsOf("page:3")
        window.resize(800, 700)
        pass(window)
        val to = window.boundsOf("page:3")
        assertTrue(to.width < from.width * 0.8f, "$from to $to")
        assertEquals((room.y - from.y) / from.height, (room.y - to.y) / to.height, 0.01f)
    }

    @Test
    fun aPageShownLargeIsDrawnInTilesWhereItIsSeen() {
        val (ide, window) = window()
        open(ide, window, put("report.pdf", a4, a4))
        val room = window.boundsOf("pdfPages")
        window.window.scroll(room.center.x, room.center.y, 0f, -700f, Modifiers(control = true))
        pass(window)
        paper.drawn.clear()
        until(window, "nothing more to be drawn") { paper.drawn.isNotEmpty() && Kpui.images.pendingCount == 0 }
        val shown = window.boundsOf("page:0")
        assertTrue(shown.width > 2400f, "$shown")
        val zoom = shown.width / 600f
        val tiles = paper.drawn.filter { it.part.width < 600f }
        // As sharp as they are shown, all over the view, and none far from it.
        assertTrue(tiles.size in 4..9, "$tiles")
        for (tile in tiles) {
            assertEquals(tile.part.width * zoom, tile.width.toFloat(), 1.5f)
            val at = Rect(shown.x + tile.part.x * zoom, shown.y + tile.part.y * zoom, tile.part.width * zoom, tile.part.height * zoom)
            assertTrue(at.x < 1001f && at.y < 701f && at.x + at.width > -1f && at.y + at.height > -1f, "$at")
        }
        for (corner in listOf(Point(room.x + 2f, room.y + 2f), Point(room.x + room.width - 2f, room.y + room.height - 2f))) {
            val x = (corner.x - shown.x) / zoom
            val y = (corner.y - shown.y) / zoom
            assertTrue(tiles.any { it.part.contains(Point(x, y)) }, "$x, $y in $tiles")
        }
        // The page as a whole is there too, but not that sharp.
        assertTrue(paper.drawn.filter { it.part.width == 600f }.all { it.width * it.height <= 1_100_000 }, "${paper.drawn}")
    }

    @Test
    fun oneThatIsMadeAnewStaysAtItsPage() {
        val path = put("report.pdf", a4, a4, a4, a4)
        val (ide, window) = window()
        val editor = open(ide, window, path)
        val room = window.boundsOf("pdfPages")
        window.window.scroll(room.center.x, room.center.y, 0f, 1500f)
        pass(window, 1000)
        val place = window.boundsOf("page:1").y
        put("report.pdf", a4, a4, a4, a4, a4)
        editor.followDisk()
        until(window, "the new pages") { window.shows("5 pages") }
        assertEquals(place, window.boundsOf("page:1").y, 1f)
        assertEquals(1, paper.open)
        // Half a file, or none, leaves what was there.
        put("report.pdf", "locked")
        editor.followDisk()
        pass(window, 1000)
        assertTrue(window.shows("5 pages"))
    }

    // Where the point (x, y) of a page is in the window.
    private fun at(window: HeadlessWindow, page: Int, x: Float, y: Float): Point {
        val shown = window.boundsOf("page:$page")
        return Point(shown.x + x * shown.width / 600f, shown.y + y * shown.width / 600f)
    }

    private fun pull(window: HeadlessWindow, from: Point, to: Point) {
        window.window.mouseDown(from.x, from.y)
        window.window.mouseMove((from.x + to.x) / 2f, (from.y + to.y) / 2f)
        window.window.mouseMove(to.x, to.y)
        window.window.mouseUp(to.x, to.y)
        pass(window)
    }

    private fun copied(window: HeadlessWindow): String? {
        window.window.clipboardText = null
        window.window.keyDown("c", Modifiers(control = true))
        val end = System.currentTimeMillis() + 1000
        while (window.window.clipboardText == null && System.currentTimeMillis() < end) pass(window)
        return window.window.clipboardText
    }

    @Test
    fun theTextIsSelectedAndCopied() {
        val opened = ArrayList<String>()
        val (ide, window) = window()
        ide.onOpenUrl = { opened += it }
        open(ide, window, put("report.pdf", "$a4 one two three / four five", "$a4 six seven / see https://kpui.dev/docs."))
        val bare = window.renderPng()
        // From the middle of "two" to the end of "four", as the lines are read.
        pull(window, at(window, 0, 190f, 110f), at(window, 0, 131f, 150f))
        until(window, "the selection") { copied(window) == "o three\nfour" }
        assertFalse(bare.contentEquals(window.renderPng()), "what is selected is to be seen")
        File("build/editor").mkdirs()
        window.screenshot(File("build/editor/pdf-selected.png"))
        // A word with two clicks, and more of it with Shift.
        val five = at(window, 0, 170f, 150f)
        window.window.mouseDown(five.x, five.y, clickCount = 2)
        window.window.mouseUp(five.x, five.y, clickCount = 2)
        pass(window)
        assertEquals("five", copied(window))
        val one = at(window, 0, 51f, 110f)
        window.window.mouseDown(one.x, one.y, modifiers = Modifiers(shift = true))
        window.window.mouseUp(one.x, one.y, modifiers = Modifiers(shift = true))
        pass(window)
        assertEquals("one two three\n", copied(window)?.take(14))
        // A click lets go of it, and Ctrl+C leaves the clipboard alone.
        window.click(five.x, five.y)
        pass(window)
        assertNull(copied(window))
        // Over the end of the page, and beyond the view, where the pages come along.
        val room = window.boundsOf("pdfPages")
        val from = at(window, 0, 151f, 150f)
        window.window.mouseDown(from.x, from.y)
        repeat(20) {
            window.window.mouseMove(from.x, room.y + room.height + 60f)
            pass(window)
        }
        val end = at(window, 1, 600f, 110f)
        window.window.mouseMove(end.x, end.y)
        window.window.mouseUp(end.x, end.y)
        pass(window)
        assertEquals("five\n\nsix seven", copied(window))
        // An address opens with a click, a word does not.
        assertTrue(opened.isEmpty())
        window.click(at(window, 1, 170f, 150f).x, at(window, 1, 170f, 150f).y)
        until(window, "the address") { opened.isNotEmpty() }
        assertEquals(listOf("https://kpui.dev/docs"), opened)
    }

    @Test
    fun itFindsWhatThePagesSay() {
        val (ide, window) = window()
        val empty = "$a4 nothing here"
        val pages = Array(40) { empty }
        pages[3] = "$a4 The needle / and a Needle"
        pages[38] = "$a4 a nee- / dle"
        val editor = open(ide, window, put("report.pdf", *pages))
        // Nothing is read before somebody asks.
        assertTrue(paper.read.isEmpty())
        val room = window.boundsOf("pdfPages")
        editor.openFind()
        pass(window)
        window.window.textInput("needle")
        until(window, "all of them") { window.shows("1 of 3") && !window.shows("1 of 3+") }
        pass(window)
        // The pages were read together, each once, and the first place is in view.
        assertEquals(listOf(0..11, 12..23, 24..35, 36..39), paper.read.sortedBy { it.first })
        fun isSeen(page: Int, y: Float) = room.contains(at(window, page, 200f, y))
        assertTrue(isSeen(3, 110f))
        window.renderPng()
        window.screenshot(File("build/editor/pdf-find.png"))
        window.window.keyDown("enter")
        pass(window)
        assertTrue(window.shows("2 of 3"))
        window.window.keyDown("f3")
        pass(window)
        assertTrue(window.shows("3 of 3") && isSeen(38, 110f))
        window.window.keyDown("f3")
        pass(window)
        assertTrue(window.shows("1 of 3") && isSeen(3, 110f))
        window.window.keyDown("f3", Modifiers(shift = true))
        pass(window)
        assertTrue(window.shows("3 of 3"))
        // From where one is: the pages before it come after the last.
        window.window.textInput("s")
        until(window, "no more") { window.shows("No results") }
        window.window.keyDown(Keys.Escape)
        pass(window)
        assertFalse(window.shows("No results"))
        // The keys are the pages' again.
        window.window.keyDown("home")
        pass(window)
        assertTrue(window.shows("1 / 40"))
        window.click("find")
        pass(window)
        assertTrue(window.shows("No results") || window.shows("Searching…"))
        ide.close(0)
        pass(window)
        assertEquals(0, paper.open)
    }

    @Test
    fun whatCannotBeShownIsSaid() {
        val (ide, window) = window()
        assertEquals("The file is locked with a password.", open(ide, window, put("secret.pdf", "locked")).error)
        assertEquals("The file has no pages.", open(ide, window, put("empty.pdf")).error)
        assertEquals(0, paper.open)
        // What Git LFS leaves in its place is text.
        File(root, "large.pdf").writeText("version https://git-lfs.github.com/spec/v1\noid sha256:4d7a\nsize 12345\n")
        val pointer = open(ide, window, File(root, "large.pdf").invariantSeparatorsPath)
        assertNull(pointer.error)
        assertTrue(window.shows("git-lfs"))
        host?.dispose()
        val (web, other) = window(pdfs = null)
        assertEquals("PDF files cannot be shown here.", open(web, other, put("report.pdf", a4)).error)
    }
}
