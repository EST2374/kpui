package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import java.io.File
import kotlin.math.abs
import kotlin.math.pow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Corner styles, tones of a colour, and the Material 3 theme: whole looks made out of a few values. */
class LooksTest {
    private var host: HeadlessWindow? = null

    @AfterTest
    fun dispose() {
        host?.dispose()
    }

    private fun luminance(color: Color): Double {
        fun part(c: Int) = (c / 255.0).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * part(color.red) + 0.7152 * part(color.green) + 0.0722 * part(color.blue)
    }

    private fun contrast(a: Color, b: Color): Double {
        val (dark, light) = listOf(luminance(a), luminance(b)).sorted()
        return (light + 0.05) / (dark + 0.05)
    }

    // In CIE L*, worked out from the pixels rather than by the code under test.
    private fun lightness(color: Color): Double {
        val y = luminance(color)
        return if (y > 0.008856) 116 * Math.cbrt(y) - 16 else 903.3 * y
    }

    @Test
    fun roundIsWhatAThemeHadBefore() {
        assertEquals(CornerStyle.Round, Theme.light().metrics.cornerStyle)
        assertEquals(Corners.all(10f), Theme.light().metrics.radii(10f))
    }

    @Test
    fun eachStyleCutsTheCornersItsWay() {
        fun radii(style: CornerStyle, radius: Float = 12f) = Theme.light().withCorners(style).metrics.radii(radius)
        assertEquals(Corners(12f, 4f, 12f, 12f), radii(CornerStyle.Drop))
        assertEquals(Corners(12f, 4f, 12f, 4f), radii(CornerStyle.Leaf))
        assertEquals(Corners.all(3f), radii(CornerStyle.Square))
        assertTrue(radii(CornerStyle.Pill).topLeft > 12f)
        assertEquals(40f, radii(CornerStyle.Pill, 40f).topLeft, "a surface that is rounder already stays as it is")
        assertEquals(Corners.all(2f), radii(CornerStyle.Drop, 2f), "the sharp corner is never the rounder one")
    }

    @Test
    fun ofTwoStyleSheetsTheSecondWins() {
        val first = Theme.light().styled { card { p(3.px) }; button { p(5.px) } }.styles
        val both = first + Theme.light().styled { card { p(9.px) } }.styles
        val card = Div()
        both.apply(card, "card")
        assertEquals(Div().p(9.px).style.padding, card.style.padding)
        val button = Div()
        both.apply(button, "button")
        assertEquals(Div().p(5.px).style.padding, button.style.padding)
    }

    @Test
    fun aToneIsAsLightAsItSaysInEveryHue() {
        for (color in listOf(rgb(0xE53935), rgb(0xFDD835), rgb(0x1E88E5), rgb(0x1DAA61), rgb(0x8E24AA), Color.Black, Color.White)) {
            for (tone in listOf(0f, 10f, 40f, 80f, 98f, 100f)) {
                val shown = color.withTone(tone)
                assertTrue(abs(lightness(shown) - tone) < 1.0, "$color at $tone came out at ${lightness(shown)}")
                assertTrue(abs(shown.tone - lightness(shown)) < 0.1, "$shown says ${shown.tone}")
            }
        }
        val grey = rgb(0xE53935).withTone(50f, 0f)
        assertTrue(abs(grey.red - grey.blue) <= 1 && abs(grey.red - grey.green) <= 1, "no chroma is grey: $grey")
        val red = rgb(0xE53935).withTone(40f)
        assertTrue(red.red > red.green + 60 && red.red > red.blue + 60, "red stays red: $red")
        assertEquals(128, rgb(0xE53935).withAlpha(128 / 255f).withTone(40f).alpha)
    }

