package dev.kpui.components

import dev.kpui.Color
import dev.kpui.DrawOp
import dev.kpui.Element
import dev.kpui.Keys
import dev.kpui.TextStyle
import dev.kpui.View
import dev.kpui.bg
import dev.kpui.child
import dev.kpui.col
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.desktop.SkiaTextSystem
import dev.kpui.div
import dev.kpui.gap
import dev.kpui.h
import dev.kpui.overflowYScroll
import dev.kpui.p
import dev.kpui.px
import dev.kpui.rgb
import dev.kpui.rounded
import dev.kpui.row
import dev.kpui.sizeFull
import dev.kpui.text
import dev.kpui.w
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A row that starts with an empty text, which must take no room. */
private class EmptyTextRow : View() {
    override fun render(): Element = div { row(); text(""); text("visible") }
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
        button("Click", ButtonVariant.Primary) { onClick { clicks++ } }       // y 16..48
        checkbox(checked, "Check") { checked = it }                           // y 64..
        switch(on) { on = it }                                                // y 96..116
        slider(level, style = { w(200.px) }) { level = it }                   // y 132..152
        textField(name, style = { w(200.px) }) { name = it }                  // y 168..200
        radio(choice == "b", "B") { choice = "b" }                            // y 216..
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

class ComponentsTest {
    private val view = Form()
    private val host = HeadlessWindow(320, 320) { view }
    private val window = host.window

    private fun frame() { host.renderPng() }

    private fun click(x: Float, y: Float) {
        window.mouseDown(x, y)
        window.mouseUp(x, y)
        frame()
    }

    @AfterTest
    fun reset() {
        host.dispose()
        ThemeManager.mode = ThemeMode.System
        ThemeManager.light = Theme.light()
    }

    @Test
    fun buttonClicks() {
        frame()
        click(30f, 30f)
        assertEquals(1, view.clicks)
    }

    @Test
    fun checkboxTogglesFromBoxAndLabel() {
        frame()
        click(24f, 74f)
        assertTrue(view.checked)
        click(60f, 74f)
        assertFalse(view.checked)
    }

    @Test
    fun switchAndRadioChangeState() {
        frame()
        click(30f, 106f)
        assertTrue(view.on)
        click(24f, 226f)
        assertEquals("b", view.choice)
    }

    @Test
    fun sliderFollowsClickDragAndKeys() {
        frame()
        // The thumb is 16 px wide, so the usable track runs from x = 24 to x = 208.
        window.mouseDown(116f, 142f)
        frame()
        assertEquals(0.5f, view.level, 0.01f)
        window.mouseMove(300f, 142f)
        frame()
        assertEquals(1f, view.level)
        window.mouseUp(300f, 142f)
        window.keyDown(Keys.Home)
        frame()
        assertEquals(0f, view.level)
        window.keyDown(Keys.Right)
        frame()
        assertEquals(0.05f, view.level, 0.001f)
    }

    @Test
    fun textFieldTypesWithRealTextMetrics() {
        frame()
        click(40f, 184f)
        for (char in "kpui") window.textInput(char.toString())
        frame()
        assertEquals("kpui", view.name)
        window.keyDown(Keys.Home)
        window.keyDown(Keys.Delete)
        frame()
        assertEquals("pui", view.name)
        // Clicking at the far right of the field puts the caret at the end.
        click(200f, 184f)
        window.textInput("!")
        frame()
        assertEquals("pui!", view.name)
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
            val texts = row.window.scene.ops.filterIsInstance<DrawOp.Text>()
            assertEquals(listOf("", "visible"), texts.map { it.layout.text })
            // The sibling starts where the empty text does instead of far off-screen.
            assertEquals(listOf(0f, 0f), texts.map { it.x })
        } finally {
            row.dispose()
        }
    }

    @Test
    fun framesFromCachedViewsHaveTheSamePixelsAsFullOnes() {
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
        pageHost.window.mouseMove(60f, 200f)
        assertSameAsFull("the pointer is over a button", 0)
        // And with the hover style still showing, the page scrolls on by whole and half pixels.
        assertTrue(pageHost.window.scroll(100f, 100f, 0f, 20f))
        assertSameAsFull("the page scrolled under the pointer", 0)
        assertTrue(pageHost.window.scroll(100f, 100f, 0f, 11f))
        assertSameAsFull("the page scrolled by half a pixel", 0)
        pageHost.dispose()
    }
}
