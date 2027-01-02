package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.launcher.BarGround
import dev.kpui.examples.apps.launcher.HomeText
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.MemoryStore
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.launcher.WallpaperHost
import dev.kpui.examples.apps.launcher.WallpaperShift
import dev.kpui.examples.apps.launcher.WallpaperTone
import dev.kpui.examples.apps.launcher.launcherSkins
import java.io.File
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What the launcher tells the wallpaper behind it ([WallpaperHost]) while a finger turns its
 * pages, taps a free place, drops an app and opens the drawer, and how its text reads on
 * wallpapers that are neither light nor dark all over. What Android makes of it is
 * `SystemWallpaperTest`'s, on the simulated Android.
 */
class LauncherWallpaperTest {
    /** Keeps what the launcher said. */
    private class Told : WallpaperHost {
        val places = ArrayList<Pair<Float, Int>>()
        val taps = ArrayList<Point>()
        val drops = ArrayList<Point>()
        val covers = ArrayList<Float>()

        override fun pagesAt(position: Float, pages: Int) { places += position to pages }
        override fun tapped(at: Point) { taps += at }
        override fun dropped(at: Point) { drops += at }
        override fun covered(amount: Float) { covers += amount }
    }

    private val told = Told()
    private lateinit var host: HeadlessWindow
    private lateinit var model: LauncherModel
    private val window: Window get() = host.window

    @BeforeTest
    fun open() {
        val three = "kpui-launcher 2\ndock sample.phone\npage - sample.mail\npage - sample.notes\npage - sample.maps\n"
        model = LauncherModel(
            SampleCatalog(), LauncherClock { "09:41" to "Wednesday, 2 December" }, store = MemoryStore(three), wallpaperHost = told,
        )
        host = HeadlessWindow(390, 800, clock = VirtualClock()) { view(model) }
        host.renderPng()
    }

    /** The launcher as an Android activity shows it: over the system's wallpaper, which it lets through. */
    private fun view(model: LauncherModel, skin: String = "kpui"): LauncherView {
        val skins = launcherSkins()
        skins.choose(skins.skins.first { it.name == skin })
        return LauncherView(model, systemWallpaper = true, skins = skins)
    }

    @AfterTest
    fun close() = host.dispose()

    private val nowMillis: Long get() = host.timeNanos / 1_000_000L
    private fun fingerDown(x: Float, y: Float) = window.touchDown(0, x, y, nowMillis)
    private fun fingerMove(x: Float, y: Float) = window.touchMove(0, x, y, nowMillis)
    private fun fingerUp(x: Float, y: Float) = window.touchUp(0, x, y, nowMillis)

    private fun tap(x: Float, y: Float) {
        host.advance(50)
        fingerDown(x, y)
        fingerUp(x, y)
        host.renderPng()
    }

    private fun settle() {
        host.advance(600)
        host.renderPng()
    }

    private fun centerOf(id: String): Point {
        val b = window.boundsOf(id)
        return Point(b.x + b.width / 2, b.y + b.height / 2)
    }

    @Test
    fun aWidePictureIsSpreadOverTheHomeScreensPages() {
        // Four pages or more share the picture's width evenly.
        assertEquals(0.25f, WallpaperShift.step(5))
        assertEquals(0f, WallpaperShift.at(0f, 5))
        assertEquals(0.5f, WallpaperShift.at(2f, 5))
        assertEquals(1f, WallpaperShift.at(4f, 5))
        assertEquals(0.375f, WallpaperShift.at(1.5f, 5), "halfway between two pages")

        // Fewer do not carry it from edge to edge with one swipe: they count as four.
        assertEquals(1f / 3, WallpaperShift.step(2))
        assertEquals(1f / 3, WallpaperShift.at(1f, 2))
        assertEquals(0f, WallpaperShift.at(0f, 1), "one page shows the picture's start, as Android does unasked")

        // Pulled past an end, the pages give way and the picture stays.
        assertEquals(0f, WallpaperShift.at(-0.2f, 3))
        assertEquals(WallpaperShift.at(2f, 3), WallpaperShift.at(2.2f, 3))
    }

