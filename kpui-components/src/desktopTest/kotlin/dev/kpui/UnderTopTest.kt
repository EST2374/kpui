package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import java.io.ByteArrayInputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A screen whose content runs on, open, under its bar and the status bar. */
class UnderTopTest {
    private class Diary(val shade: Color? = null) : View() {
        var searches by state(0)
        var taps by state(0)

        override fun render(): Element = surface {
            col()
            underTop(shade = shade, bar = {
                topBar("Diary") { iconButton(Icons.Search, "Search") { id("search"); onClick { searches++ } } }
            }) { room ->
                list(count = 60, block = { id("days"); flex1(); pt(room); scrollPadding(top = room) }) { i ->
                    id("day-$i"); h(48.px); px(20.px); row(); itemsCenter(); bg(Color.Black); textColor(Color.White)
                    onClick { taps++ }
                    text("Day $i")
                }
            }
        }
    }

    private var host: HeadlessWindow? = null

    @AfterTest
    fun reset() {
        host?.dispose()
        SystemAppearance.safeArea = Edges.Zero
    }

    private fun open(view: View): HeadlessWindow {
        val window = HeadlessWindow(360, 640, clock = VirtualClock()) { view }
        host = window
        window.renderFrame()
        return window
    }

    // The colour at [x], [y] of the last picture.
    private fun ByteArray.at(x: Int, y: Int): Int = ImageIO.read(ByteArrayInputStream(this)).getRGB(x, y)

    private fun near(a: Int, b: Int, by: Int): Boolean =
        listOf(16, 8, 0).all { abs(((a shr it) and 0xFF) - ((b shr it) and 0xFF)) <= by }

    @Test
    fun theContentBeginsUnderTheStatusBarAndTheBarBelowIt() {
        SystemAppearance.safeArea = Edges(30f, 0f, 0f, 0f)
        val view = Diary()
        val window = open(view)
        // The list begins at the window's top, under the status bar; its first row below the bar.
        assertEquals(0f, window.boundsOf("days").y)
        assertEquals(30f + 60f, window.boundsOf("day-0").y)
        val title = window.find { it.text == "Diary" }.single().bounds
        assertTrue(title.y >= 30f && title.bottom <= 90f, "the title is on the bar, below the status bar: $title")

        // Scrolled, the rows go up under the bar, and a tap there is the bar's.
        window.window.scroll(180f, 400f, 0f, 300f)
        window.renderFrame()
        assertTrue(window.find { it.key == "day-6" }.single().bounds.y < 90f, "a row went up under the bar")
        window.click("search")
        assertEquals(1, view.searches)
        assertEquals(0, view.taps)
    }

    @Test
    fun onlyTheStatusBarHasAShadeAndTheContentShowsBetweenTheBarsParts() {
        SystemAppearance.safeArea = Edges(30f, 0f, 0f, 0f)
        val window = open(Diary())
        window.window.scroll(180f, 400f, 0f, 300f)
        val png = window.renderPng()
        File("build/under-top").apply { mkdirs() }.resolve("scrolled.png").writeBytes(png)
        val page = theme.palette.window.argb
        // Black rows lie under the status bar and the bar.
        assertTrue(((png.at(4, 15) shr 8) and 0xFF) > 150, "a dark clock can be read over black: ${png.at(4, 15).toUInt().toString(16)}")
        for ((x, y) in listOf(4 to 80, 200 to 80, 4 to 200)) {
            assertTrue(near(png.at(x, y), Color.Black.argb, 4), "the content is seen as it is at $x, $y: ${png.at(x, y).toUInt().toString(16)}")
        }
        // The shade fades without a line: no step of it is a large one.
        val fade = (0..76 step 2).map { (png.at(200, it) shr 8) and 0xFF }
        assertTrue(fade.zipWithNext().all { (a, b) -> a >= b - 1 && a - b <= 14 }, "a long, even fade: $fade")
        // The page's name went with the content, the button stays on a ground of its own.
        assertTrue(window.find { it.text == "Diary" }.isEmpty(), "the title is gone with the page's top")
        val search = window.boundsOf("search")
        assertTrue(near(png.at((search.x + 4f).toInt(), search.center.y.toInt()), theme.palette.surface.argb, 2), "the button stands on the surface's colour")
    }

