package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import dev.kpui.desktop.SkiaTextSystem
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A row that starts with an empty text, which must take no room. */
private class EmptyTextRow : View() {
    override fun render(): Element = div { row(); text(""); text("visible") }
}

/** A label, a heading and a text field side by side, on one baseline. */
private class BaselineRow : View() {
    override fun render(): Element = div {
        row(); itemsBaseline(); gap(8.px)
        text("Name") { size(12.px) }
        text("Heading") { size(28.px) }
        textField("Field") {}.w(120)
    }
}

/** Every component stacked in a 16 px padded column, each 200 px wide where that matters. */
private class Form : View() {
    var clicks by state(0)
    var checked by state(false)
    var on by state(false)
    var choice by state("a")
    var level by state(0f)
    var name by state("")

    override fun render(): Element = surface {
        col(); gap(16.px); p(16.px)
        // Tests find these by their labels, or by an id where there is none.
        button("Click", ButtonVariant.Primary) { onClick { clicks++ } }
        checkbox(checked, "Check", style = { id("check") }) { checked = it }
        switch(on, style = { id("switch") }) { on = it }
        slider(level, style = { id("level"); w(200.px) }) { level = it }
        textField(name, style = { id("name"); w(200.px) }) { name = it }
        radio(choice == "b", "B") { choice = "b" }
    }
}

/** A field for a secret, as the editor's form for a computer's token has. */
private class TokenForm : View() {
    var token by state("")

    override fun render(): Element = div {
        p(16.px)
        textField(token, placeholder = "Token", style = { id("token"); w(200.px); password() }) { token = it }
    }
}

/** A card that is a view of its own, as the items of a list would be. */
private class CardView(private val index: Int) : View() {
    var clicks by state(0)
    var renders = 0

    override fun render(): Element {
        renders++
        return div {
            card {
                col(); gap(8.px)
                heading("Card $index", level = 2)
                caption("Clicked $clicks times")
                button("Click") { onClick { clicks++ } }
            }
        }
    }
}

/** A scrolling page of [CardView]s; the banner pushes them down by a fraction of a device pixel. */
private class CardPage : View() {
    val cards = List(6) { CardView(it) }
    var banner by state(false)

    override fun render(): Element = surface {
        div {
            sizeFull(); overflowYScroll(); col(); gap(12.px); p(16.px)
            if (banner) text("Banner") { h(21.px) }
            for (item in cards) child(item)
        }
    }
}

private object NewNote : Action
private object RenameNote : Action

/** A menu bar and a command palette over a notes editor, whose actions they send. */
private class Commands : View() {
    var openMenu by state<String?>(null)
    var paletteOpen by state(false)
    var query by state("")
    val log = ArrayList<String>()

    override fun render(): Element = surface {
        col(); sizeFull()
        onAction<ToggleCommandPalette> { paletteOpen = !paletteOpen; query = "" }
        menuBar(openMenu, onOpen = { openMenu = it }) {
            menu("File") {
                action(NewNote)
                action(RenameNote)
            }
            menu("Edit") { item("Nothing") {} }
        }
        div {
            id("notes"); flex1(); focusable(); keyContext("Notes")
            onAction<NewNote> { log.add("new") }
        }
        commandPalette(paletteOpen, onClose = { paletteOpen = false }, query, { query = it }, commands = listOf(RenameNote))
    }
}

/** A menu, a dialog and a tooltip, each on a button of its own. */
private class Overlays : View() {
    var menuOpen by state(false)
    var dialogOpen by state(false)
    var chosen by state("")

    override fun render(): Element = surface {
        col(); gap(8.px); p(8.px)
        button("Menu") {
            id("menu-button")
            onClick { menuOpen = !menuOpen }
            menu(menuOpen, onClose = { menuOpen = false }) {
                item("One") { chosen = "One" }
                item("Two", enabled = false) { chosen = "Two" }
                separator()
                item("Three", shortcut = "F3") { chosen = "Three" }
            }
        }
        button("Dialog") {
            onClick { dialogOpen = true }
            dialog(dialogOpen, onClose = { dialogOpen = false }, title = "Sure?") {
                button("Yes") { onClick { chosen = "Yes"; dialogOpen = false } }
            }
        }
        button("Tip") { tooltip("Hello there", delayMillis = 200) }
    }
}

/** Records the theme it rendered with. */
private class ThemeProbe : View() {
    var seen: Theme? = null
    var renders = 0

    override fun render(): Element {
        renders++
        seen = theme
        return div { size(10.px) }
    }
}

/** A light page with a dark part, in which a button has a menu open and a view is embedded. */
private class ThemedPart : View() {
    var menuOpen by state(true)
    var part by state(Theme.dark())
    val inner = ThemeProbe()

    override fun render(): Element = surface {
        col(); gap(8.px); p(8.px)
        button("Outside") {}
        themed(part) {
            col(); gap(8.px); p(8.px); bg(theme.palette.window)
            button("Inside") { menu(menuOpen, onClose = { menuOpen = false }) { item("Item") {} } }
            child(inner)
        }
    }
}

/** A page whose button switches the themes it is shown under to dark, as a settings page would. */
private class ModeSwitch : View() {
    override fun render(): Element = surface {
        val themes = themes()
        p(8.px)
        button("Dark") { onClick { themes.mode = ThemeMode.Dark } }
    }
}

/** Every component in a block, as most code writes it. [Chained] makes the same in a chain. */
private class Blocks : View() {
    var clicks by state(0)

    override fun render(): Element = surface {
        col(); gap(12.px); p(16.px)
        heading("Twins", level = 2)
        card {
            row(); itemsCenter(); gap(8.px)
            div { size(32.px); roundedFull(); bg(theme.palette.accent) }
            div {
                col(); flex1()
                text("Ada") { weight(FontWeight.SemiBold) }
                caption("Engineer")
            }
            button("Follow", ButtonVariant.Primary) {
                onClick { clicks++ }
                tooltip("Follow Ada")
                menu(false, onClose = {}) { item("Mute") {} }
            }
        }
        divider()
        checkbox(true, "Check") {}
        radio(false, "Radio") {}
        switch(true) {}
        slider(0.25f, style = { w(200.px) }) {}
        textField("text", style = { w(200.px) }) {}
        progressBar(0.5f) { w(200.px) }
    }
}

/**
 * The same in the chained style. There is no block around these calls, so each is the builder
 * without a receiver, and whole numbers are steps of the theme's spacing unit.
 */
private class Chained : View() {
    var clicks by state(0)

    override fun render(): Element = surface().col().gap(3).p(4)
        .child(heading("Twins", level = 2))
        .child(
            card().row().itemsCenter().gap(2)
                .child(div().size(8).roundedFull().bg(theme.palette.accent))
                .child(div().col().flex1().child(text("Ada").weight(FontWeight.SemiBold)).child(caption("Engineer")))
                .child(
                    button("Follow", ButtonVariant.Primary).onClick { clicks++ }.tooltip("Follow Ada")
                        .child(menu(false, onClose = {}) { item("Mute") {} }),
                ),
        )
        .child(divider())
        .child(checkbox(true, "Check") {})
        .child(radio(false, "Radio") {})
        .child(switch(true) {})
        .child(slider(0.25f) {}.w(50))
        .child(textField("text") {}.w(50))
        .child(progressBar(0.5f).w(50))
}

/** A disabled primary button, a checkbox that counts its changes and a slider without thumb. */
private class Quiet : View() {
    var toggles by state(0)
    var checked by state(false)
    var position by state(0f)

    override fun render(): Element = surface {
        col(); gap(16.px); p(16.px)
        checkbox(checked, "Count", style = { id("count") }) { checked = it; toggles++ }
        button("Continue", ButtonVariant.Primary) { id("continue"); enabled(false) }
        slider(position, showThumb = false, style = { id("bar"); w(200.px) }) { position = it }
    }
}

/** A phone screen with a drawer that a swipe from the left edge opens. */
private class DrawerScreen : View() {
    var open by state(false)

    override fun render(): Element = surface {
        relative(); sizeFull(); p(16.px)
        text("Code")
        edgeSwipe { open = true }
        drawer(open, onClose = { open = false }) { text("Files") }
    }
}

