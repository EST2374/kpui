package dev.kpui

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What the place behind the system's bars looks like: backgrounds that end at a bar go on behind
 * it, lists scroll on behind the buttons, and the bars' signs follow what is drawn there. The
 * window is 200 by 200 with a status bar of 20 and a navigation bar of 30.
 */
class SystemBarsTest {
    private class Screen(private val content: Screen.() -> Element) : View() {
        var flag by state(false)
        var renders = 0

        override fun render(): Element {
            renders++
            return content()
        }
    }

    @BeforeTest
    fun aPhonesBars() {
        SystemAppearance.safeArea = Edges(20f, 0f, 30f, 0f)
    }

    @AfterTest
    fun none() {
        SystemAppearance.safeArea = Edges.Zero
        SystemAppearance.keyboardHeight = 0f
        SystemAppearance.barHasButtons = true
    }

    private val head = rgb(0x203040)
    private val page = rgb(0xF0F0F0)
    private val foot = rgb(0xFFFFFF)

    private fun window(content: Screen.() -> Element): Pair<Window, Screen> {
        val screen = Screen(content)
        val window = Window(FakeHost(), screen)
        window.draw(200f, 200f)
        return window to screen
    }

    private fun Window.redraw() = draw(200f, 200f)
    private fun Scene.boxOf(fill: Fill) = ops.filterIsInstance<DrawOp.Quad>().first { it.fill == fill }.bounds

    /** A root that pads its content by the safe area, as the components' `surface` does. */
    private fun root(block: Div.() -> Unit) = div {
        col(); sizeFull(); bg(page)
        style.padding = SystemAppearance.safeArea
        block()
    }

    @Test
    fun aHeaderAndAFooterGoOnBehindTheBarsNextToThem() {
        var pressed = 0
        val (window, _) = window {
            root {
                div { h(40.px); bg(head) }
                div { flex1() }
                div { h(50.px); bg(foot); onClick { pressed++ } }
            }
        }
        val scene = window.redraw()
        assertEquals(Rect(0f, 0f, 200f, 60f), scene.boxOf(head))
        assertEquals(Rect(0f, 120f, 200f, 80f), scene.boxOf(foot))
        // What is pressed is the box that was laid out.
        window.click(10f, 180f)
        assertEquals(0, pressed)
        window.click(10f, 160f)
        assertEquals(1, pressed)
    }

    @Test
    fun aLineACardAndABoxElsewhereDoNot() {
        val line = rgb(1)
        val card = rgb(2)
        val inner = rgb(3)
        val (window, _) = window {
            root {
                div { h(2.px); bg(line) }
                div { h(40.px); bg(inner) }
                div { flex1() }
                div { h(40.px); bg(card); rounded(8.px) }
            }
        }
        val scene = window.redraw()
        assertEquals(Rect(0f, 20f, 200f, 2f), scene.boxOf(line))
        assertEquals(Rect(0f, 22f, 200f, 40f), scene.boxOf(inner))
        assertEquals(Rect(0f, 130f, 200f, 40f), scene.boxOf(card))
    }

    @Test
    fun barsAtTheSidesAreFilledToo() {
        SystemAppearance.safeArea = Edges(20f, 30f, 0f, 10f)
        val left = rgb(1)
        val right = rgb(2)
        val (window, _) = window {
            root {
                div {
                    row(); flex1()
                    div { w(60.px); bg(left) }
                    div { flex1(); bg(right) }
                }
            }
        }
        val scene = window.redraw()
        assertEquals(Rect(0f, 0f, 70f, 200f), scene.boxOf(left))
        assertEquals(Rect(70f, 0f, 130f, 200f), scene.boxOf(right))
    }

    @Test
    fun aBoxThatHidesWhatFlowsOverLetsItsContentFillThePlaceBehindTheBars() {
        val (window, _) = window {
            root {
                div {
                    flex1(); col(); overflowHidden()
                    div { h(40.px); bg(head) }
                }
            }
        }
        val scene = window.redraw()
        assertEquals(Rect(0f, 0f, 200f, 60f), scene.boxOf(head))
        assertEquals(Rect(0f, 0f, 200f, 200f), scene.ops.filterIsInstance<DrawOp.PushClip>().single().bounds)
    }