    @Test
    fun theWallpaperHearsWhereThePagesStandWhileTheyTurn() {
        assertEquals(listOf(0f to 3), told.places, "where they stand at the start, once")

        // A finger takes the pages along: the wallpaper follows each frame, not only the page at the end.
        fingerDown(300f, 600f)
        for (step in 1..10) {
            host.advance(8)
            fingerMove(300f - 20f * step, 600f)
            host.renderFrame()
        }
        val held = told.places.drop(1).map { it.first }
        assertTrue(held.size >= 8, "a place for nearly every frame: $held")
        assertEquals(held.sorted(), held, "on their way to the next page")
        assertTrue(held.last() > 0.4f && held.last() < 0.55f, "as far as the finger has come: ${held.last()}")

        fingerUp(100f, 600f)
        settle()
        assertEquals(1, model.page)
        assertEquals(1f to 3, told.places.last(), "and comes to rest with the page")

        // A frame that moves nothing tells nothing.
        val before = told.places.size
        host.renderPng()
        model.wallpaperTone = WallpaperTone.Light
        host.renderPng()
        assertEquals(before, told.places.size)

        // A page more is told too, with the way to it: the picture's width is spread over them anew.
        model.addPage()
        settle()
        assertEquals(3f to 4, told.places.last(), "a new page is shown at once")
        assertTrue(told.places.drop(before).all { it.second == 4 })

        // The dots turn pages as a finger does.
        model.showPage(0)
        settle()
        assertEquals(0f to 4, told.places.last())
    }

    @Test
    fun aLiveWallpaperHearsOfATapOnAFreePlaceOnly() {
        tap(300f, 600f)
        assertEquals(listOf(Point(300f, 600f)), told.taps)

        // An app's tap is the app's.
        val mail = centerOf("sample.mail")
        tap(mail.x, mail.y)
        assertEquals(1, told.taps.size)

        // In the edit mode a tap on a free place ends it, and a long press that starts it is no tap.
        fingerDown(300f, 600f)
        host.advance(600)
        host.renderPng()
        fingerUp(300f, 600f)
        host.renderPng()
        assertTrue(model.editing)
        tap(300f, 600f)
        assertFalse(model.editing)
        assertEquals(1, told.taps.size)

        // A swipe is none either.
        fingerDown(300f, 600f)
        fingerMove(200f, 600f)
        fingerUp(200f, 600f)
        settle()
        assertEquals(1, told.taps.size)
    }

    @Test
    fun aLiveWallpaperHearsOfAnAppThatLandsOnTheHomeScreen() {
        val from = centerOf("sample.mail")
        fingerDown(from.x, from.y)
        host.advance(600)
        host.renderPng()
        fingerMove(from.x + 15f, from.y + 15f)
        host.renderPng()
        val to = centerOf("cell-0-14")
        fingerMove(to.x, to.y)
        host.renderPng()
        fingerUp(to.x, to.y)
        host.renderPng()
        assertEquals("sample.mail", model.pages[0][14])
        assertEquals(listOf(to), told.drops)
        assertEquals(emptyList(), told.taps, "a drop is no tap")
    }

    @Test
    fun theWallpaperHearsHowFarTheDrawerHasComeOverIt() {
        model.openDrawer()
        host.renderFrame()
        for (frame in 1..8) {
            host.advance(16)
            host.renderFrame()
        }
        val opening = told.covers.toList()
        assertTrue(opening.size >= 5, "with the frames of its way: $opening")
        assertEquals(opening.sorted(), opening)
        assertTrue(opening.first() < 0.5f && opening.last() > 0.5f, "$opening")
        settle()
        assertEquals(1f, told.covers.last())

        model.closeDrawer()
        settle()
        assertEquals(0f, told.covers.last(), "and that it is free again")
    }

