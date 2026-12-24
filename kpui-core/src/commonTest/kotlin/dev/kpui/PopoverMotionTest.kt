package dev.kpui

import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class MotionView(private val content: MotionView.() -> Element) : View() {
    var open by state(false)
    var step by state(0)
    var closes = 0
    val log = ArrayList<String>()

    override fun render(): Element = content()
}

/** A view that shows another one while [shown], to take a popover's view away from under it. */
private class Around(private val inner: View) : View() {
    var showing by state(true)

    override fun render(): Element = div {
        sizeFull()
        if (showing) child(inner)
    }
}

/**
 * Popovers come in and go out with motion (roadmap I3b, `docs/LOOK.md`): what is painted in
 * which frame, and that the motion never stands between the user and the popover.
 */
class PopoverMotionTest {
    private val green = rgb(0x00AA00)
    private val dim = Color(0x80000000.toInt())
    private val host = FakeHost()
    private var now = 1_000_000_000L
    private lateinit var window: Window
    private lateinit var view: MotionView

    @AfterTest
    fun reset() {
        SystemAppearance.motion = MotionPreference.Full
        if (::window.isInitialized) window.dispose()
    }

    private fun start(content: MotionView.() -> Element) {
        view = MotionView(content)
        window = Window(host, view)
        frame()
    }

    /** Draws a frame [afterMillis] later than the last one. */
    private fun frame(afterMillis: Long = 0L): Scene {
        now += afterMillis * 1_000_000L
        window.testNanos = now
        return window.draw(200f, 200f, 1f, now)
    }

    /** Lets [millis] pass without a frame, as a window that has nothing to draw does. */
    private fun idle(millis: Long) {
        now += millis * 1_000_000L
        window.testNanos = now
    }

    /** Where the popover's box is painted, wherever its hitbox is; `null` if it is not painted. */
    private fun painted(): Rect? = window.scene.ops.filterIsInstance<DrawOp.Quad>().firstOrNull { it.fill == green }?.bounds

    private fun layers(): List<Float> = window.scene.ops.filterIsInstance<DrawOp.PushLayer>().map { it.opacity }

    private fun near(expected: Float, actual: Float) = assertTrue(abs(expected - actual) < 0.01f, "expected $expected, was $actual")

    private fun has(key: String) = window.find { it.key == key }.isNotEmpty()

    /** A button with a popover below it, over a page that takes presses. */
    private fun menu(motion: PopoverMotion? = null, onPage: Boolean = false): MotionView.() -> Element = {
        div {
            sizeFull(); col()
            if (onPage) div { grow() }
            div {
                id("anchor"); w(60.px); h(20.px); focusable()
                val menu = popover(open, onClose = { closes++; open = false }) {
                    size(40.px); bg(green)
                    div { id("item"); h(20.px); focusable(); onClick { log.add("item") }; text("Item") }
                }
                if (motion != null) menu.motion(motion)
            }
            if (!onPage) div { id("page"); grow(); onClick { log.add("page") } }
        }
    }

    @Test
    fun aPopoverFadesInOutOfItsAnchorAndCanBePressedFromItsFirstFrame() {
        start(menu())
        assertNull(painted())
        view.open = true
        frame()
        // A frame's time on its way in the frame it opens in: there, but faint, and still a
        // few pixels up, where it comes out of its anchor.
        val place = Rect(8f, 24f, 40f, 40f)
        val first = painted()!!
        assertTrue(first.y < 24f && first.y >= 18f, "it comes down out of its anchor: $first")
        assertEquals(8f, first.x)
        val faint = layers().single()
        assertTrue(faint > 0f && faint < 0.5f, "faint at first: $faint")
        // What can be pressed is in place already: a press is meant for where it will be.
        assertEquals(place, window.boundsOf("box"))
        assertTrue(window.hasOpenPopover)
        window.click("item")
        assertEquals(listOf("item"), view.log)

        // Half its time later it is most of the way: it slows into place.
        frame(59)
        near(0.875f, layers().single())
        assertEquals(23f, painted()!!.y)
        assertEquals(place, window.boundsOf("box"))

        frame(75)
        assertEquals(emptyList(), layers())
        assertEquals(place, painted())
        // In place, nothing asks for frames any more.
        val asked = host.frames
        frame(16)
        assertEquals(asked, host.frames)
    }

    @Test
    fun aPopoverThatFlippedAboveItsAnchorMovesUpIntoPlace() {
        start(menu(onPage = true))
        view.open = true
        frame()
        // No room below the button at the window's bottom edge: above it, 4 px away.
        assertEquals(Rect(8f, 136f, 40f, 40f), window.boundsOf("box"))
        val first = painted()!!
        assertTrue(first.y > 136f && first.y <= 142f, "it comes up out of its anchor: $first")
        frame(200)
        assertEquals(136f, painted()!!.y)
    }