/** A round frame that holds a bare field, as a chat's composer does, and something to copy. */
private class Composer : View() {
    var draft by state("")

    override fun render(): Element = surface {
        col(); gap(12.px); p(16.px); bg(Color.White)
        div {
            id("frame"); row(); itemsCenter(); h(48.px); px(8.px); rounded(24.px); bg(rgb(0xDDEEFF))
            focusWithin { bg(rgb(0xFFEEDD)) }
            textField(draft, style = { id("field"); bare(); flex1() }) { draft = it }
        }
        copyButton("kpui.example/invite", "Copy link") { id("copy") }
    }
}

class ComponentsTest {
    private val view = Form()
    private val host = HeadlessWindow(320, 320) { view }
    private val window = host.window

    private fun frame() { host.renderPng() }

    @Test
    fun aBareFieldLeavesItsLookToTheFrameAroundIt() {
        val view = Composer()
        val host = HeadlessWindow(320, 160) { view }
        val field = host.boundsOf("field")
        // Nothing but the frame's own colour at the field's edges, at rest, under the pointer and with focus.
        fun colours(): Set<Int> {
            val picture = ImageIO.read(ByteArrayInputStream(host.renderPng()))
            val y = field.y.toInt()
            return (field.x.toInt()..(field.x + field.width).toInt() step 3).map { picture.getRGB(it, y) and 0xFFFFFF }.toSet()
        }
        assertEquals(setOf(0xDDEEFF), colours())
        host.window.mouseMove(field.x + 40f, field.y + 10f)
        assertEquals(setOf(0xDDEEFF), colours())
        host.click("field")
        assertEquals(setOf(0xFFEEDD), colours())
        host.window.dispose()
    }

    @Test
    fun aCopyButtonSaysThatItWorked() {
        val host = HeadlessWindow(320, 160) { Composer() }
        host.click("copy")
        assertEquals("kpui.example/invite", host.clipboardText)
        assertTrue(host.shows("Copied"))
        host.advance(1_700)
        assertTrue(host.shows("Copy link") && !host.shows("Copied"))
        host.window.dispose()
    }

    // Every frame of these tests also checks that the components render only from state.
    private val staleReads = ArrayList<StaleRead>()

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host.dispose()
        ThemeManager.mode = ThemeMode.System
        ThemeManager.light = Theme.light()
        ThemeManager.dark = Theme.dark()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    @Test
    fun buttonClicks() {
        host.clickText("Click")
        assertEquals(1, view.clicks)
    }

    @Test
    fun checkboxTogglesFromBoxAndLabel() {
        // The box is the checkbox's left 16 pixels.
        val checkbox = host.boundsOf("check")
        host.click(checkbox.x + 8f, checkbox.center.y)
        assertTrue(view.checked)
        host.clickText("Check")
        assertFalse(view.checked)
    }

    @Test
    fun switchAndRadioChangeState() {
        host.click("switch")
        assertTrue(view.on)
        host.clickText("B")
        assertEquals("b", view.choice)
    }

    @Test
    fun onlyTheLeftButtonMovesASlider() {
        val page = object : View() {
            var level by state(0.25f)
            var ends = 0
            var menus = 0
            override fun render(): Element = div().sizeFull().onContextMenu { menus++ }
                .child(slider(level, style = { id("level"); w(200.px) }, onChangeEnd = { ends++ }) { level = it })
        }
        val window = HeadlessWindow(320, 200, clock = VirtualClock()) { page }
        try {
            window.renderFrame()
            val at = window.boundsOf("level").center
            for (button in listOf(MouseButton.Right, MouseButton.Middle)) {
                window.window.mouseDown(at.x, at.y, button)
                window.window.mouseUp(at.x, at.y, button)
                window.renderFrame()
            }
            assertEquals(0.25f, page.level)
            assertEquals(0, page.ends)
            assertEquals(1, page.menus, "the right click is for what is around it")
            window.click("level")
            assertEquals(0.5f, page.level, 0.01f)
            assertEquals(1, page.ends)
        } finally {
            window.dispose()
        }
    }

    @Test
    fun aFingerThatScrollsOverASliderLeavesItsValue() {
        val page = object : View() {
            var level by state(0.25f)
            var ends = 0
            override fun render(): Element = div().sizeFull().overflowYScroll().id("page")
                .child(div().h(100))
                .child(slider(level, style = { id("level"); w(200.px) }, onChangeEnd = { ends++ }) { level = it })
                .child(div().h(900).id("below"))
        }
        val phone = HeadlessWindow(320, 480, clock = VirtualClock()) { page }
        try {
            var time = 0L
            fun touch(vararg points: Point) {
                val w = phone.window
                w.touchDown(0, points[0].x, points[0].y, time)
                for (point in points.drop(1)) {
                    time += 16
                    phone.advance(16)
                    w.touchMove(0, point.x, point.y, time)
                    phone.renderFrame()
                }
                // Held still at the end, so that nothing is flung.
                time += 200
                phone.advance(200)
                w.touchUp(0, points.last().x, points.last().y, time)
                time += 1000
                phone.advance(1000)
                phone.renderFrame()
            }
            phone.renderFrame()
            val slider = phone.boundsOf("level")
            val y = slider.center.y
            val far = slider.right - 20f
            touch(Point(far, y), Point(far, y - 5f), Point(far, y - 30f), Point(far, y - 60f))
            assertEquals(0.25f, page.level)
            assertEquals(0, page.ends)
            assertTrue(phone.boundsOf("level").y < slider.y, "the page scrolled")
            // At its top the page goes no further down: the finger still meant the page.
            phone.window.scroll(100f, 300f, 0f, -500f)
            phone.renderFrame()
            assertEquals(slider.y, phone.boundsOf("level").y)
            touch(Point(far, y), Point(far, y + 12f), Point(far, y + 60f))
            touch(Point(far, y), Point(far, y + 9f))
            assertEquals(0.25f, page.level)
            assertEquals(0, page.ends)
            // A tap picks, and so does a finger that moves to the side, wherever it goes then.
            val now = phone.boundsOf("level").center.y
            touch(Point(slider.center.x, now))
            assertEquals(0.5f, page.level, 0.01f)
            assertEquals(1, page.ends)
            touch(Point(slider.center.x, now), Point(slider.center.x + 20f, now), Point(slider.right + 40f, now + 50f))
            assertEquals(1f, page.level)
            assertEquals(2, page.ends)
            phone.window.keyDown(Keys.Home)
            phone.renderFrame()
            assertEquals(0f, page.level)
            assertEquals(3, page.ends)
            assertEquals(now, phone.boundsOf("level").center.y)
        } finally {
            phone.dispose()
        }
    }

    @Test
    fun sliderFollowsClickDragAndKeys() {
        // The thumb is 16 px wide and stays on the track, so its middle covers all but 8 px
        // at either end: the middle of the slider is the middle of the range.
        val slider = host.boundsOf("level")
        window.mouseDown(slider.center.x, slider.center.y)
        frame()
        assertEquals(0.5f, view.level, 0.01f)
        window.mouseMove(slider.right + 80f, slider.center.y)
        frame()
        assertEquals(1f, view.level)
        window.mouseUp(slider.right + 80f, slider.center.y)
        window.keyDown(Keys.Home)
        frame()
        assertEquals(0f, view.level)
        window.keyDown(Keys.Right)
        frame()
        assertEquals(0.05f, view.level, 0.001f)
    }

    @Test
    fun aSliderHasColoursOfItsOwnOverTheThemesRules() {
        fun bars(track: Color?, fill: Color?): List<Color> {
            val window = HeadlessWindow(200, 40) {
                object : View() {
                    override fun render(): Element = surface {
                        themed(theme.styled { rule("slider.track") { bg(rgb(0x111111)) } }) {
                            slider(0.5f, showThumb = false, track = track, fill = fill) {}
                        }
                    }
                }
            }
            return try {
                window.renderPng()
                window.window.scene.ops.filterIsInstance<DrawOp.Quad>().takeLast(2).map { it.fill as Color }
            } finally {
                window.dispose()
            }
        }
        assertEquals(listOf(rgb(0x111111), Theme.light().palette.accent), bars(null, null))
        assertEquals(listOf(rgb(0x222222), rgb(0x333333)), bars(rgb(0x222222), rgb(0x333333)))
    }

