package dev.kpui.examples.android

import android.app.Activity
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Color
import android.os.IBinder
import android.os.Parcel
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import dev.kpui.Point
import dev.kpui.examples.apps.launcher.BarGround
import dev.kpui.examples.apps.launcher.WallpaperTone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowWallpaperManager

/**
 * What the launcher asks of Android's wallpaper: where a wide picture stands for a page, a tap
 * and a drop in the screen's pixels, the blur behind the drawer as the window's own, and which
 * tone it reads from the colours Android reports. That a picture really moves, that a live
 * wallpaper answers and that a phone blurs are the emulator's and the phone's
 * (docs/ANDROID-TESTING.md).
 */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [SystemWallpaperTest.Placed::class])
class SystemWallpaperTest {
    /** Robolectric keeps the commands a wallpaper is sent; this keeps where it is put as well. */
    @Implements(WallpaperManager::class)
    class Placed : ShadowWallpaperManager() {
        val offsets = ArrayList<Pair<Float, Float>>()
        val steps = ArrayList<Pair<Float, Float>>()
        var token: IBinder? = null

        @Implementation
        protected fun setWallpaperOffsets(windowToken: IBinder, xOffset: Float, yOffset: Float) {
            token = windowToken
            offsets += xOffset to yOffset
        }

        @Implementation
        protected fun setWallpaperOffsetSteps(xStep: Float, yStep: Float) {
            steps += xStep to yStep
        }
    }

    private val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    private val manager = WallpaperManager.getInstance(activity)
    private val placed: Placed = Shadow.extract(manager)
    private val content: View = activity.window.decorView
    private val density = activity.resources.displayMetrics.density

    @Test
    fun aWidePictureMovesWithThePages() {
        val wallpaper = SystemWallpaper(manager, activity.window) { content }
        wallpaper.pagesAt(0f, 5)
        assertEquals(listOf(0.25f to 1f), placed.steps, "five pages, a quarter of the way each")
        assertEquals(listOf(0f to 0.5f), placed.offsets)
        assertNotNull(placed.token, "in the name of the launcher's window")

        // Halfway to the second page, and there.
        wallpaper.pagesAt(0.5f, 5)
        wallpaper.pagesAt(1f, 5)
        assertEquals(listOf(0f, 0.125f, 0.25f), placed.offsets.map { it.first })
        assertEquals(0.25f, wallpaper.offset)
        assertEquals(1, placed.steps.size, "the steps only when the pages become more or fewer")

        // Pulled past the first page the picture stays, and Android hears nothing twice.
        wallpaper.pagesAt(0f, 5)
        val before = placed.offsets.size
        wallpaper.pagesAt(-0.2f, 5)
        assertEquals(before, placed.offsets.size)

        // Two pages do not carry it from edge to edge.
        wallpaper.pagesAt(1f, 2)
        assertEquals(1f / 3 to 1f, placed.steps.last())
        assertEquals(1f / 3, placed.offsets.last().first)
    }

    @Test
    fun whatIsSaidBeforeTheViewIsInItsWindowIsToldOnceItIs() {
        var view: View? = null
        val wallpaper = SystemWallpaper(manager, activity.window) { view }
        wallpaper.pagesAt(2f, 5)
        wallpaper.tapped(Point(10f, 10f))
        assertEquals(emptyList(), placed.offsets)
        assertEquals(emptyList(), Shadow.extract<Placed>(manager).wallpaperCommandRecords)

        view = content
        wallpaper.attached()
        assertEquals(listOf(0.5f to 0.5f), placed.offsets)
    }

    @Test
    fun theRestingPlaceIsToldWhenItIsAnother() {
        val wallpaper = SystemWallpaper(manager, activity.window) { content }
        var rests = 0
        wallpaper.onRest = { rests++ }
        wallpaper.pagesAt(0f, 5)
        assertEquals(0, rests, "where the picture stands unasked")
        wallpaper.pagesAt(0.3f, 5)
        wallpaper.pagesAt(0.8f, 5)
        assertEquals(0, rests, "on the way there is another part behind the bars in every frame")
        wallpaper.pagesAt(1f, 5)
        assertEquals(1, rests)
        wallpaper.pagesAt(1.1f, 5)
        wallpaper.pagesAt(1f, 5)
        assertEquals(1, rests, "back where it was")
    }