    @Test
    fun aClosedPopoverGoesOutAsAPictureThatTakesNoInput() {
        start(menu())
        val anchor = window.find { it.key == "anchor" }.single().id!!
        window.focus(anchor)
        view.open = true
        frame()
        frame(200)
        assertTrue(window.shows("Item"))
        assertFalse(window.isFocused(anchor), "focus is in the popover")

        view.open = false
        frame(50)
        // Closed for everything but the eye: no popover, nothing of it to find or to press,
        // and focus is back where it was.
        assertFalse(window.hasOpenPopover)
        assertFalse(has("box"))
        assertFalse(has("item"))
        assertFalse(window.shows("Item"), "a picture of a text is no text to click")
        assertTrue(window.isFocused(anchor))
        // Half its time out, it is still mostly there, on its way back into the anchor.
        near(0.875f, layers().single())
        assertEquals(23f, painted()!!.y)
        assertTrue(window.scene.ops.any { it is DrawOp.Text && it.layout.text == "Item" })
        // A press where it is painted goes to what is below it, and nobody is asked to close it.
        window.click(28f, 54f)
        assertEquals(listOf("page"), view.log)
        assertEquals(0, view.closes)

        frame(30)
        val late = layers().single()
        assertTrue(late < 0.875f && late > 0f, "it speeds up as it leaves: $late")
        frame(30)
        assertNull(painted())
        assertEquals(emptyList(), layers())
        val asked = host.frames
        frame(16)
        assertEquals(asked, host.frames)
    }

    @Test
    fun aPopoverClosedAfterRestingGoesOutOverItsWholeWay() {
        // A phone draws no frames while a popover rests, unlike a desktop under a moving mouse:
        // the seconds before it closes are no part of its way out (seen on a Galaxy S24, where
        // dialogs and menus vanished in one frame).
        start(menu())
        view.open = true
        frame()
        frame(200)
        assertNotNull(painted())
        idle(2_000)
        view.open = false
        frame(16)
        // One frame's time out of its 100 ms: still nearly all there.
        assertFalse(window.hasOpenPopover)
        assertNotNull(painted(), "it goes out instead of vanishing")
        assertTrue(layers().single() > 0.99f, "barely faded: ${layers()}")
        frame(34)
        near(0.875f, layers().single())
        frame(60)
        assertNull(painted())
    }

    @Test
    fun openingAPopoverOnItsWayOutTurnsItBackFromWhereItIs() {
        start(menu())
        view.open = true
        frame()
        frame(200)
        view.open = false
        frame(50)
        near(0.875f, layers().single())
        view.open = true
        frame(15)
        // Half way out, and a tenth of its way in again since: neither from nothing nor at once.
        near(0.936f, layers().single())
        assertTrue(window.hasOpenPopover)
        assertTrue(has("item"))
        frame(200)
        assertEquals(emptyList(), layers())
        assertEquals(Rect(8f, 24f, 40f, 40f), painted())
    }

    @Test
    fun closingAPopoverOnItsWayInTurnsItBackFromWhereItIs() {
        start(menu())
        view.open = true
        frame()
        frame(59)
        near(0.875f, layers().single())
        view.open = false
        frame(10)
        // Half way in, and a tenth of its way out since.
        near(0.784f, layers().single())
        assertFalse(window.hasOpenPopover)
        frame(45)
        assertNull(painted())
    }

    @Test
    fun aPopoverThatIsNoLongerBuiltGoesOutLikeOneThatClosed() {
        start {
            div {
                sizeFull()
                if (open) popover(true, onClose = {}) { size(40.px); bg(green) }
            }
        }
        view.open = true
        frame()
        frame(200)
        view.open = false
        frame(50)
        near(0.875f, layers().single())
        assertNotNull(painted())
    }

    @Test
    fun aPopoverWhoseViewLeavesGoesWithItAtOnce() {
        val inner = MotionView {
            div { size(20.px); popover(open, onClose = {}) { size(40.px); bg(green) } }
        }
        val around = Around(inner)
        window = Window(host, around)
        frame()
        inner.open = true
        frame()
        frame(200)
        assertNotNull(painted())
        // Closed in a view inside another, it goes out like any other.
        inner.open = false
        frame(50)
        near(0.875f, layers().single())
        inner.open = true
        frame(200)
        assertEquals(emptyList(), layers())
        // The screen is taken away from under its menu: nothing of it stays behind.
        around.showing = false
        frame(16)
        assertNull(painted())
        assertEquals(emptyList(), layers())
    }