    @Test
    fun textFieldTypesWithRealTextMetrics() {
        host.click("name")
        for (char in "kpui") window.textInput(char.toString())
        frame()
        assertEquals("kpui", view.name)
        window.keyDown(Keys.Home)
        window.keyDown(Keys.Delete)
        frame()
        assertEquals("pui", view.name)
        // Clicking at the far right of the field puts the caret at the end.
        val field = host.boundsOf("name")
        host.click(field.right - 8f, field.center.y)
        window.textInput("!")
        frame()
        assertEquals("pui!", view.name)
    }

    @Test
    fun aLongPressOnATextFieldOpensAThemedToolbar() {
        host.click("name")
        for (char in "kpui works") window.textInput(char.toString())
        frame()
        // A long press on "works": the toolbar has the menu's raised look, its entries a row.
        val field = host.boundsOf("name")
        window.touchDown(0, field.right - 40f, field.center.y, 0)
        host.advance(500)
        frame()
        window.touchUp(0, field.right - 40f, field.center.y, 500)
        frame()
        val copy = host.boundsOf("copy")
        val cut = host.boundsOf("cut")
        assertEquals(cut.y, copy.y)
        assertTrue(copy.x > cut.x)
        assertEquals(theme.metrics.controlHeight.value + 8f, copy.height)
        assertTrue(copy.bottom < field.y, "the toolbar is above the field")
        assertTrue(host.boundsOf("selectionEnd").y >= field.center.y, "the handles hang below the text")
        host.click("copy")
        assertEquals("works", host.clipboardText)
    }

    @Test
    fun aPasswordFieldShowsDotsAndALongPressOffersNothingToCopy() {
        val form = TokenForm()
        val shown = HeadlessWindow(320, 120) { form }
        try {
            shown.renderPng()
            val w = shown.window
            shown.click("token")
            for (char in "kpui") w.textInput(char.toString())
            shown.renderPng()
            assertEquals("kpui", form.token)
            val drawn = w.find { it.text != null }.map { it.text!! }
            assertTrue("••••" in drawn && drawn.none { "kpui" in it }, "only the dots are drawn: $drawn")
            // A click right of the dots puts the caret behind the last one, measured in real glyphs.
            val field = shown.boundsOf("token")
            w.keyDown(Keys.Home)
            shown.click(field.right - 8f, field.center.y)
            w.textInput("!")
            shown.renderPng()
            assertEquals("kpui!", form.token)

            // A long press takes it all, and the toolbar offers neither cut nor copy.
            shown.clipboardText = "secret"
            w.touchDown(0, field.x + 14f, field.center.y, 0)
            shown.advance(500)
            shown.renderPng()
            w.touchUp(0, field.x + 14f, field.center.y, 500)
            shown.renderPng()
            assertTrue(w.find { it.key == "cut" || it.key == "copy" }.isEmpty(), "nothing leaves a password")
            assertTrue(w.find { it.key == "selectionEnd" }.isNotEmpty(), "all of it is selected")
            shown.click("paste")
            assertEquals("secret", form.token)
        } finally {
            shown.dispose()
        }
    }

    @Test
    fun selectableTextIsSelectedByALongPressAndCopiedButNotEdited() {
        val shown = HeadlessWindow(320, 200) {
            object : View() {
                override fun render(): Element = div {
                    p(16.px)
                    selectableText("Parcel 1Z999 leaves today") { id("parcel") }
                }
            }
        }
        try {
            shown.renderPng()
            val w = shown.window
            val line = shown.boundsOf("parcel")
            w.touchDown(0, line.x + 4f, line.center.y, 0)
            shown.advance(500)
            shown.renderPng()
            w.touchUp(0, line.x + 4f, line.center.y, 500)
            shown.renderPng()
            assertTrue(w.find { it.key == "cut" }.isEmpty(), "nothing to cut")
            assertTrue(w.find { it.key == "selectionEnd" }.isNotEmpty())
            shown.click("copy")
            assertEquals("Parcel", shown.clipboardText)
            assertFalse(w.acceptsTextInput, "no keyboard for text that only shows")
        } finally {
            shown.dispose()
        }
    }

    @Test
    fun paletteAndStyleRulesRestyleComponents() {
        ThemeManager.mode = ThemeMode.Light
        frame()
        fun buttonQuad(): DrawOp.Quad =
            window.scene.ops.filterIsInstance<DrawOp.Quad>().first { it.bounds.y == 16f && it.bounds.height == 32f }
        assertEquals(Theme.light().palette.accent, buttonQuad().fill)
        assertEquals(6f, buttonQuad().radii.topLeft)

        val violet = rgb(0x7C3AED)
        ThemeManager.light = Theme.light().withAccent(violet).styled {
            button { rounded(0.px) }
            button(ButtonVariant.Primary) { bg(Color.Black) }
        }
        frame()
        // The variant rule wins over the palette, the general rule changes the shape.
        assertEquals(Color.Black, buttonQuad().fill)
        assertEquals(0f, buttonQuad().radii.topLeft)
        assertEquals(violet, buttonQuad().borderColor)
    }

    @Test
    fun chainedComponentsHaveThePixelsOfTheirBlockTwins() {
        ThemeManager.mode = ThemeMode.Light
        val chained = Chained()
        val blockHost = HeadlessWindow(320, 420) { Blocks() }
        val chainHost = HeadlessWindow(320, 420) { chained }
        try {
            assertTrue(blockHost.renderPng().contentEquals(chainHost.renderPng()), "pixels differ")
            // Theme rules are applied when the builder runs, so they reach both forms alike.
            ThemeManager.light = Theme.light().styled {
                button { roundedFull() }
                card { rounded(18.px) }
            }
            assertTrue(blockHost.renderPng().contentEquals(chainHost.renderPng()), "pixels differ with style rules")
            // A handler added in the chain is the one a block would have set.
            chainHost.clickText("Follow")
            assertEquals(1, chained.clicks)
        } finally {
            blockHost.dispose()
            chainHost.dispose()
        }
    }

    @Test
    fun wholeNumbersAreStepsOfTheThemesSpacingUnit() {
        ThemeManager.mode = ThemeMode.Light
        val steps = div().gap(2).gapX(3).gapY(1).size(6).size(7, 8).w(10).h(5).minW(1).minH(2).maxW(30).maxH(20)
            .p(4).p(1, 3).px(2).py(1).pt(3).pr(4).pb(5).pl(6)
            .m(1).mx(2).my(3).mt(-1).mr(4).mb(5).ml(6)
            .rounded(2).roundedT(1).roundedB(3)
        val pixels = div {
            gap(8.px); gapX(12.px); gapY(4.px); size(24.px); size(28.px, 32.px); w(40.px); h(20.px)
            minW(4.px); minH(8.px); maxW(120.px); maxH(80.px)
            p(16.px); p(4.px, 12.px); px(8.px); py(4.px); pt(12.px); pr(16.px); pb(20.px); pl(24.px)
            m(4.px); mx(8.px); my(12.px); mt((-4).px); mr(16.px); mb(20.px); ml(24.px)
            rounded(8.px); roundedT(4.px); roundedB(12.px)
        }
        assertEquals(pixels.style, steps.style)

        // The unit is the theme's; a length in pixels is not scaled by it.
        ThemeManager.light = Theme.light().copy(metrics = Metrics(spacingUnit = 5.px))
        assertEquals(10f, div().gap(2).style.gapX)
        assertEquals(8f, div().gap(8.px).style.gapX)
        // In style rules and state styles too, since those are the same functions.
        ThemeManager.light = ThemeManager.light.styled { rule("roomy") { p(2) } }
        assertEquals(10f, div().styleClass("roomy").style.padding.left)
    }