    @Test
    fun aWallpaperThatStaysPutIsNotToldOfThePages() {
        val samsungs = ComponentName("any.package", "com.samsung.android.wallpaper.live.layered.LayeredWallpaperService")
        assertTrue(SystemWallpaper.staysPut(samsungs))
        assertFalse(SystemWallpaper.staysPut(ComponentName("any.package", "any.package.Rain")))
        assertFalse(SystemWallpaper.staysPut(null), "a picture")

        val wallpaper = SystemWallpaper(manager, activity.window) { content }
        wallpaper.still = true
        wallpaper.pagesAt(0f, 5)
        wallpaper.pagesAt(1f, 5)
        assertEquals(emptyList(), placed.offsets)
        assertEquals(emptyList(), placed.steps)

        // Another wallpaper is chosen while the second page shows.
        wallpaper.still = false
        assertEquals(listOf(0.25f to 1f), placed.steps)
        assertEquals(listOf(0.25f to 0.5f), placed.offsets)
    }

    @Test
    fun aLiveWallpaperHearsOfTapsAndDropsInTheScreensPixels() {
        val wallpaper = SystemWallpaper(manager, activity.window) { content }
        wallpaper.tapped(Point(100f, 200f))
        wallpaper.dropped(Point(30.5f, 40f))
        val corner = IntArray(2).also(content::getLocationOnScreen)
        val sent = placed.wallpaperCommandRecords
        assertEquals(listOf(WallpaperManager.COMMAND_TAP, WallpaperManager.COMMAND_DROP), sent.map { it.action })
        assertEquals(corner[0] + Math.round(100f * density), sent[0].x)
        assertEquals(corner[1] + Math.round(200f * density), sent[0].y)
        assertEquals(corner[0] + Math.round(30.5f * density), sent[1].x)
        assertTrue(sent.all { it.z == 0 && it.extras == null && it.windowToken === content.windowToken })
    }

    @Test
    @Config(sdk = [35], shadows = [Placed::class])
    fun theWallpaperGoesOutOfFocusBehindTheDrawerWhereThePhoneBlurs() {
        val window = activity.window
        val wallpaper = SystemWallpaper(manager, window) { content }
        fun blurs() = window.attributes.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND != 0

        // A phone that does not blur, or that saves power, is asked for nothing.
        wallpaper.covered(1f)
        assertEquals(0, window.attributes.blurBehindRadius)
        assertTrue(!blurs())

        // It tells that it does: the open drawer has its blur at once.
        wallpaper.blurs = true
        val full = window.attributes.blurBehindRadius
        assertEquals(Math.round(24f * density), full)
        assertTrue(blurs())

        // The blur comes and goes with the drawer.
        wallpaper.covered(0.5f)
        assertEquals(Math.round(12f * density), window.attributes.blurBehindRadius)
        wallpaper.covered(0f)
        assertEquals(0, window.attributes.blurBehindRadius)
        assertTrue(!blurs(), "no layer behind the home screen")

        // And ends when the phone starts to save power with the drawer open.
        wallpaper.covered(1f)
        wallpaper.blurs = false
        assertEquals(0, window.attributes.blurBehindRadius)
        assertTrue(!blurs())
    }