    @Test
    fun aListScrollsOnBehindTheButtonsAndEndsAboveThem() {
        val (window, _) = window {
            root {
                div {
                    id("list"); flex1(); minH(0.px); col(); overflowYScroll()
                    for (i in 1..10) div { h(30.px); flexNone(); bg(rgb(i)) }
                }
            }
        }
        // Five rows fit; the sixth lies behind the buttons, no larger than it is, and fades out.
        var scene = window.redraw()
        assertEquals(Rect(0f, 170f, 200f, 30f), scene.boxOf(rgb(6)))
        assertEquals(Rect(0f, 20f, 200f, 180f), scene.ops.filterIsInstance<DrawOp.PushClip>().single().bounds)
        val veil = scene.ops.filterIsInstance<DrawOp.Quad>().single { it.fill is LinearGradient }
        // It begins above the bar and is the page's colour alone from where the signs begin.
        assertEquals(Rect(0f, 170f - BAR_FADE_RISE, 200f, 30f + BAR_FADE_RISE), veil.bounds)
        val stops = (veil.fill as LinearGradient).stops
        assertEquals(0f, stops.first().color.alpha / 255f)
        val closed = stops.first { it.color.alpha == 0xFF }
        assertEquals((BAR_FADE_RISE + 30f * BAR_FADE_CLOSED) / (30f + BAR_FADE_RISE), closed.position, 0.001f)
        assertEquals(0xFF, stops.last().color.alpha)
        // A row that ends at the bar fills nothing but itself.
        assertEquals(Rect(0f, 140f, 200f, 30f), scene.boxOf(rgb(5)))
        // At its end the last row is above the buttons, and nothing is left to fade.
        window.scroll(10f, 60f, 0f, 1000f)
        scene = window.redraw()
        assertEquals(170f, scene.boxOf(rgb(10)).bottom)
        assertTrue(scene.ops.none { it is DrawOp.Quad && it.fill is LinearGradient })
    }

    @Test
    fun aListOnAPageThatIsComingInFadesIntoThePagesColour() {
        val sheet = rgb(0x111111)
        val list = Screen {
            div {
                col(); sizeFull(); bg(sheet)
                div {
                    id("list"); flex1(); minH(0.px); col(); overflowYScroll()
                    repeat(10) { div { h(30.px); flexNone() } }
                }
            }
        }
        val (window, _) = window {
            root { div { flex1(); opacity(0.25f); child(list) } }
        }
        val veil = window.redraw().ops.filterIsInstance<DrawOp.Quad>().map { it.fill }.filterIsInstance<LinearGradient>().single()
        // Not into a mix of it and what still shines through, which the list's kept picture
        // would go on with once the page is there.
        assertEquals(sheet, veil.stops.last().color.withAlpha(1f))
    }

    @Test
    fun withoutButtonsAListShowsToTheEdgeAsItIs() {
        SystemAppearance.barHasButtons = false
        val (window, _) = window {
            root {
                div {
                    flex1(); minH(0.px); col(); overflowYScroll()
                    for (i in 1..10) div { h(30.px); flexNone(); bg(rgb(i)) }
                }
            }
        }
        val scene = window.redraw()
        assertEquals(Rect(0f, 170f, 200f, 30f), scene.boxOf(rgb(6)))
        assertTrue(scene.ops.none { it is DrawOp.Quad && it.fill is LinearGradient })
    }

    @Test
    fun atTheWindowsFootAFadeOfItsOwnGivesWayToTheOneBehindTheButtons() {
        val (window, _) = window {
            root {
                div {
                    id("list"); flex1(); minH(0.px); col(); overflowYScroll(); fadeFoot()
                    for (i in 1..10) div { h(30.px); flexNone(); bg(rgb(i)) }
                }
            }
        }
        fun fades() = window.redraw().ops.filterIsInstance<DrawOp.Quad>().filter { it.fill is LinearGradient }
        assertEquals(Rect(0f, 170f - BAR_FADE_RISE, 200f, 30f + BAR_FADE_RISE), fades().single().bounds)
        SystemAppearance.barHasButtons = false
        Kpui.invalidate()
        assertTrue(fades().isEmpty())
    }