    @Test
    fun aNumberWithAFractionIsAPartOfAStep() {
        ThemeManager.mode = ThemeMode.Light
        val steps = div().gap(1.5f).gapX(0.5f).gapY(2.5f).size(1.5f).size(2.5f, 3.5f).w(10.5f).h(0.5f)
            .minW(0.25f).minH(1.5f).maxW(30.5f).maxH(20.5f)
            .p(1.5f).p(0.5f, 2.5f).px(1.5f).py(0.5f).pt(2.5f).pr(3.5f).pb(4.5f).pl(5.5f)
            .m(0.5f).mx(1.5f).my(2.5f).mt(-0.5f).mr(3.5f).mb(4.5f).ml(5.5f)
            .rounded(1.5f).roundedT(0.5f).roundedB(2.5f)
        val pixels = div {
            gap(6.px); gapX(2.px); gapY(10.px); size(6.px); size(10.px, 14.px); w(42.px); h(2.px)
            minW(1.px); minH(6.px); maxW(122.px); maxH(82.px)
            p(6.px); p(2.px, 10.px); px(6.px); py(2.px); pt(10.px); pr(14.px); pb(18.px); pl(22.px)
            m(2.px); mx(6.px); my(10.px); mt((-2).px); mr(14.px); mb(18.px); ml(22.px)
            rounded(6.px); roundedT(2.px); roundedB(10.px)
        }
        assertEquals(pixels.style, steps.style)
        // Of the theme's unit, like whole steps.
        ThemeManager.light = Theme.light().copy(metrics = Metrics(spacingUnit = 5.px))
        assertEquals(7.5f, div().gap(1.5f).style.gapX)
        ThemeManager.light = ThemeManager.light.styled { rule("snug") { p(0.5f) } }
        assertEquals(2.5f, div().styleClass("snug").style.padding.left)
    }

    @Test
    fun aComponentInAChainInsideABlockIsAddedOnce() {
        // In a block every builder adds its element to the block's element; `child` then moves
        // the button from there into the card.
        val root = div { card().child(button("Save")) }
        assertEquals(1, root.children.size)
        assertEquals(1, (root.children[0] as Div).children.size)
    }