    @Test
    @Config(sdk = [30], shadows = [Placed::class])
    fun beforeAndroid12NothingIsAskedOfTheWindow() {
        val wallpaper = SystemWallpaper(manager, activity.window) { content }
        wallpaper.blurs = true
        wallpaper.covered(1f)
        assertEquals(0, activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
    }

    private fun colours(main: Int, hints: Int = 0) = WallpaperColors(Color.valueOf(main), null, null, hints)

    @Test
    fun aPictureIsLightOrDarkOnlyWhereAndroidSaysSo() {
        assertEquals(WallpaperTone.Unknown, toneOf(null), "a live wallpaper that reports nothing")
        assertEquals(WallpaperTone.Light, toneOf(colours(0xFFF4F4F4.toInt(), WallpaperColors.HINT_SUPPORTS_DARK_TEXT)))
        assertEquals(WallpaperTone.Dark, toneOf(colours(0xFF20242C.toInt(), WallpaperColors.HINT_SUPPORTS_DARK_THEME)))

        // Colours that a live wallpaper names itself, with no picture counted: the main one is
        // whichever it likes, so nothing is known.
        assertEquals(WallpaperTone.Unknown, toneOf(colours(0xFFF4B6C2.toInt())))
        assertEquals(WallpaperTone.Unknown, toneOf(colours(0xFF101418.toInt())))
    }

    /** A picture of 100 by 100 pixels in [ground], with rows of it in other colours ([marks]). */
    private fun picture(ground: Int, vararg marks: Pair<IntRange, Int>): Bitmap {
        val picture = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        picture.eraseColor(ground)
        for ((rows, colour) in marks) for (y in rows) for (x in 0 until 100) picture.setPixel(x, y, colour)
        return picture
    }

    // Android 12, the first to pack the count this way, and a newer one. 13, 14 and 16 passed
    // too when this was written; each is a large download, so they are not run every time.
    @Test
    @Config(sdk = [31, 35], shadows = [Placed::class])
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aPalePictureIsBrightThoughItsMainColourIsAStrongOne() {
        // A pale pink with a few lines of a dark magenta: Android names the magenta as its main
        // colour and gives no hint.
        val pink = WallpaperColors.fromBitmap(picture(0xFFF6B4C6.toInt(), 40..45 to 0xFFB05478.toInt()))
        assertEquals(0, pink.colorHints and (WallpaperColors.HINT_SUPPORTS_DARK_TEXT or WallpaperColors.HINT_SUPPORTS_DARK_THEME))
        val shares = assertNotNull(sharesOf(pink), "what Android counted in it")
        assertEquals(100 * 100, shares.sumOf { it.second }, "every pixel in one of the colours")
        assertTrue(pink.primaryColor.luminance() < 0.18f, "by its main colour it would be a dark picture")
        assertEquals(WallpaperTone.Bright, toneOf(pink))

        // Half of it dark: white text with the stronger shadow reads on both halves.
        val halves = WallpaperColors.fromBitmap(picture(0xFFF4F1EA.toInt(), 50..99 to 0xFF1E2A22.toInt()))
        if (halves.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_THEME == 0) assertEquals(WallpaperTone.Unknown, toneOf(halves))

        // A mid-tone one too.
        val dusk = WallpaperColors.fromBitmap(picture(0xFF8A6FA8.toInt(), 0..30 to 0xFFC98AA0.toInt()))
        if (dusk.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_THEME == 0) assertEquals(WallpaperTone.Unknown, toneOf(dusk))

        // And where Android says it, its word counts.
        val white = WallpaperColors.fromBitmap(picture(0xFFF8F8F8.toInt()))
        assertEquals(WallpaperTone.Light, toneOf(white))
        val night = WallpaperColors.fromBitmap(picture(0xFF10141C.toInt()))
        assertEquals(WallpaperTone.Dark, toneOf(night))
    }

    @Test
    fun aSamsungPhoneSaysItOfAWallpaperThatReportsNoColours() {
        val resolver = activity.contentResolver
        assertNull(SamsungWallpaper.behind(resolver, SamsungWallpaper.STATUS_BAR), "another phone")
        Settings.System.putInt(resolver, SamsungWallpaper.STATUS_BAR, 1)
        Settings.System.putInt(resolver, SamsungWallpaper.FONT, 0)
        assertEquals(BarGround.Light, SamsungWallpaper.behind(resolver, SamsungWallpaper.STATUS_BAR))
        assertFalse(SamsungWallpaper.isLight(resolver, SamsungWallpaper.FONT))
        // A 0 is no word for a dark picture.
        Settings.System.putInt(resolver, SamsungWallpaper.STATUS_BAR, 0)
        assertNull(SamsungWallpaper.behind(resolver, SamsungWallpaper.STATUS_BAR))
    }

    // A Galaxy S24 (Android 17) names seven main colours where Android's own code names three.
    @Test
    @Config(sdk = [35], shadows = [Placed::class])
    fun samsungsSevenMainColoursAreReadToo() {
        val counted = List(90) { (if (it < 70) 0xFFF6B4C6.toInt() else 0xFF3C4348.toInt()) + it to 10 }
        val parcel = Parcel.obtain()
        parcel.writeInt(7)
        for ((colour, _) in counted.takeLast(7)) parcel.writeInt(colour)
        parcel.writeInt(counted.size)
        for ((colour, count) in counted) {
            parcel.writeInt(colour)
            parcel.writeInt(count)
        }
        parcel.writeInt(0)
        parcel.setDataPosition(0)
        val colours = WallpaperColors.CREATOR.createFromParcel(parcel)
        parcel.recycle()
        assertEquals(counted.toSet(), assertNotNull(sharesOf(colours)).toSet())
        assertEquals(WallpaperTone.Bright, toneOf(colours))
    }

    @Test
    @Config(sdk = [30], shadows = [Placed::class])
    fun beforeAndroid12TheMainColourDecides() {
        assertEquals(WallpaperTone.Bright, toneOf(colours(0xFFF4F4F4.toInt())))
        assertEquals(WallpaperTone.Unknown, toneOf(colours(0xFF7A6FA8.toInt())))
        assertEquals(WallpaperTone.Dark, toneOf(colours(0xFF101418.toInt())))
    }
}