    @Test
    fun aDrawerThatHidesTheWallpaperLeavesItInFocus() {
        for ((skin, seen) in listOf("Paper" to false, "Mono" to false, "Rail" to true)) {
            told.covers.clear()
            host.dispose()
            val model = LauncherModel(SampleCatalog(), LauncherClock { "09:41" to "Wednesday, 2 December" }, wallpaperHost = told)
            host = HeadlessWindow(390, 800, clock = VirtualClock()) { view(model, skin) }
            host.renderPng()
            model.openDrawer()
            settle()
            assertEquals(if (seen) 1f else 0f, told.covers.last(), "$skin: ${told.covers}")
        }
    }

    @Test
    fun theSkinsTakeABrightWallpaperForALightOne() {
        for (skin in listOf("kpui", "Rail")) {
            val model = LauncherModel(SampleCatalog(), LauncherClock { "09:41" to "Wednesday, 2 December" })
            val view = view(model, skin)
            for ((tone, dark) in listOf(WallpaperTone.Light to true, WallpaperTone.Bright to true, WallpaperTone.Unknown to false)) {
                model.wallpaperTone = tone
                assertEquals(dark, view.darkSigns, "$skin on $tone")
            }
        }
    }

    @Test
    fun aPictureOfWhichOnlyTheMainColourIsKnownIsNeverCalledLightAllOver() {
        assertEquals(WallpaperTone.Dark, WallpaperTone.ofMainColour(0.05f))
        assertEquals(WallpaperTone.Unknown, WallpaperTone.ofMainColour(0.3f))
        // A light pink, on which the launcher's white clock could not be read on a Galaxy S24.
        assertEquals(WallpaperTone.Bright, WallpaperTone.ofMainColour(0.57f))
        assertEquals(WallpaperTone.Bright, WallpaperTone.ofMainColour(0.98f))
        assertTrue(WallpaperTone.Bright.darkText && WallpaperTone.Light.darkText)

        // Better than the main colour is how much of the picture has which: a pale pink with
        // lines of a dark magenta, which Android 12 names as its main colour.
        assertEquals(WallpaperTone.Bright, WallpaperTone.ofShares(listOf(0xF6B4C6 to 940, 0xB05478 to 60)))
        assertEquals(WallpaperTone.Dark, WallpaperTone.ofShares(listOf(0x10141C to 900, 0xFFFFFF to 10)))
        assertEquals(WallpaperTone.Unknown, WallpaperTone.ofShares(listOf(0x8A6FA8 to 700, 0xC98AA0 to 300)))
        // Light on average, but nearly half of it dark: two pictures in one.
        assertEquals(WallpaperTone.Unknown, WallpaperTone.ofShares(listOf(0xFFFFFF to 600, 0x101010 to 400)))
        assertEquals(null, WallpaperTone.ofShares(listOf(0xF6B4C6 to 0)), "colours without shares say nothing")
        assertEquals(null, WallpaperTone.ofShares(emptyList()))
        assertFalse(WallpaperTone.Dark.darkText || WallpaperTone.Unknown.darkText)
    }

    /** Draws the launcher as an Android activity shows it, over [ground] in the wallpaper's place. */
    private class Over(val ground: LinearGradient, val launcher: View) : View() {
        override fun render(): Element = div {
            wFull(); hFull(); relative(); bg(ground)
            div { absolute(); left(0.px); right(0.px); top(0.px); bottom(0.px); col(); child(launcher) }
        }
    }

    private fun shadows(): List<TextShadow> = window.scene.ops.filterIsInstance<DrawOp.GlyphShadow>().map { it.shadow }.distinct()