    @Test
    fun accentAndDangerTextIsReadableInBothThemes() {
        // WCAG AA asks 4.5:1 for normal text; the buttons' labels are 14 px.
        fun luminance(c: Color): Double {
            fun channel(v: Int): Double {
                val x = v / 255.0
                return if (x <= 0.03928) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
        }
        fun contrast(a: Color, b: Color): Double {
            val (hi, lo) = listOf(luminance(a), luminance(b)).sortedDescending()
            return (hi + 0.05) / (lo + 0.05)
        }
        for (palette in listOf(Theme.light().palette, Theme.dark().palette)) {
            assertTrue(contrast(palette.onAccent, palette.accent) >= 4.5, "onAccent on accent")
            assertTrue(contrast(palette.onDanger, palette.danger) >= 4.5, "onDanger on danger")
        }
        // The track of a slider or a switch is a colour of its own, not the border's: it stands
        // out from a surface more than a hairline does, and can be told from one beside it.
        for (palette in listOf(Theme.light().palette, Theme.dark().palette)) assertTrue(palette.track != palette.border)
        val dark = Theme.dark().palette
        assertTrue(contrast(dark.track, dark.surface) >= 1.7, "an empty track on a surface: ${contrast(dark.track, dark.surface)}")
        assertTrue(contrast(dark.track, dark.surface) > contrast(dark.border, dark.surface), "a track is more than a hairline")
        assertTrue(contrast(dark.track, dark.border) >= 1.25, "a track beside a border: ${contrast(dark.track, dark.border)}")
    }

    private fun quiet(test: (Quiet, HeadlessWindow) -> Unit) {
        val quiet = Quiet()
        val window = HeadlessWindow(320, 200) { quiet }
        try {
            window.renderPng()
            test(quiet, window)
        } finally {
            window.dispose()
        }
    }

    @Test
    fun aDisabledPrimaryButtonIsNeutralNotFaded() {
        ThemeManager.mode = ThemeMode.Light
        quiet { _, window ->
            val bounds = window.boundsOf("continue")
            val scene = window.renderFrame()
            val fill = scene.ops.filterIsInstance<DrawOp.Quad>().first { it.bounds == bounds }.fill
            assertEquals(Theme.light().palette.track, fill)
            // Neutral colours instead of a half transparent accent: no layer with an opacity.
            assertTrue(scene.ops.none { it is DrawOp.PushLayer })
        }
    }

    @Test
    fun aCheckboxChangesOnceFromPointerAndKeyboard() {
        quiet { view, window ->
            val box = window.boundsOf("count")
            window.click(box.x + 8f, box.center.y)
            assertEquals(1, view.toggles)
            assertTrue(view.checked)
            window.clickText("Count")
            assertEquals(2, view.toggles)
            // The box takes the focus, so the keyboard toggles it too.
            window.window.focusNext()
            window.window.keyDown(Keys.Space)
            window.renderPng()
            assertEquals(3, view.toggles)
            assertTrue(view.checked)
        }
    }

    @Test
    fun aSliderWithoutThumbFollowsThePointerOverItsWholeWidth() {
        quiet { view, window ->
            val bar = window.boundsOf("bar")
            window.click(bar.x + bar.width * 0.1f, bar.center.y)
            assertEquals(0.1f, view.position, 0.01f)
            window.click(bar.x + bar.width * 0.9f, bar.center.y)
            assertEquals(0.9f, view.position, 0.01f)
            // Only the bar and its fill are drawn on it: no white disc.
            val onBar = window.renderFrame().ops.filterIsInstance<DrawOp.Quad>()
                .filter { it.bounds.x >= bar.x && it.bounds.right <= bar.right && it.bounds.y >= bar.y && it.bounds.bottom <= bar.bottom }
            assertTrue(onBar.isNotEmpty())
            assertTrue(onBar.none { it.fill == Color.White })
        }
    }

    @Test
    fun aSlidersThumbSitsOnItsBarAtAnyHeight() {
        for (height in listOf(null, 14f, 20f, 44f)) {
            val slider = object : View() {
                override fun render() = div().sizeFull().col().itemsStart()
                    .child(slider(0.5f, thumbSize = 16.px, style = { id("level"); w(200.px); if (height != null) h(height.px) }) {})
            }
            val window = HeadlessWindow(300, 100, clock = VirtualClock()) { slider }
            val middle = window.boundsOf("level").center
            val quads = window.renderFrame().ops.filterIsInstance<DrawOp.Quad>()
            val thumb = quads.last { it.fill == Color.White && it.bounds.width == 16f }
            val bar = quads.first { it.bounds.height == 4f }
            assertEquals(height ?: 20f, window.boundsOf("level").height)
            assertEquals(middle.y, bar.bounds.center.y, 0.01f, "the bar at $height")
            assertEquals(middle.y, thumb.bounds.center.y, 0.01f, "the thumb at $height")
            assertEquals(middle.x, thumb.bounds.center.x, 0.01f)
            window.dispose()
        }
    }

    @Test
    fun aSwitchKeepsItsThumbAsFarFromEitherEndAtAnySize() {
        // The usual size, a larger one of a theme's rules (kpui Chat's), and one of its own.
        for ((track, thumb) in listOf(Size(36f, 20f) to 16f, Size(48f, 28f) to 24f, Size(60f, 40f) to 20f)) {
            val sized = Theme.light().styled { rule("switch") { w(track.width.px); h(track.height.px) }; rule("switch.thumb") { size(thumb.px) } }
            for (on in listOf(false, true)) {
                val page = object : View() {
                    override fun render(): Element = surface {
                        p(10.px); itemsStart()
                        themed(sized) { switch(on, style = { id("switch") }) {} }
                    }
                }
                val window = HeadlessWindow(200, 100, clock = VirtualClock()) { page }
                val ends = window.boundsOf("switch")
                val disc = window.renderFrame().ops.filterIsInstance<DrawOp.Quad>().last { it.fill == Color.White && it.bounds.width == thumb }.bounds
                val gap = if (on) ends.right - disc.right else disc.x - ends.x
                assertEquals(2f, gap, 0.01f, "a thumb of $thumb in $track, on: $on")
                assertEquals(ends.center.y, disc.center.y, 0.01f, "the middle of $track")
                window.dispose()
            }
        }
    }

    @Test
    fun darkModeSwapsThePalette() {
        ThemeManager.mode = ThemeMode.Dark
        frame()
        val background = window.scene.ops.filterIsInstance<DrawOp.Quad>().first()
        assertEquals(Theme.dark().palette.window, background.fill)
    }

    @Test
    fun emptyTextTakesNoWidth() {
        // Skia reports the longest line of a paragraph without text as -Float.MAX_VALUE.
        val empty = SkiaTextSystem().layout("", TextStyle())
        assertEquals(0f, empty.width)
        assertEquals(0f, empty.minIntrinsicWidth)
        assertEquals(0f, empty.maxIntrinsicWidth)
        assertTrue(empty.height > 0f, "an empty text still has the height of a line")

        val row = HeadlessWindow(320, 100) { EmptyTextRow() }
        try {
            row.renderPng()
            // The empty text draws nothing, and its sibling starts where it does instead of far
            // off-screen.
            val texts = row.window.scene.ops.filterIsInstance<DrawOp.Glyphs>()
            assertEquals(listOf("visible"), texts.map { it.text })
            assertEquals(listOf(0f), texts.map { it.x })
        } finally {
            row.dispose()
        }
    }

    @Test
    fun textsOfThreeSizesAndATextFieldStandOnOneBaselineWithRealFonts() {
        // At 2 as at 1, where a whole layout pixel is whole device pixels; the field's text,
        // centred in its box, sits half a pixel off its top, which rounding must not undo.
        // At 1.5 a text's baseline, a whole layout pixel below its top, is half a device pixel
        // off now and then, so baselines can differ by that much and no more.
        for (scale in listOf(1f, 1.5f, 2f)) {
            val row = HeadlessWindow(400, 100, scale = scale) { BaselineRow() }
            try {
                row.renderPng()
                val glyphs = row.window.scene.ops.filterIsInstance<DrawOp.Glyphs>()
                val baselines = listOf("Name", "Heading", "Field").map { word -> glyphs.first { it.text == word }.y }
                val off = baselines.maxOf { kotlin.math.abs(it - baselines[1]) } * scale
                if (scale == 1.5f) assertTrue(off <= 0.51f, "$off device pixels apart at scale 1.5: $baselines")
                else assertEquals(List(3) { baselines[1] }, baselines, "at scale $scale")
            } finally {
                row.dispose()
            }
        }
    }

    @Test
    fun framesFromCachedViewsHaveTheSamePixelsAsFullOnes() {
        // This test counts renders, and the check renders reused views a second time.
        Kpui.staleReadCheck = null
        val page = CardPage()
        val pageHost = HeadlessWindow(320, 320, scale = 1.5f) { page }
        pageHost.renderPng()

        /** Draws once from the caches and once with every view rendered again. */
        fun assertSameAsFull(step: String, rendered: Int) {
            val before = page.cards.sumOf { it.renders }
            val cached = pageHost.renderPng()
            assertEquals(rendered, page.cards.sumOf { it.renders } - before, "cards rendered when $step")
            pageHost.window.refresh()
            assertTrue(cached.contentEquals(pageHost.renderPng()), "pixels differ when $step")
        }

        page.cards[1].clicks++
        assertSameAsFull("one card changed", 1)
        // 70 logical pixels are 105 device pixels: the cards are moved as they were painted.
        assertTrue(pageHost.window.scroll(100f, 100f, 0f, 70f))
        assertSameAsFull("the page scrolled", 0)
        // 33 logical pixels are 49.5 device pixels: the cards are painted again to snap anew.
        page.banner = true
        assertSameAsFull("the cards moved by half a pixel", 0)
        // The button of the second card is under the pointer now and shows its hover style. The
        // card's elements are styled and painted again; `render` has nothing new to say.
        val second = pageHost.find { it.text == "Click" && it.isVisible }[1].center
        pageHost.window.mouseMove(second.x, second.y)
        assertSameAsFull("the pointer is over a button", 0)
        // And with the hover style still showing, the page scrolls on by whole and half pixels.
        assertTrue(pageHost.window.scroll(100f, 100f, 0f, 20f))
        assertSameAsFull("the page scrolled under the pointer", 0)
        assertTrue(pageHost.window.scroll(100f, 100f, 0f, 11f))
        assertSameAsFull("the page scrolled by half a pixel", 0)
        pageHost.dispose()
    }

    // -----------------------------------------------------------------------------------------
    // Themes per window and subtree
    // -----------------------------------------------------------------------------------------

    private fun HeadlessWindow.fills(): List<Any?> = renderFrame().ops.filterIsInstance<DrawOp.Quad>().map { it.fill }

    @Test
    fun windowsHaveThemesOfTheirOwn() {
        ThemeManager.mode = ThemeMode.Light
        val light = Theme.light().palette
        val dark = Theme.dark().palette
        val own = ModeSwitch()
        val shared = ThemeProbe()
        val first = HeadlessWindow(200, 100) { own }
        val second = HeadlessWindow(200, 100) { shared }
        try {
            val themes = Themes()
            first.window.themes = themes
            assertTrue(first.window.themes === themes)
            assertTrue(second.window.themes === ThemeManager)
            assertEquals(light.window, first.fills().first())
            // The page's button switches the themes it was shown under: its window's.
            first.clickText("Dark")
            assertEquals(ThemeMode.Dark, themes.mode)
            assertEquals(dark.window, first.fills().first())
            second.renderPng()
            assertEquals(Theme.light(), shared.seen)
            assertEquals(1, shared.renders)
            // And the process-wide themes leave a window with its own alone.
            ThemeManager.mode = ThemeMode.Dark
            second.renderPng()
            assertEquals(Theme.dark(), shared.seen)
            assertEquals(dark.window, first.fills().first())
            first.window.themes = ThemeManager
            ThemeManager.mode = ThemeMode.Light
            assertEquals(light.window, first.fills().first())
        } finally {
            first.dispose()
            second.dispose()
        }
    }

    @Test
    fun aThemedPartUsesItsThemeForComponentsMenusAndViews() {
        ThemeManager.mode = ThemeMode.Light
        val light = Theme.light().palette
        val dark = Theme.dark().palette
        val part = ThemedPart()
        val window = HeadlessWindow(320, 320) { part }
        try {
            window.renderPng()
            window.renderPng()
            val fills = window.fills()
            assertTrue(light.surface in fills, "the button outside is light")
            assertTrue(dark.window in fills, "the part has the dark background")
            // The button inside and the box of its menu, painted after the tree.
            assertEquals(2, fills.count { it == dark.surface })
            assertEquals(Theme.dark(), part.inner.seen)

            // The check renders reused views a second time, which would count here. It has
            // seen the part's views reused by now.
            Kpui.staleReadCheck = null
            val renders = part.inner.renders
            // The window turning dark does not concern the part, which has a theme of its own.
            ThemeManager.mode = ThemeMode.Dark
            window.renderPng()
            assertEquals(renders, part.inner.renders)
            assertEquals(Theme.dark(), part.inner.seen)
            assertEquals(3, window.fills().count { it == dark.surface })

            // A new theme for the part renders the views inside it.
            val violet = Theme.dark().withAccent(rgb(0x7C3AED))
            part.part = violet
            window.renderPng()
            assertEquals(renders + 1, part.inner.renders)
            assertEquals(violet, part.inner.seen)
        } finally {
            window.dispose()
        }
    }

    @Test
    fun textInAThemedPartHasTheThemesColour() {
        val part = Themes()
        val own = rgb(0x7C3AED)
        val inside = object : View() {
            override fun render(): Element = text("view")
        }
        val page = object : View() {
            override fun render(): Element = surface {
                col()
                text("around")
                themed(Theme.dark()) { text("dark"); child(inside) }
                themed(Theme.light()) { text("light") }
                themed(part) { text("pair") }
                themed(Theme.dark()) { textColor(own); text("own") }
                div {
                    textColor(own)
                    text("coloured")
                    themed(theme) { text("same theme") }
                }
            }
        }
        val light = Theme.light().palette.text
        val dark = Theme.dark().palette.text
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
            ThemeManager.mode = mode
            part.mode = ThemeMode.Light
            val window = HeadlessWindow(320, 320) { page }
            fun colours() = window.renderFrame().ops.filterIsInstance<DrawOp.Glyphs>().associate { it.run.text to it.color }
            try {
                val around = if (mode == ThemeMode.Light) light else dark
                val expected = mapOf(
                    "around" to around, "dark" to dark, "view" to dark, "light" to light, "pair" to light,
                    "own" to own, "coloured" to own, "same theme" to around,
                )
                assertEquals(expected, colours(), "in a window in $mode")
                part.mode = ThemeMode.Dark
                assertEquals(expected + ("pair" to dark), colours(), "the part switched on its own, in $mode")
            } finally {
                window.dispose()
            }
        }
    }