    @Test
    fun materialIsReadableInAnyColour() {
        for (seed in listOf(rgb(0x6750A4), rgb(0xE53935), rgb(0xFDD835), rgb(0x1E88E5), rgb(0x1DAA61), Color.Black)) {
            for (dark in listOf(false, true)) {
                val p = material3Theme(seed, dark).palette
                val pairs = listOf(
                    p.onAccent to p.accent, p.onDanger to p.danger, p.text to p.window, p.text to p.surfacePressed,
                    p.textMuted to p.window, p.textMuted to p.surface, p.accent to p.window,
                )
                for ((ink, ground) in pairs) {
                    assertTrue(contrast(ink, ground) >= 4.5, "seed $seed, dark $dark: ${contrast(ink, ground)}")
                }
            }
        }
    }

    @Test
    fun aThemesOwnerCanPutTheUsersChoiceOnTop() {
        class Chosen : Themes() {
            var accent by state<Color?>(null)
            private var made: Pair<Theme, Color>? = null
            private var result = super.current
            override val current: Theme
                get() {
                    val base = super.current
                    val color = accent ?: return base
                    if (made?.first !== base || made?.second != color) {
                        made = base to color
                        result = base.withAccent(color)
                    }
                    return result
                }
        }
        val themes = Chosen()
        var renders = 0
        val window = HeadlessWindow(200, 100) {
            object : View() {
                override fun render(): Element {
                    renders++
                    return surface { button("Go", ButtonVariant.Primary) }
                }
            }
        }
        host = window
        window.window.themes = themes
        window.renderFrame()
        val before = window.screenshotPixels()
        val rendered = renders
        themes.accent = rgb(0xC62828)
        window.renderFrame()
        assertEquals(rendered + 1, renders, "the choice alone renders the view again")
        assertNotEquals(before, window.screenshotPixels())
    }

    private fun HeadlessWindow.screenshotPixels(): Int {
        val file = File.createTempFile("looks", ".png")
        try {
            screenshot(file)
            return file.readBytes().contentHashCode()
        } finally {
            file.delete()
        }
    }

    private class Sampler : View() {
        override fun render(): Element = surface {
            col(); gap(14.px); p(20.px); itemsStart()
            div {
                row(); gap(10.px)
                button("Primary", ButtonVariant.Primary); button("Default"); button("Ghost", ButtonVariant.Ghost)
                button("Delete", ButtonVariant.Danger); button("Off", enabled = false)
            }
            div { row(); gap(8.px); chip("Metres", selected = true); chip("Feet"); chip("Miles") }
            segmentedButton(listOf("Day", "Week", "Month"), "Week", label = { it }) {}
            div { row(); gap(16.px); checkbox(true, "On") {}; checkbox(false, "Off") {}; radio(true, "One") {}; radio(false, "Two") {}; switch(true) {}; switch(false) {} }
            div { row(); gap(12.px); textField("Vienna", style = { w(180.px) }) {}; searchField("", "Search", style = { w(200.px) }) {} }
            slider(0.4f, style = { w(300.px) }) {}
            progressBar(0.6f) { w(300.px) }
            card { col(); gap(6.px); w(400.px); heading("A card", level = 3); caption("With what belongs together.") }
            snackbar("Note deleted", "Undo", onAction = {}, floating = false, style = { w(300.px) })
        }
    }

    /** Not checked against anything: the pictures show every look at once, for people to judge. */
    @Test
    fun picturesOfEveryLook() {
        val folder = File("build/looks").apply { mkdirs() }
        val looks = CornerStyle.entries.map { it.name.lowercase() to Theme.light().withCorners(it, 10.px) } + listOf(
            "drop-dark" to Theme.dark().withCorners(CornerStyle.Drop, 10.px),
            "material" to material3Theme(), "material-dark" to material3Theme(dark = true),
            "material-green" to material3Theme(rgb(0x1DAA61)),
        )
        for ((name, look) in looks) {
            val window = HeadlessWindow(620, 540) { Sampler() }
            window.window.themes = Themes(light = look, dark = look)
            window.screenshot(File(folder, "$name.png"))
            window.dispose()
        }
        assertEquals(looks.size, folder.listFiles().orEmpty().count { it.extension == "png" })
    }
}