    @Test
    fun aVirtualListHasRowsBehindTheButtons() {
        val (window, _) = window {
            root { list(100, estimatedHeight = 10.px, block = { flex1(); minH(0.px) }) { i -> h(10.px); bg(rgb(i + 1)) } }
        }
        window.redraw()
        val scene = window.redraw()
        for (i in 0 until 18) assertEquals(20f + 10f * i, scene.boxOf(rgb(i + 1)).y, "row $i")
    }

    @Test
    fun aUniformListHasRowsBehindTheButtons() {
        val (window, _) = window {
            root { uniformList(100, 10.px, block = { flex1(); minH(0.px) }) { i -> h(10.px); bg(rgb(i + 1)) } }
        }
        window.redraw()
        val scene = window.redraw()
        for (i in 0 until 18) assertEquals(20f + 10f * i, scene.boxOf(rgb(i + 1)).y, "row $i")
    }

    @Test
    fun aListEndsAtTheKeyboard() {
        SystemAppearance.safeArea = Edges(20f, 0f, 100f, 0f)
        SystemAppearance.keyboardHeight = 70f
        val (window, _) = window {
            root {
                div {
                    id("list"); flex1(); minH(0.px); col(); overflowYScroll()
                    for (i in 1..10) div { h(30.px); flexNone(); bg(rgb(i)) }
                }
            }
        }
        val scene = window.redraw()
        assertEquals(Rect(0f, 20f, 200f, 80f), scene.ops.filterIsInstance<DrawOp.PushClip>().single().bounds)
    }

    @Test
    fun aViewThatComesToABarOrLeavesItIsPaintedAgain() {
        // A view of its own, which nothing in it asks to render again.
        val part = Screen { div { h(40.px); bg(head) } }
        val (window, screen) = window {
            root {
                if (flag) div { h(20.px); flexNone() }
                child(part)
            }
        }
        assertEquals(Rect(0f, 0f, 200f, 60f), window.redraw().boxOf(head))
        screen.flag = true
        assertEquals(Rect(0f, 40f, 200f, 40f), window.redraw().boxOf(head))
        screen.flag = false
        assertEquals(Rect(0f, 0f, 200f, 60f), window.redraw().boxOf(head))
        assertEquals(1, part.renders)
    }

    @Test
    fun aViewInAListKeepsItsPictureAsItScrollsAlongTheBars() {
        val rows = List(10) { i -> Screen { div { h(30.px); bg(rgb(i + 1)) } } }
        val (window, _) = window {
            root {
                div {
                    id("list"); flex1(); minH(0.px); col(); overflowYScroll()
                    for (row in rows) child(row)
                }
            }
        }
        window.redraw()
        window.scroll(10f, 60f, 0f, 45f)
        val scene = window.redraw()
        for (i in 2..7) assertEquals(Rect(0f, 20f + 30f * (i - 1) - 45f, 200f, 30f), scene.boxOf(rgb(i)), "row $i")
    }

    @Test
    fun barsThatComeOrMoveAreFilledAnew() {
        val part = Screen { div { h(40.px); bg(head) } }
        val (window, _) = window { root { child(part) } }
        SystemAppearance.safeArea = Edges(0f, 0f, 30f, 0f)
        assertEquals(Rect(0f, 0f, 200f, 40f), window.redraw().boxOf(head))
        SystemAppearance.safeArea = Edges(24f, 0f, 30f, 0f)
        assertEquals(Rect(0f, 0f, 200f, 64f), window.redraw().boxOf(head))
    }

    @Test
    fun aBoxThatStaysWhereTheWindowGrowsLeavesTheBar() {
        val part = Screen { div { h(150.px); bg(head) } }
        val (window, _) = window { root { child(part) } }
        assertEquals(Rect(0f, 0f, 200f, 200f), window.redraw().boxOf(head))
        assertEquals(Rect(0f, 0f, 200f, 170f), window.draw(200f, 260f).boxOf(head))
        assertEquals(1, part.renders)
    }