    @Test
    fun theNameOfThePageGoesUpWithItAndComesBack() {
        SystemAppearance.safeArea = Edges(30f, 0f, 0f, 0f)
        val view = Diary()
        val window = open(view)
        val rest = window.find { it.text == "Diary" }.single().bounds
        window.window.scroll(180f, 400f, 0f, 10f)
        window.renderFrame()
        val row = window.boundsOf("day-0")
        assertEquals(rest.y - 10f, window.find { it.text == "Diary" }.single().bounds.y, 0.5f, "as far as the rows")
        assertEquals(80f, row.y, 0.5f)
        window.window.scroll(180f, 400f, 0f, 200f)
        window.renderFrame()
        assertTrue(window.find { it.text == "Diary" }.isEmpty())
        // Where it was there is a row now, and it can be tapped, there and beside the button.
        window.click(rest.center.x, rest.center.y)
        assertEquals(1, view.taps)
        window.click(200f, rest.center.y)
        assertEquals(2, view.taps)
        window.window.scroll(180f, 400f, 0f, -600f)
        window.renderFrame()
        assertEquals(rest, window.find { it.text == "Diary" }.single().bounds, "back at the top it stands where it was")
    }

    @Test
    fun theNameGoesAlsoWhereAnotherViewScrolls() {
        class Rows : View() {
            override fun render(): Element = div { id("rows"); col(); flex1(); minH(0.px); overflowYScroll(); pt(90.px); for (i in 0 until 60) div { h(48.px); flexNone(); text("Row $i") } }
        }
        val rows = Rows()
        class Page : View() {
            override fun render(): Element = surface { col(); underTop(bar = { topBar("Diary") }) { child(rows) } }
        }
        SystemAppearance.safeArea = Edges(30f, 0f, 0f, 0f)
        val window = open(Page())
        assertTrue(window.shows("Diary"))
        window.window.scroll(180f, 400f, 0f, 300f)
        window.renderFrame()
        assertFalse(window.shows("Diary"), "the bar is painted again when a view inside the page scrolls")
    }

    @Test
    fun theTitleOfAPageBehindStaysInOnePillWithTheWayBack() {
        class Page : View() {
            override fun render(): Element = surface {
                col()
                underTop(bar = { topBar("Trip to Graz", onBack = { }) }) { room ->
                    list(count = 60, block = { id("days"); flex1(); pt(room) }) { i -> h(48.px); bg(Color.Black); text("Day $i") }
                }
            }
        }
        SystemAppearance.safeArea = Edges(30f, 0f, 0f, 0f)
        val window = open(Page())
        window.window.scroll(180f, 400f, 0f, 300f)
        val png = window.renderPng()
        val back = window.boundsOf("back")
        val title = window.find { it.text == "Trip to Graz" }.single().bounds
        assertEquals(12f, back.x, 1.5f)
        // One ground from the button to past the title's end, and none after it.
        val surface = theme.palette.surface.argb
        for (x in listOf(back.x + 6f, back.right, title.x - 1f, title.right + 6f)) assertTrue(near(png.at(x.toInt(), back.center.y.toInt()), surface, 2), "one ground at $x")
        assertTrue(near(png.at(title.right.toInt() + 40, back.center.y.toInt()), Color.Black.argb, 60), "and the page after it")
    }

    @Test
    fun aTitleInABarBuiltByHandIsThatOfATopBar() {
        class Page(val byHand: Boolean, val themes: Themes) : View() {
            override fun render(): Element = surface(themes) {
                col()
                underTop(bar = {
                    if (byHand) div { row(); h(60.px); px(12.px); topHeading { text("Trip to Graz") } } else topBar("Trip to Graz", onBack = { })
                }) { div { flex1() } }
            }
        }
        fun title(byHand: Boolean, theme: Theme = Theme.light()): Rect {
            host?.dispose()
            return open(Page(byHand, Themes(theme, theme))).find { it.text == "Trip to Graz" }.single().bounds
        }
        // A line is as high as its text's size and as wide as its weight makes it.
        assertEquals(20f, title(byHand = true).height)
        assertEquals(title(byHand = false).size, title(byHand = true).size)
        val large = Theme.light().styled { rule("undertop.heading") { textSize(26.px) } }
        assertEquals(26f, title(byHand = true, large).height, "a rule sets another size")
    }