    @Test
    fun outsideAFrameTheThemeIsThatOfThemeManager() {
        ThemeManager.mode = ThemeMode.Dark
        assertEquals(Theme.dark(), theme)
        assertTrue(themes() === ThemeManager)
        var inside: Theme? = null
        themed(Theme.light()) { inside = theme }
        assertEquals(Theme.light(), inside)
        assertEquals(Theme.dark(), theme)
    }

    // -----------------------------------------------------------------------------------------
    // Popovers
    // -----------------------------------------------------------------------------------------

    private fun overlays(test: (Overlays, HeadlessWindow) -> Unit) {
        val overlays = Overlays()
        val window = HeadlessWindow(320, 320) { overlays }
        try {
            window.renderPng()
            test(overlays, window)
        } finally {
            window.dispose()
        }
    }

    private fun commands(test: (Commands, HeadlessWindow) -> Unit) {
        val view = Commands()
        val window = HeadlessWindow(480, 360) { view }
        window.window.keymap.bind("primary-n", NewNote).bind("primary-shift-p", ToggleCommandPalette)
        try {
            window.renderPng()
            test(view, window)
        } finally {
            window.dispose()
        }
    }

    @Test
    fun aMenuBarSendsItsActionsToWhatHadFocus() {
        commands { view, window ->
            // Without focus nobody handles the notes' actions: the entries are greyed out.
            window.clickText("File")
            assertEquals("File", view.openMenu)
            window.clickText("New note")
            assertEquals(emptyList<String>(), view.log)
            assertEquals("File", view.openMenu)

            // Pressing the editor closes the menu and focuses it; now the entry is live and shows its key.
            window.click("notes")
            assertEquals(null, view.openMenu)
            val notes = window.window.focused
            window.clickText("File")
            window.renderPng()
            assertTrue(window.shows("Ctrl+N"))
            assertEquals(notes, window.window.focusBehindPopovers)
            window.clickText("New note")
            assertEquals(listOf("new"), view.log)
            assertEquals(null, view.openMenu)
            window.renderPng()
            assertEquals(notes, window.window.focused)

            // Right moves to the next menu, Escape closes it, and focus is back in the editor.
            window.clickText("File")
            window.renderPng()
            window.window.keyDown(Keys.Right)
            window.renderPng()
            assertEquals("Edit", view.openMenu)
            assertTrue(window.shows("Nothing"))
            window.window.keyDown(Keys.Escape)
            window.renderPng()
            assertEquals(null, view.openMenu)
            assertEquals(notes, window.window.focused)
        }
    }

    @Test
    fun theCommandPaletteFindsAndRunsAvailableActions() {
        commands { view, window ->
            window.click("notes")
            val notes = window.window.focused
            window.window.keyDown("p", Modifiers(control = true, shift = true))
            window.renderPng()
            assertTrue(view.paletteOpen)
            // Bound actions and the extra commands, each once, without the palette's own.
            assertTrue(window.shows("New note") && window.shows("Ctrl+N"))
            assertFalse(window.shows("Rename note"), "nothing here handles RenameNote")
            assertFalse(window.shows("Command palette"))

            for (char in "nn") window.window.textInput(char.toString())
            window.renderPng()
            assertEquals("nn", view.query)
            window.window.keyDown(Keys.Enter)
            window.renderPng()
            assertEquals(listOf("new"), view.log)
            assertFalse(view.paletteOpen)
            assertEquals(notes, window.window.focused)

            // A query that matches nothing says so.
            window.window.keyDown("p", Modifiers(control = true, shift = true))
            window.renderPng()
            window.window.textInput("x")
            window.renderPng()
            assertTrue(window.shows("No matching command"))
        }
    }

    @Test
    fun fuzzyMatchingPrefersWordStartsAndRuns() {
        assertEquals(null, fuzzyScore("xyz", "Go to line"))
        assertTrue(fuzzyScore("gtl", "Go to line")!! > fuzzyScore("gtl", "Get title")!!)
        assertTrue(fuzzyScore("line", "Go to line")!! > fuzzyScore("line", "Delete all inline")!!)
        // A later word start is taken only where the rest still fits.
        assertTrue(fuzzyScore("ab", "xab Ay") != null)
        assertTrue(fuzzyScore("", "Anything") != null)
    }

    @Test
    fun everyComponentTellsAScreenReaderWhatItIs() {
        view.level = 0.4f
        view.checked = true
        frame()
        assertEquals(
            """
            Button "Click"
            Checkbox "Check" checked
            Switch unchecked
            Slider value="40 %"
            TextField value=""
            RadioButton "B" unchecked
            """.trimIndent() + "\n",
            window.semantics().dump(),
        )
    }

    @Test
    fun aScreenReaderOperatesTheComponents() {
        frame()
        fun node(role: Role) = window.semantics().nodes.single { it.role == role }
        assertTrue(window.performAccessibilityAction(node(Role.Checkbox).id, AccessibilityAction.Default))
        frame()
        assertTrue(view.checked)
        assertEquals(true, node(Role.Checkbox).checked)
        assertTrue(window.performAccessibilityAction(node(Role.Slider).id, AccessibilityAction.Increment))
        frame()
        assertEquals(0.05f, view.level, 0.0001f)
        assertEquals("5 %", node(Role.Slider).value)
        // The same as a number, for screen readers on the desktop.
        assertEquals(RangeValue(0.05f, 0f, 1f), node(Role.Slider).range)
        assertTrue(window.setTextFromAccessibility(node(Role.TextField).id, "Ada"))
        frame()
        assertEquals("Ada", view.name)
        assertEquals("Ada", node(Role.TextField).value)
    }

    @Test
    fun aProgressBarAndASliderShowAValueThatIsNoNumberAsEmpty() {
        // What `done / total` is while the total is still 0.
        val nothing = 0f / 0f
        val changes = ArrayList<Float>()
        val window = HeadlessWindow(240, 120) {
            object : View() {
                override fun render(): Element = surface().col().gap(2).p(4)
                    .child(progressBar(nothing).w(50))
                    .child(slider(nothing, 10f..20f, style = { id("level"); w(200.px) }) { changes.add(it) })
            }
        }
        window.renderPng()
        val tree = window.window.semantics()
        val bar = tree.nodes.single { it.role == Role.ProgressBar }
        assertEquals("0 %", bar.value)
        assertEquals(RangeValue(0f, 0f, 1f), bar.range)
        val slider = tree.nodes.single { it.role == Role.Slider }
        assertEquals(RangeValue(10f, 10f, 20f), slider.range)
        // The keys step from the start of the range, not from nothing to nothing.
        window.click("level")
        changes.clear()
        window.window.keyDown(Keys.Right)
        assertEquals(listOf(10.5f), changes)
    }

    @Test
    fun anOpenMenuIsAMenuOfItemsAtTheEndOfTheTree() {
        overlays { view, window ->
            window.clickText("Menu")
            window.renderPng()
            assertTrue(view.menuOpen)
            val tree = window.window.semantics()
            val menu = tree.nodes.single { it.role == Role.Menu }
            assertEquals(tree.roots.last(), menu.id)
            // The shortcut is read with its entry.
            assertEquals(listOf("One", "Two", "Three F3"), menu.children.map { tree.node(it)!!.label })
            assertEquals(Role.MenuItem, tree.find("One")!!.role)
            assertFalse(tree.find("Two")!!.enabled)
            assertTrue(AccessibilityAction.Dismiss in menu.actions)
            assertTrue(window.window.performAccessibilityAction(menu.id, AccessibilityAction.Dismiss))
            window.renderPng()
            assertFalse(view.menuOpen)
        }
    }