    @Test
    fun aDialogRisesIntoPlaceWithItsScrimAndLeavesWithIt() {
        start {
            div {
                sizeFull()
                div { id("page"); sizeFull(); onClick { log.add("page") } }
                popover(open, onClose = { closes++; open = false }, placement = Placement.Center, modal = true, scrimColor = dim) {
                    size(40.px); bg(green)
                }.motion(PopoverMotion.shift(200, 150, 10f))
            }
        }
        view.open = true
        frame()
        fun scrim() = window.scene.ops.filterIsInstance<DrawOp.Quad>().firstOrNull { it.fill == dim }?.bounds
        assertEquals(Rect(0f, 0f, 200f, 200f), scrim())
        // The scrim and the box, equally faint; the box a little below the middle.
        var faint = layers()
        assertEquals(2, faint.size)
        assertEquals(faint[0], faint[1])
        assertTrue(faint[0] > 0f && faint[0] < 0.5f)
        assertTrue(painted()!!.y > 80f && painted()!!.y <= 90f)
        frame(200)
        assertEquals(emptyList(), layers())
        assertEquals(Rect(80f, 80f, 40f, 40f), painted())
        // A press on the scrim closes it; on its way out, the scrim takes nothing.
        window.click(10f, 10f)
        assertEquals(1, view.closes)
        frame(75)
        assertEquals(Rect(0f, 0f, 200f, 200f), scrim())
        faint = layers()
        assertEquals(2, faint.size)
        near(0.875f, faint[0])
        near(0.875f, faint[1])
        assertEquals(81f, painted()!!.y)
        window.click(10f, 10f)
        assertEquals(listOf("page"), view.log)
        assertEquals(1, view.closes)
        frame(80)
        assertNull(scrim())
        assertNull(painted())
    }

    /** The layer of a popover that is drawn at another size than its own, if one is painted. */
    private fun grown(): DrawOp.PushLayer? = window.scene.ops.filterIsInstance<DrawOp.PushLayer>().firstOrNull { it.scale != 1f }

    @Test
    fun aPopoverThatGrowsUnfoldsFromItsAnchorWithItsBoxInPlace() {
        start(menu(PopoverMotion.grow(150, 100, 0.9f)))
        view.open = true
        frame()
        // Painted where it belongs, in a layer that is drawn smaller: the middle of the side
        // at the anchor stays where it is, below the anchor's middle (the anchor is 60 wide).
        val place = Rect(8f, 24f, 40f, 40f)
        assertEquals(place, painted())
        assertEquals(place, window.boundsOf("box"))
        val first = grown()!!
        assertTrue(first.opacity > 0f && first.opacity < 0.5f, "faint at first: ${first.opacity}")
        assertTrue(first.scale > 0.9f && first.scale < 0.95f, "small at first: ${first.scale}")
        assertEquals(30f, first.originX)
        assertEquals(24f, first.originY)
        assertEquals(1, layers().size)
        // What can be pressed is at its full size already.
        window.click("item")
        assertEquals(listOf("item"), view.log)

        frame(59)
        near(0.875f, grown()!!.opacity)
        near(0.9875f, grown()!!.scale)
        frame(75)
        assertEquals(emptyList(), layers())
        assertEquals(place, painted())

        // Going out it shrinks back into the same point, as a picture.
        view.open = false
        frame(50)
        assertFalse(has("box"))
        near(0.875f, grown()!!.opacity)
        near(0.9875f, grown()!!.scale)
        assertEquals(30f, grown()!!.originX)
        assertEquals(24f, grown()!!.originY)
        assertEquals(place, painted())
        frame(60)
        assertNull(painted())
        assertEquals(emptyList(), layers())
    }

    @Test
    fun whatGrowsDoesSoOutOfTheSideItHangsFromOrAroundItsMiddle() {
        // Flipped above its button at the window's bottom edge: out of its bottom edge.
        start(menu(PopoverMotion.grow(150, 100), onPage = true))
        view.open = true
        frame()
        assertEquals(Rect(8f, 136f, 40f, 40f), window.boundsOf("box"))
        assertEquals(30f, grown()!!.originX)
        assertEquals(176f, grown()!!.originY)
        window.dispose()

        // A dialog in the middle of the window: around its own middle, with its scrim fading.
        start {
            div {
                sizeFull()
                popover(open, onClose = { open = false }, placement = Placement.Center, modal = true, scrimColor = dim) {
                    size(40.px); bg(green)
                }.motion(PopoverMotion.grow(200, 150))
            }
        }
        view.open = true
        frame()
        val dialog = grown()!!
        assertEquals(100f, dialog.originX)
        assertEquals(100f, dialog.originY)
        assertTrue(dialog.scale >= 0.96f && dialog.scale < 0.98f, "from 96 % of its size: ${dialog.scale}")
        assertEquals(2, layers().size)
        assertEquals(Rect(80f, 80f, 40f, 40f), painted())
    }