    @Test
    fun aWindowOfTheHostsOwnHasNoBars() {
        val (window, _) = window { root { div { h(40.px); bg(head) } } }
        window.hasSystemBars = false
        window.refresh()
        assertEquals(Rect(0f, 20f, 200f, 40f), window.redraw().boxOf(head))
    }

    @Test
    fun eachBarsSignsFollowWhatIsDrawnBehindIt() {
        val (window, _) = window {
            root {
                reportContentBehindBars(dark = false, color = page)
                div { h(40.px); bg(head) }
                div { flex1() }
                div { h(50.px); bg(foot) }
            }
        }
        window.redraw()
        assertEquals(true, window.isDarkBehindStatusBar())
        assertEquals(false, window.isDarkBehindNavigationBar())
    }

    @Test
    fun withTheKeyboardOpenTheButtonsAtASideStillFollowWhatIsBehindThem() {
        // On its side: the buttons at the right, and at the foot nothing but the keyboard.
        SystemAppearance.safeArea = Edges(20f, 30f, 80f, 0f)
        SystemAppearance.keyboardHeight = 80f
        val (window, _) = window {
            div {
                row(); sizeFull(); bg(page)
                div { flex1() }
                div { w(30.px); bg(head) }
            }
        }
        assertEquals(true, window.isDarkBehindNavigationBar())
        // Upright they are at the foot of the keyboard, whose height is without them.
        SystemAppearance.safeArea = Edges(20f, 0f, 110f, 0f)
        window.redraw()
        assertEquals(false, window.isDarkBehindNavigationBar())
    }

    @Test
    fun aHostCanAskForTheColourAtTheFoot() {
        val (window, screen) = window {
            div { col(); sizeFull(); div { flex1() }; div { h(50.px); bg(if (flag) head else foot) } }
        }
        assertEquals(foot, window.colorAtFoot())
        screen.flag = true
        window.redraw()
        assertEquals(head, window.colorAtFoot())
    }

    @Test
    fun aStatusBarOverTheWindowCanLookLikeIt() {
        val sky = rgb(0x1B2240)
        val (window, screen) = window {
            root {
                reportContentBehindBars(dark = true, color = page)
                div { h(40.px); bg(if (flag) sky else head) }
            }
        }
        assertEquals(head, window.statusBarGround())
        screen.flag = true
        window.redraw()
        assertEquals(sky, window.statusBarGround())
        // Two halves side by side: the colour between them.
        val (halves, _) = window {
            div { row(); sizeFull(); div { flex1(); bg(rgb(0x000000)) }; div { flex1(); bg(rgb(0x204060)) } }
        }
        assertEquals(rgb(0x102030), halves.statusBarGround())
        SystemAppearance.safeArea = Edges.Zero
        window.redraw()
        assertEquals(null, window.statusBarGround())
    }

    @Test
    fun overAPictureAStatusBarTakesTheColourTheRootReported() {
        val (window, _) = window {
            div {
                col(); sizeFull(); bg(Color.Transparent)
                reportContentBehindBars(dark = true, color = page)
            }
        }
        assertEquals(page, window.statusBarGround())
    }

    @Test
    fun whereTheSceneDoesNotTellTheRootsWordCounts() {
        var said = true
        val (window, _) = window {
            div {
                col(); sizeFull(); bg(Color.Transparent)
                reportContentBehindBars(dark = said, color = Color.Transparent)
            }
        }
        window.redraw()
        assertEquals(true, window.isDarkBehindStatusBar())
        said = false
        window.refresh()
        window.redraw()
        assertEquals(false, window.isDarkBehindNavigationBar())
    }

    @Test
    fun theRootCanSayItForEachBarByItself() {
        val (window, _) = window {
            div {
                col(); sizeFull(); bg(Color.Transparent)
                reportContentBehindBars(dark = false, darkBehindButtons = true, color = Color.Transparent)
            }
        }
        window.redraw()
        assertEquals(false, window.isDarkBehindStatusBar())
        assertEquals(true, window.isDarkBehindNavigationBar())
    }