    @Test
    fun aMenuOpensBelowItsButtonAndChoosesWithMouseOrKeys() {
        overlays { view, window ->
            window.clickText("Menu")
            assertTrue(view.menuOpen)
            assertTrue(window.shows("Three"))
            // The menu opens below its button, without covering it.
            assertTrue(window.find { it.text == "One" }.single().bounds.y > window.boundsOf("menu-button").bottom)
            window.clickText("One")
            assertEquals("One", view.chosen)
            assertFalse(view.menuOpen)

            // Focus came back to the button: Enter opens the menu again.
            window.window.keyDown(Keys.Enter)
            window.renderPng()
            assertTrue(view.menuOpen)
            // Down goes from One past the disabled Two to Three; Enter chooses it.
            window.window.keyDown(Keys.Down)
            window.window.keyDown(Keys.Enter)
            window.renderPng()
            assertEquals("Three", view.chosen)
            assertFalse(view.menuOpen)

            window.clickText("Menu")
            assertTrue(window.window.keyDown(Keys.Escape))
            window.renderPng()
            assertFalse(view.menuOpen)
            assertFalse(window.shows("Three"))
        }
    }

    @Test
    fun aDialogTallerThanTheWindowScrolls() {
        val view = object : View() {
            override fun render(): Element = div {
                sizeFull()
                dialog(true, onClose = {}, title = "Long") {
                    repeat(12) { row -> div { h(40.px); flexNone(); text("Row $row") } }
                }
            }
        }
        val window = HeadlessWindow(600, 200, clock = VirtualClock()) { view }
        try {
            window.renderPng()
            assertFalse(window.find { it.text == "Row 11" }.any { it.isVisible })
            window.window.scroll(300f, 100f, 0f, 2000f)
            window.renderPng()
            assertTrue(window.find { it.text == "Row 11" }.single().isVisible)
        } finally {
            window.dispose()
        }
    }

    @Test
    fun aDialogCoversThePageAndClosesOnEscapeOrTheScrim() {
        overlays { view, window ->
            window.clickText("Dialog")
            assertTrue(view.dialogOpen)
            assertTrue(window.shows("Sure?"))
            window.window.keyDown(Keys.Escape)
            window.renderPng()
            assertFalse(view.dialogOpen)

            window.clickText("Dialog")
            // A press on the scrim over the menu button closes the dialog, not opens the menu.
            val menu = window.boundsOf("menu-button").center
            window.click(menu.x, menu.y)
            assertFalse(view.dialogOpen)
            assertFalse(view.menuOpen)
        }
    }

    /**
     * How much of the text [text] the last frame showed: 1 when it is drawn as it is, less
     * inside a popup that is on its way in or out, `null` when it is not drawn at all.
     */
    private fun HeadlessWindow.opacityOf(text: String): Float? {
        val layers = ArrayList<Float>()
        for (op in window.scene.ops) {
            when (op) {
                is DrawOp.PushLayer -> layers.add(op.opacity)
                is DrawOp.PopLayer -> layers.removeAt(layers.lastIndex)
                is DrawOp.Text -> if (op.layout.text == text) return layers.fold(1f) { all, one -> all * one }
                is DrawOp.Glyphs -> if (op.text == text) return layers.fold(1f) { all, one -> all * one }
                else -> {}
            }
        }
        return null
    }

    @Test
    fun popupsComeInAndGoOutAsTheThemeSays() {
        overlays { view, window ->
            // A dialog fades in for the theme's 200 ms, and can be used at once.
            window.clickText("Dialog")
            val first = window.opacityOf("Sure?")!!
            assertTrue(first > 0f && first < 0.5f, "faint in its first frame: $first")
            assertTrue(window.shows("Sure?"))
            window.advance(100)
            window.renderFrame()
            val later = window.opacityOf("Sure?")!!
            assertTrue(later > first && later < 1f, "on its way in: $later")
            window.advance(110)
            window.renderFrame()
            assertEquals(1f, window.opacityOf("Sure?"))
            // Closed, it is gone for the test at once and for the eye 150 ms later.
            window.clickText("Yes")
            assertEquals("Yes", view.chosen)
            assertFalse(window.shows("Sure?"))
            window.advance(75)
            window.renderFrame()
            val leaving = window.opacityOf("Sure?")!!
            assertTrue(leaving > 0.5f && leaving < 1f, "on its way out: $leaving")
            assertFalse(window.shows("Sure?"))
            window.advance(85)
            window.renderFrame()
            assertEquals(null, window.opacityOf("Sure?"))

            // A menu is quicker: 150 ms in, 100 ms out.
            window.clickText("Menu")
            assertTrue(window.opacityOf("One")!! < 0.5f)
            window.advance(140)
            window.renderFrame()
            assertEquals(1f, window.opacityOf("One"))
            window.window.keyDown(Keys.Escape)
            window.advance(50)
            window.renderFrame()
            assertFalse(window.shows("One"))
            assertTrue(window.opacityOf("One")!! < 1f)
            window.advance(60)
            window.renderFrame()
            assertEquals(null, window.opacityOf("One"))
        }
    }

    @Test
    fun aThemeWithoutMotionShowsAndHidesPopupsAtOnce() {
        val overlays = Overlays()
        val window = HeadlessWindow(320, 320) { overlays }
        window.window.themes = Themes(light = Theme.light().copy(motion = Motion.None), mode = ThemeMode.Light)
        try {
            window.renderPng()
            window.clickText("Dialog")
            assertEquals(1f, window.opacityOf("Sure?"))
            window.clickText("Yes")
            assertEquals(null, window.opacityOf("Sure?"), "gone, not going")
            // Slower, quicker or none at all: every kind of popup by the same factor.
            val calm = Motion().scaled(2f)
            assertEquals(PopoverMotion.grow(400, 300, 0.96f), calm.dialog)
            assertEquals(PopoverMotion.slide(500, 400), calm.sheet)
            assertEquals(Motion.None, Motion().scaled(0f))
        } finally {
            window.dispose()
        }
    }

    @Test
    fun aTooltipShowsAfterThePointerRestsAndGoesWhenItLeaves() {
        overlays { _, window ->
            window.hoverText("Tip")
            window.renderPng()
            assertFalse(window.shows("Hello there"))
            window.advance(250)
            window.renderPng()
            assertTrue(window.shows("Hello there"))
            window.window.mouseMove(300f, 300f)
            window.renderPng()
            assertFalse(window.shows("Hello there"))
        }
    }

    @Test
    fun aContextMenuOpensWhereTheElementWasRightClicked() {
        val view = object : View() {
            var at by state<dev.kpui.Point?>(null)
            var chosen by state("")

            override fun render(): Element = surface {
                sizeFull()
                onContextMenu { at = it.position }
                contextMenu(at, onClose = { at = null }) { item("Copy") { chosen = "Copy" } }
            }
        }
        val window = HeadlessWindow(320, 320) { view }
        try {
            window.renderPng()
            window.window.mouseDown(100f, 150f, dev.kpui.MouseButton.Right)
            window.window.mouseUp(100f, 150f, dev.kpui.MouseButton.Right)
            window.renderPng()
            val copy = window.find { it.text == "Copy" }.single().bounds
            assertTrue(copy.x > 100f && copy.y > 150f, "the menu opens at the press, below and to the right")
            window.clickText("Copy")
            assertEquals("Copy", view.chosen)
            assertEquals(null, view.at)
        } finally {
            window.dispose()
        }
    }
}

/** A text field above a text area, as a form for a note would have them. */
private class NoteForm(private val areaStyle: TextInput.() -> Unit = {}) : View() {
    var title by state("")
    var body by state("")

    override fun render(): Element = surface {
        col(); gap(16.px); p(16.px)
        textField(title, style = { id("title"); w(200.px) }) { title = it }
        textArea(body, placeholder = "Notes", style = { id("body"); w(200.px); areaStyle() }) { body = it }
    }
}

