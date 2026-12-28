package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import java.io.ByteArrayInputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A screen whose content runs on under its bar and the status bar, behind a shade. */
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
    fun theShadeKeepsTheStatusBarAndTheBarThePagesColour() {
        SystemAppearance.safeArea = Edges(30f, 0f, 0f, 0f)
        val window = open(Diary())
        window.window.scroll(180f, 400f, 0f, 300f)
        val png = window.renderPng()
        File("build/under-top").apply { mkdirs() }.resolve("scrolled.png").writeBytes(png)
        val page = theme.palette.window.argb
        // Black rows lie under the status bar and the bar; the shade keeps them faint there, and
        // below the bar they are as they are.
        assertTrue(near(png.at(4, 15), page, 20), "the status bar's strip is nearly the page: ${png.at(4, 15).toUInt().toString(16)}")
        assertTrue(near(png.at(4, 50), page, 32), "the bar is nearly the page: ${png.at(4, 50).toUInt().toString(16)}")
        assertTrue(near(png.at(4, 200), Color.Black.argb, 8), "below the bar the rows are not shaded")
    }

    @Test
    fun theShadeTakesTheColourItIsGiven() {
        SystemAppearance.safeArea = Edges(30f, 0f, 0f, 0f)
        val sky = rgb(0x2D5C8A)
        val window = open(Diary(shade = sky))
        window.window.scroll(180f, 400f, 0f, 300f)
        val png = window.renderPng()
        assertTrue(near(png.at(4, 15), sky.argb, 20), "behind the status bar the given colour: ${png.at(4, 15).toUInt().toString(16)}")
    }

    @Test
    fun onTheDesktopOnlyTheBarFloats() {
        val window = open(Diary())
        assertEquals(0f, window.boundsOf("days").y)
        assertEquals(60f, window.boundsOf("day-0").y)
    }
}