    /** The contrast of [a] against [b] as WCAG counts it, from 1 (the same) to 21 (black on white). */
    private fun contrast(a: Int, b: Int): Double {
        fun part(v: Int): Double = (v / 255.0).let { if (it <= 0.04045) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
        fun luminance(c: Int) = 0.2126 * part(c shr 16 and 0xFF) + 0.7152 * part(c shr 8 and 0xFF) + 0.0722 * part(c and 0xFF)
        val (light, dark) = listOf(luminance(a), luminance(b)).sortedDescending()
        return (light + 0.05) / (dark + 0.05)
    }

    @Test
    fun theClockReadsOnAWallpaperThatIsLightButNotAllOver() {
        host.dispose()
        val pink = linearGradient(160f, 0f to rgb(0xFBD3DD), 0.5f to rgb(0xF6B4C6), 1f to rgb(0xE994AE))
        model = LauncherModel(SampleCatalog(), LauncherClock { "09:41" to "Wednesday, 2 December" })
        host = HeadlessWindow(390, 800, clock = VirtualClock()) { Over(pink, view(model)) }
        File("build/launcher").mkdirs()

        /** The strongest contrast of a pixel of the clock's numbers against the wallpaper beside them. */
        fun clockContrast(tone: WallpaperTone): Double {
            model.wallpaperTone = tone
            val png = host.renderPng()
            File("build/launcher/wallpaper-pink-${tone.name.lowercase()}.png").writeBytes(png)
            val picture = javax.imageio.ImageIO.read(png.inputStream())
            val scale = picture.width / 390f
            val time = window.boundsOf("time")
            val beside = picture.getRGB(((time.x + time.width + 24f) * scale).toInt(), ((time.y + time.height / 2) * scale).toInt())
            var best = 1.0
            for (y in (time.y * scale).toInt() until ((time.y + time.height) * scale).toInt()) {
                for (x in (time.x * scale).toInt() until ((time.x + time.width) * scale).toInt()) {
                    best = maxOf(best, contrast(picture.getRGB(x, y), beside))
                }
            }
            return best
        }

        // Android calls such a picture neither light nor dark; white numbers were all it got.
        val white = clockContrast(WallpaperTone.Dark)
        assertTrue(white < 4.0, "what could not be read on the phone: $white")
        assertEquals(true, window.contentIsDark)

        // Dark text, as on a light one, with a light glow for the places that are not light.
        val dark = clockContrast(WallpaperTone.Bright)
        assertTrue(dark > 7.0, "dark numbers on it: $dark")
        assertEquals(false, window.contentIsDark, "and dark signs in the bars")
        assertTrue(shadows().isNotEmpty() && shadows().all { it.color.red > 0.9f }, "${shadows()}")

        // Where dark text reads all over it needs nothing around it.
        clockContrast(WallpaperTone.Light)
        assertEquals(emptyList(), shadows())

        // A wallpaper that says nothing may be as light: its white text gets a stronger shadow than a dark one's.
        clockContrast(WallpaperTone.Dark)
        val soft = shadows().single()
        clockContrast(WallpaperTone.Unknown)
        val strong = shadows().single()
        assertTrue(strong.color.alpha > soft.color.alpha && strong.blur > soft.blur, "$soft, $strong")
        assertTrue(abs(strong.color.red) < 0.1f)

        // Unless the phone says at least that it is light behind the status bar, as a Galaxy S24
        // does: then the clock just below is dark, and the labels further down stay white.
        model.behindStatusBar = BarGround.Light
        val atTop = clockContrast(WallpaperTone.Unknown)
        assertTrue(atTop > 7.0, "the clock at the top: $atTop")
        File("build/launcher/wallpaper-pink-unknown.png").copyTo(File("build/launcher/wallpaper-pink-top.png"), overwrite = true)
        assertEquals(setOf(true, false), shadows().map { it.color.red > 0.9f }.toSet(), "a glow there, shadows elsewhere")
        // The user's word is for all of it.
        model.changeSettings { it.copy(homeText = HomeText.White) }
        clockContrast(WallpaperTone.Unknown)
        assertEquals(listOf(strong), shadows(), "white text everywhere")
        model.changeSettings { it.copy(homeText = HomeText.Dark) }
        assertTrue(clockContrast(WallpaperTone.Unknown) > 7.0)
        assertTrue(shadows().all { it.color.red > 0.9f }, "${shadows()}")
    }
}