class TextAreaComponentTest {
    @AfterTest
    fun reset() {
        ThemeManager.mode = ThemeMode.System
        ThemeManager.light = Theme.light()
    }

    private fun open(view: NoteForm, block: (HeadlessWindow) -> Unit) {
        val host = HeadlessWindow(320, 400) { view }
        try {
            host.renderPng()
            block(host)
        } finally {
            host.dispose()
        }
    }

    @Test
    fun anAreaHasTheFieldsLookAndItsFirstLineWhereTheFieldHasItsText() = open(NoteForm()) { host ->
        ThemeManager.mode = ThemeMode.Light
        val window = host.window
        host.click("title")
        window.textInput("Title")
        host.click("body")
        window.textInput("First")
        host.renderPng()
        val field = host.boundsOf("title")
        val area = host.boundsOf("body")
        val fieldText = window.find { it.text == "Title" }.single().bounds
        val areaText = window.find { it.text == "First" }.single().bounds
        assertEquals(fieldText.y - field.y, areaText.y - area.y, 1.5f)
        // Three lines at least, with the field's box around them.
        assertTrue(area.height > 2.5f * (fieldText.height) + 8f, "area $area, a line $fieldText")
        val quads = window.scene.ops.filterIsInstance<DrawOp.Quad>()
        val fieldBox = quads.first { it.bounds == field }
        val areaBox = quads.first { it.bounds == area }
        assertEquals(fieldBox.fill, areaBox.fill)
        assertEquals(fieldBox.radii, areaBox.radii)
    }

    @Test
    fun enterBreaksTheLineAndTheAreaGrowsUpToItsMaximumHeight() {
        val view = NoteForm { maxH(120.px) }
        open(view) { host -> grows(view, host) }
    }

    private fun grows(view: NoteForm, host: HeadlessWindow) {
        val window = host.window
        host.click("body")
        val start = host.boundsOf("body").height
        for (line in 1..3) {
            window.textInput("Line $line")
            window.keyDown(Keys.Enter)
        }
        window.textInput("Line 4")
        host.renderPng()
        assertEquals("Line 1\nLine 2\nLine 3\nLine 4", view.body)
        val four = host.boundsOf("body").height
        assertTrue(four > start, "grew from $start to $four")
        for (line in 5..12) {
            window.keyDown(Keys.Enter)
            window.textInput("Line $line")
        }
        host.renderPng()
        assertEquals(120f, host.boundsOf("body").height)
        // The last line, where the caret is, shows; the first has scrolled away.
        assertTrue(window.find { it.text == "Line 12" }.single().isVisible)
        assertFalse(window.find { it.text == "Line 1" }.single().isVisible)
    }

    @Test
    fun textFieldRulesReachAnAreaAndTextAreaRulesComeAfterThem() = open(NoteForm()) { host ->
        ThemeManager.mode = ThemeMode.Light
        ThemeManager.light = Theme.light().styled {
            textField { rounded(0.px); bg(Color.White) }
            textArea { bg(Color.Black) }
        }
        host.renderPng()
        val quads = host.window.scene.ops.filterIsInstance<DrawOp.Quad>()
        val area = quads.first { it.bounds == host.boundsOf("body") }
        val field = quads.first { it.bounds == host.boundsOf("title") }
        assertEquals(0f, area.radii.topLeft)
        assertEquals(Color.Black, area.fill)
        assertEquals(Color.White, field.fill)
    }

    @Test
    fun aPageCoversTheWindowAndClosesWithEscape() {
        class Screen : View() {
            var open by state(false)
            var menu by state(false)
            var under = 0
            override fun render(): Element = surface {
                relative(); sizeFull(); p(16.px)
                button("Under") { id("under"); sizeFull(); onClick { under++ } }
                page(open, onClose = { open = false }) {
                    button("More") {
                        id("more"); onClick { menu = true }
                        menu(menu, onClose = { menu = false }) { item("Entry") { menu = false } }
                    }
                }
            }
        }
        val screen = Screen()
        val phone = HeadlessWindow(320, 480, clock = VirtualClock()) { screen }
        try {
            SystemAppearance.safeArea = Edges(30f, 0f, 20f, 0f)
            phone.click("under")
            screen.open = true
            phone.renderPng()
            assertEquals(Rect(0f, 0f, 320f, 480f), phone.boundsOf("box"))
            assertEquals(30f, phone.boundsOf("more").y, "clear of the status bar")
            // Nothing under it is reached, whether the page has something there or not.
            phone.click(160f, 300f)
            assertEquals(1, screen.under)
            // A menu of its own lies above it and closes alone.
            phone.click("more")
            assertTrue(phone.shows("Entry"))
            phone.window.keyDown("escape")
            phone.renderPng()
            assertFalse(screen.menu)
            assertTrue(screen.open)
            phone.window.keyDown("escape")
            assertFalse(screen.open)
            phone.renderPng()
            phone.click("under")
            assertEquals(2, screen.under)
        } finally {
            SystemAppearance.safeArea = Edges(0f, 0f, 0f, 0f)
            phone.dispose()
        }
    }

    @Test
    fun aSwipeFromTheEdgeCountsOnAPageThatChangesMeanwhile() {
        val page = object : View() {
            var seconds by state(0)
            var swipes = 0
            override fun render(): Element = surface {
                relative(); sizeFull()
                text("Playing for $seconds s")
                edgeSwipe { swipes++ }
            }
        }
        val phone = HeadlessWindow(320, 480, clock = VirtualClock()) { page }
        try {
            phone.renderFrame()
            val w = phone.window
            w.touchDown(0, 4f, 300f, 0)
            for (step in 1..10) {
                page.seconds++
                phone.renderFrame()
                w.touchMove(0, 4f + step * 20f, 300f, step * 16L)
            }
            w.touchUp(0, 204f, 300f, 200)
            assertEquals(1, page.swipes, "once, wherever on the edge it began")
            // One that goes up as far as to the side is still none.
            w.touchDown(0, 4f, 300f, 1000)
            page.seconds++
            phone.renderFrame()
            w.touchMove(0, 60f, 200f, 1016)
            w.touchUp(0, 60f, 200f, 1032)
            assertEquals(1, page.swipes)
        } finally {
            phone.dispose()
        }
    }

    @Test
    fun aSwipeFromTheLeftEdgeOpensTheDrawerAndADragClosesIt() {
        val screen = DrawerScreen()
        val phone = HeadlessWindow(320, 480, clock = VirtualClock()) { screen }
        try {
            var time = 0L
            fun after(millis: Long) {
                time += millis
                phone.advance(millis)
                phone.renderFrame()
            }
            phone.renderFrame()
            val w = phone.window
            // A tap on the edge and a drag up it open nothing.
            w.touchDown(0, 4f, 200f, time); after(16); w.touchUp(0, 4f, 200f, time); after(300)
            w.touchDown(0, 4f, 200f, time); w.touchMove(0, 10f, 300f, time + 16); after(16); w.touchUp(0, 10f, 300f, time); after(300)
            assertFalse(screen.open)
            // From the edge to the right: it opens and slides in.
            w.touchDown(0, 4f, 200f, time)
            w.touchMove(0, 20f, 202f, time + 16); after(16)
            assertFalse(screen.open, "within the slop")
            w.touchMove(0, 60f, 204f, time + 16); after(16)
            w.touchUp(0, 60f, 204f, time)
            after(300)
            assertTrue(screen.open)
            assertTrue(phone.shows("Files"))
            assertEquals(0f, phone.boundsOf("box").x)
            assertEquals(480f, phone.boundsOf("box").height)
            // Dragged to the left past a quarter of its width, it closes.
            val box = phone.boundsOf("box")
            w.touchDown(0, box.right - 20f, 200f, time)
            w.touchMove(0, box.right - 60f, 200f, time + 16); after(16)
            w.touchMove(0, box.right - 160f, 200f, time + 16); after(16)
            w.touchUp(0, box.right - 160f, 200f, time)
            after(16)
            assertFalse(screen.open)
        } finally {
            phone.dispose()
        }
    }
}