    @Test
    fun withLessMotionWhatWouldGrowOnlyFades() {
        SystemAppearance.motion = MotionPreference.Reduced
        start(menu(PopoverMotion.grow(150, 100, 0.9f)))
        view.open = true
        frame()
        assertNull(grown())
        assertTrue(layers().single() < 1f)
    }

    @Test
    fun aSheetSlidesOutAndItsScrimFadesWithTheDistance() {
        start {
            div {
                sizeFull()
                popover(open, onClose = { closes++; open = false }, placement = Placement.Bottom, modal = true, scrimColor = dim) {
                    h(80.px); bg(green)
                }
            }
        }
        view.open = true
        frame()
        frame(300)
        assertEquals(120f, painted()!!.y)
        view.open = false
        frame(100)
        // Half its time out: an eighth of its height down, and not faded itself.
        assertFalse(has("box"))
        assertEquals(130f, painted()!!.y)
        near(0.875f, layers().single())
        frame(110)
        assertNull(painted())
    }

    @Test
    fun aSheetLetGoToCloseGoesOnFromUnderTheFinger() {
        start {
            div {
                sizeFull()
                popover(open, onClose = { closes++; open = false }, placement = Placement.Bottom, modal = true) {
                    h(80.px); bg(green)
                }
            }
        }
        view.open = true
        frame()
        frame(300)
        window.mouseDown(100f, 150f)
        window.mouseMove(100f, 170f)
        window.mouseMove(100f, 190f)
        frame(100)
        // 40 px less the slop before it follows.
        assertEquals(152f, painted()!!.y)
        window.mouseUp(100f, 190f)
        assertEquals(1, view.closes)
        frame()
        assertFalse(window.hasOpenPopover)
        assertEquals(152f, painted()!!.y, "it does not jump back up before it leaves")
        frame(30)
        assertTrue(painted()!!.y > 152f)
        frame(270)
        assertNull(painted())
    }

    /** An open sheet 160 px tall at the bottom of the window, let go of [at] this far down after a drag at [speed]. */
    private fun sheetLetGo(at: Float, speed: Float) {
        start {
            div {
                sizeFull()
                popover(open, onClose = { closes++; open = false }, placement = Placement.Bottom, modal = true) {
                    h(160.px); bg(green)
                }
            }
        }
        view.open = true
        frame()
        frame(400)
        window.mouseDown(100f, 50f)
        // A slow drag down past the slop, 8 px.
        window.mouseMove(100f, 60f)
        window.mouseMove(100f, 58f + at)
        frame(16)
        assertEquals(40f + at, painted()!!.y)
        window.withReleaseVelocity(0f, speed) { window.mouseUp(100f, 58f + at) }
    }

    @Test
    fun aSheetLetGoToCloseLeavesAsFastAsTheFingerWas() {
        sheetLetGo(at = 60f, speed = 400f)
        assertEquals(1, view.closes)
        // It is on its way since the frame the finger lifted after, and goes on without a jerk.
        frame(8)
        val first = painted()!!.y - 100f
        assertTrue(first >= 3f && first < 7f, "3.2 px are the finger's speed, was $first")
        frame(300)
        assertNull(painted())
        assertFalse(window.hasOpenPopover)
    }

    @Test
    fun aSheetLetGoShortOfClosingFirstGoesOnTheFingersWay() {
        sheetLetGo(at = 30f, speed = 600f)
        assertEquals(0, view.closes)
        frame(8)
        assertTrue(painted()!!.y > 70f, "down with the finger, before it turns: ${painted()!!.y}")
        frame(400)
        assertEquals(40f, painted()!!.y)
    }

    @Test
    fun aFlickUpKeepsASheetHoweverFarItWasPulled() {
        sheetLetGo(at = 100f, speed = -1_500f)
        assertEquals(0, view.closes)
        frame(8)
        val first = painted()!!.y
        assertTrue(first <= 128f && first > 40f, "up at the finger's speed: $first")
        frame(400)
        assertEquals(40f, painted()!!.y)
    }