    @Test
    fun whatFloatsIsCutAsTheThemeCutsItsSurfaces() {
        val square = Theme.light().withCorners(CornerStyle.Square)
        val drop = Theme.light().withCorners(CornerStyle.Drop)
        // The parts' corners over a black page: seen black where the corner is round.
        for ((cut, round) in listOf(drop to listOf(true, false, true, true), square to List(4) { false })) {
            host?.dispose()
            class Page : View() {
                override fun render(): Element = surface(Themes(cut, cut)) {
                    col()
                    underTop(shade = Color.Transparent, bar = {
                        row(); topActions { id("part"); onClick { }; div { size(44.px) }; div { size(44.px) } }
                    }) { div { flex1(); bg(Color.Black) } }
                }
            }
            val window = open(Page())
            val png = window.renderPng()
            val part = window.boundsOf("part")
            val corners = listOf(part.x to part.y, part.right to part.y, part.right to part.bottom, part.x to part.bottom)
            for ((i, at) in corners.withIndex()) {
                val x = if (at.first == part.x) at.first + 3f else at.first - 4f
                val y = if (at.second == part.y) at.second + 3f else at.second - 4f
                val seen = near(png.at(x.toInt(), y.toInt()), Color.Black.argb, 60)
                assertEquals(round[i], seen, "corner $i of the ${cut.metrics.cornerStyle}")
            }
        }
    }

    @Test
    fun aBarBuiltByHandFloatsInPartsWithItsButtonsOnOneLine() {
        class Page : View() {
            override fun render(): Element = surface {
                col()
                underTop(shade = Color.Transparent, bar = {
                    div {
                        row(); itemsCenter(); h(60.px); px(12.px)
                        topHeading { id("heading"); onClick { }; text("A title that is far too long for the room beside the buttons") { ellipsis() } }
                        topActions {
                            id("actions")
                            div { id("small"); size(40.px); flexNone(); onClick { } }
                            div { id("large"); size(48.px); flexNone(); onClick { } }
                        }
                    }
                }) { room -> div { id("page"); flex1(); pt(room) } }
            }
        }
        val window = open(Page())
        assertEquals(window.boundsOf("large").center.y, window.boundsOf("small").center.y, "a smaller button stands on the line of the larger one")
        val heading = window.boundsOf("heading")
        val actions = window.boundsOf("actions")
        assertTrue(heading.right <= actions.x + 0.5f, "a long title ends before the buttons: $heading, $actions")
        assertEquals(348f, actions.right, "the buttons end 12 px before the window's edge")
    }

    @Test
    fun aTopBarOutsideOfItHasNoGrounds() {
        class Page : View() {
            override fun render(): Element = surface { col(); bg(Color.Black); topBar("Diary") { iconButton(Icons.Search, "Search") { id("search") } } }
        }
        val window = open(Page())
        val search = window.boundsOf("search")
        assertTrue(near(window.renderPng().at(search.x.toInt() + 3, search.center.y.toInt()), Color.Black.argb, 1), "the bar lies on what is there")
        assertEquals(20f, window.find { it.text == "Diary" }.single().bounds.x)
    }

    @Test
    fun theShadeTakesTheColourItIsGiven() {
        SystemAppearance.safeArea = Edges(30f, 0f, 0f, 0f)
        val sky = rgb(0x2D5C8A)
        val window = open(Diary(shade = sky))
        window.window.scroll(180f, 400f, 0f, 300f)
        val png = window.renderPng()
        assertTrue(png.at(4, 15).let { (it and 0xFF) > 2 * ((it shr 16) and 0xFF) && (it and 0xFF) > 80 }, "behind the status bar the given colour: ${png.at(4, 15).toUInt().toString(16)}")
    }

    @Test
    fun onTheDesktopOnlyTheBarFloats() {
        val window = open(Diary())
        assertEquals(0f, window.boundsOf("days").y)
        assertEquals(60f, window.boundsOf("day-0").y)
    }
}