    /** A page of a light theme whose canvas shows something behind both bars that no box tells the colour of. */
    private fun overAPicture(ground: () -> Color = { page }, report: () -> Unit = { reportPageBehindBars(dark = false, color = page) }) = window {
        div {
            sizeFull(); bg(ground())
            report()
            if (!flag) canvas({ sizeFull() }) { circle(100f, 100f, 200f, head) }
        }
    }

    @Test
    fun overAPictureTheSignsFollowThePixelsThatTheHostSees() {
        val (window, screen) = overAPicture()
        assertEquals(false, window.isDarkBehindStatusBar())
        assertEquals(Rect(0f, 0f, 200f, 20f), window.unknownBehindStatusBar())
        assertEquals(Rect(0f, 170f, 200f, 30f), window.unknownBehindButtons())
        assertTrue(window.sawBehindStatusBar(rgb(0x102030)))
        assertTrue(window.sawBehindButtons(rgb(0xE0E0E0)))
        assertEquals(true, window.isDarkBehindStatusBar())
        assertEquals(rgb(0x102030), window.statusBarGround())
        assertEquals(false, window.isDarkBehindNavigationBar())
        // Hardly another colour is no news, and a middling one leaves the signs as they are.
        assertFalse(window.sawBehindStatusBar(rgb(0x122030)))
        assertTrue(window.sawBehindStatusBar(rgb(0x909090)))
        assertEquals(true, window.isDarkBehindStatusBar())
        // Where another window shows through, the page's word counts again.
        assertTrue(window.sawBehindStatusBar(null))
        assertEquals(false, window.isDarkBehindStatusBar())
        // Without the picture there is nothing to look at, and what is there now is what counts.
        window.sawBehindButtons(rgb(0x000000))
        screen.flag = true
        window.redraw()
        assertEquals(null, window.unknownBehindStatusBar())
        assertEquals(null, window.unknownBehindButtons())
        screen.flag = false
        window.redraw()
        assertEquals(false, window.isDarkBehindNavigationBar())
    }

    @Test
    fun aPictureThatMovesInLeavesTheSignsUntilTheHostLooked() {
        var dark = false
        val (window, screen) = overAPicture({ rgb(0x102030) }) { reportPageBehindBars(dark, color = page) }
        screen.flag = true
        window.redraw()
        assertEquals(null, window.unknownBehindStatusBar())
        assertEquals(true, window.isDarkBehindStatusBar())
        // From a dark box to a picture on the same light page: no flash of dark signs.
        screen.flag = false
        window.redraw()
        assertEquals(true, window.isDarkBehindStatusBar())
        // Another page, whose own word is the best guess about its picture.
        window.sawBehindStatusBar(rgb(0xE0E0E0))
        assertEquals(false, window.isDarkBehindStatusBar())
        dark = true
        screen.flag = true
        window.redraw()
        screen.flag = false
        window.redraw()
        assertEquals(true, window.isDarkBehindStatusBar())
    }

    @Test
    fun nobodyLooksWhereTheContentSaysItItself() {
        val (window, _) = overAPicture(report = { reportContentBehindBars(dark = true, color = head) })
        assertEquals(null, window.unknownBehindStatusBar())
        assertEquals(null, window.unknownBehindButtons())
        window.sawBehindStatusBar(foot)
        assertEquals(true, window.isDarkBehindStatusBar())
        assertEquals(head, window.statusBarGround())
    }

    @Test
    fun aVeilOverPicturesTellsEnough() {
        val (window, _) = window {
            div {
                sizeFull(); relative()
                reportPageBehindBars(dark = true, color = head)
                canvas({ sizeFull() }) {
                    circle(100f, 100f, 200f, head)
                    quad(Rect(0f, 0f, 200f, 200f), page.withAlpha(0.9f))
                }
            }
        }
        assertEquals(null, window.unknownBehindButtons())
        assertEquals(false, window.isDarkBehindNavigationBar())
    }