    @Test
    fun aSheetCaughtOnItsWayBackStaysUnderTheFinger() {
        sheetLetGo(at = 38f, speed = 0f)
        frame(16)
        val at = painted()!!.y
        assertTrue(at > 50f && at < 78f)
        window.mouseDown(100f, 90f)
        window.mouseMove(100f, 98f)
        frame()
        assertEquals(at, painted()!!.y, 0.01f)
        window.mouseMove(100f, 108f)
        frame()
        assertEquals(at + 10f, painted()!!.y, 0.01f)
    }

    @Test
    fun aPopoverOnHoverOnlyFades() {
        start {
            div {
                sizeFull()
                div { id("anchor"); mt(100.px); w(60.px); h(20.px); popoverOnHover(delayMillis = 0) { size(40.px); bg(green) } }
            }
        }
        window.mouseMove(10f, 110f)
        frame()
        frame()
        val place = painted()!!
        assertEquals(54f, place.y, "above its anchor, in place from the first frame")
        assertTrue(layers().single() < 1f)
        frame(100)
        assertEquals(emptyList(), layers())
        window.mouseMove(150f, 20f)
        frame(30)
        assertEquals(place, painted())
        assertTrue(layers().single() < 1f)
        frame(50)
        assertNull(painted())
    }

    @Test
    fun withoutMotionAPopoverIsThereAndGoneAtOnce() {
        start(menu(PopoverMotion.None))
        view.open = true
        frame()
        assertEquals(Rect(8f, 24f, 40f, 40f), painted())
        assertEquals(emptyList(), layers())
        // No motion asks for a frame after the one that shows it, or after the one that hides it.
        var asked = host.frames
        frame(16)
        assertEquals(asked, host.frames)
        view.open = false
        frame()
        assertNull(painted())
        asked = host.frames
        frame(16)
        assertEquals(asked, host.frames)
    }

    @Test
    fun theSystemsWishForLessMotionMakesPopoversFadeOrShowAtOnce() {
        SystemAppearance.motion = MotionPreference.Reduced
        start(menu())
        view.open = true
        frame()
        // Faint, but in place: nothing travels.
        assertEquals(Rect(8f, 24f, 40f, 40f), painted())
        assertTrue(layers().single() < 1f)
        // And for a tenth of a second at most, whatever its own motion says.
        frame(84)
        assertEquals(emptyList(), layers())
        view.open = false
        frame(50)
        assertEquals(Rect(8f, 24f, 40f, 40f), painted())
        assertTrue(layers().single() < 1f)
        frame(60)
        assertNull(painted())

        SystemAppearance.motion = MotionPreference.None
        view.open = true
        frame()
        assertEquals(Rect(8f, 24f, 40f, 40f), painted())
        assertEquals(emptyList(), layers())
        view.open = false
        frame()
        assertNull(painted())
    }

    @Test
    fun whatIsOpenInTheWindowsFirstFrameComesWithTheWindow() {
        start {
            div { sizeFull(); div { w(60.px); h(20.px); popover(true, onClose = {}) { size(40.px); bg(green) } } }
        }
        assertEquals(emptyList(), layers())
        assertEquals(Rect(8f, 24f, 40f, 40f), painted())
    }

    @Test
    fun motionsCompareByWhatTheyDoAndScale() {
        assertEquals(PopoverMotion.shift(150, 100, 6f), PopoverMotion.shift(150, 100, 6f))
        assertFalse(PopoverMotion.fade(150, 100) == PopoverMotion.shift(150, 100, 0f))
        assertEquals(PopoverMotion.shift(300, 200, 6f), PopoverMotion.shift(150, 100, 6f).scaled(2f))
        assertEquals(PopoverMotion.None, PopoverMotion.fade(100, 75).scaled(0f))
        assertEquals("PopoverMotion.slide(250, 200)", PopoverMotion.slide(250, 200).toString())
        assertEquals("PopoverMotion.grow(200, 150, 0.96)", PopoverMotion.grow(200, 150).toString())
        assertEquals(PopoverMotion.grow(400, 300, 0.9f), PopoverMotion.grow(200, 150, 0.9f).scaled(2f))
        assertFalse(PopoverMotion.grow(200, 150, 0.9f) == PopoverMotion.grow(200, 150))
        assertFalse(PopoverMotion.grow(200, 150, 1f) == PopoverMotion.fade(200, 150))
        assertEquals(1f, PopoverMotion.shift(150, 100, 6f).from)
        // Leaving is coming in, backwards.
        for (t in listOf(0f, 0.25f, 0.5f, 1f)) near(1f - Easing.EaseOut.transform(1f - t), Easing.EaseIn.transform(t))
    }
}