    @Test
    fun theBarsAreLookedAtSeldomWhereNothingChangesAndAlwaysAtTheEnd() {
        val glances = BarGlances()
        var now = 1000L
        assertEquals(100, glances.frame(now))
        // One look for many frames.
        repeat(5) { now += 8; assertEquals(-1, glances.frame(now)) }
        glances.looking()
        // Nothing came after it: that was the last frame, and nobody looks again.
        assertEquals(-1, glances.looked(true))
        now += 8
        assertEquals(100, glances.frame(now))
        glances.looking()
        glances.frame(now + 8)
        assertEquals(200, glances.looked(false))
        // An animation elsewhere on the page: ever more seldom, up to a limit.
        val waits = List(5) {
            glances.looking()
            now += 100
            glances.frame(now)
            glances.looked(false)
        }
        assertEquals(listOf(400L, 800L, 1600L, 1600L, 1600L), waits)
        // As soon as something changes, as often as at first; and after a rest too.
        glances.looking()
        glances.frame(now)
        assertEquals(100, glances.looked(true))
        glances.looking()
        assertEquals(-1, glances.looked(false))
        assertEquals(100, glances.frame(now + 5000))
    }

    @Test
    fun pixelsHaveAColourOnAverageWhereTheyAreOpaque() {
        assertEquals(rgb(0x204060), averageOfPixels(intArrayOf(rgb(0x000000).argb, rgb(0x4080C0).argb, 0), 2))
        assertEquals(null, averageOfPixels(intArrayOf(rgb(0x4080C0).argb, 0), 2))
    }

    @Test
    fun aSceneTellsTheColourAtAPoint() {
        val scene = Scene()
        assertEquals(0, scene.colorAt(5f, 5f).alpha)
        scene.quad(Rect(0f, 0f, 100f, 100f), Corners.Zero, Color.White)
        assertEquals(Color.White, scene.colorAt(5f, 5f))
        // A clip and a layer count.
        scene.pushClip(Rect(50f, 0f, 50f, 100f))
        scene.quad(Rect(0f, 0f, 100f, 100f), Corners.Zero, Color.Black)
        scene.popClip()
        assertEquals(Color.White, scene.colorAt(5f, 5f))
        assertEquals(Color.Black, scene.colorAt(55f, 5f))
        scene.pushLayer(0.5f)
        scene.quad(Rect(0f, 0f, 10f, 10f), Corners.Zero, Color.Black)
        scene.popLayer()
        assertEquals(rgb(0x808080), scene.colorAt(5f, 5f))
        // A layer that is still open is the ground of what comes into it, however faint it is.
        scene.pushLayer(0.5f)
        scene.quad(Rect(0f, 0f, 10f, 10f), Corners.Zero, Color.White)
        scene.pushLayer(0.5f)
        scene.quad(Rect(0f, 0f, 10f, 10f), Corners.Zero, Color.Black)
        assertEquals(Color.Black, scene.colorAt(5f, 5f))
        scene.popLayer()
        assertEquals(rgb(0x808080), scene.colorAt(5f, 5f))
        scene.popLayer()
        // Something drawn hides what was known, until a box covers it.
        scene.circle(20f, 20f, 10f, Color.Black)
        assertTrue(scene.colorAt(20f, 20f).alpha < 0xFF)
        scene.quad(Rect(0f, 0f, 40f, 40f), Corners.Zero, linearGradient(90f, Color.Black, Color.White))
        assertEquals(rgb(0x808080), scene.colorAt(20f, 20f))
    }

    @Test
    fun thePagesBesideTheOneShownStayOutOfTheBarsAtTheSides() {
        // A phone held sideways: the camera at the left, the buttons at the right.
        SystemAppearance.safeArea = Edges(20f, 30f, 0f, 10f)
        val (window, _) = window {
            root { pager(3, 1, {}, block = { flex1() }) { index -> text("P$index") } }
        }
        val scene = window.redraw()
        assertTrue(window.shows("P1"))
        val clip = scene.ops.filterIsInstance<DrawOp.PushClip>().minBy { it.bounds.width }.bounds
        assertEquals(10f, clip.left)
        assertEquals(170f, clip.right)
    }
}
