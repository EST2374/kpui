package dev.kpui.examples.keyboard

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** W10 of APPS-ROADMAP.md: the keys have the shape and the colour picked for kpui's apps, or some of their own. */
class KeyboardLookTest {
    private val settings = SettingsStore.inMemory()

    @Test
    fun theKeysFollowTheAppsUntilTheyGetALookOfTheirOwn() {
        val model = KeyboardModel(settings)
        assertEquals(KeyShape.Drop, model.look.shape)
        assertEquals("Green", KeyColor.named.first { it.second == model.look.color }.first)
        model.look.appsChose("Leaf", "d32f2f")
        assertEquals(KeyShape.Leaf, model.look.shape)
        assertEquals("Red", KeyColor.named.first { it.second == model.look.color }.first)
        // As soon as the process starts again, before the apps are asked.
        assertEquals(KeyShape.Leaf, KeyboardModel(settings).look.shape)

        val host = HeadlessWindow(390, 1400) { KeyboardSettingsView(model) }
        host.renderFrame()
        assertTrue(host.find { it.key == "shape-Pill" }.isEmpty(), "nothing to pick while the apps say it")
        host.click("keyboard-look-apps")
        host.renderFrame()
        assertEquals(KeyShape.Leaf, model.look.shape, "it stays as it was")
        host.click("shape-Pill")
        host.renderFrame()
        host.click("color-Blue")
        host.renderFrame()
        assertEquals(KeyShape.Pill, model.look.shape)
        assertEquals(KeyColor.named.first { it.first == "Blue" }.second, model.look.color)
        model.look.appsChose(null, null)
        assertEquals(KeyShape.Pill, KeyboardModel(settings).look.shape, "kept, and no longer the apps' business")
        host.click("keyboard-look-apps")
        assertEquals(KeyShape.Drop, model.look.shape)
        host.dispose()
    }

    @Test
    fun whatTheAppsSayIsTakenOnlyWhereTheKeyboardKnowsIt() {
        val look = KeyboardLook()
        look.appsChose("Star", "no colour")
        assertEquals(KeyShape.Drop, look.shape)
        assertEquals(KeyboardLook().color, look.color)
        look.appsChose("Material", "123456")
        assertEquals(KeyShape.Material, look.shape)
        assertEquals(rgb(0x123456), look.color.seed)
        assertTrue(look.asInTheApps)
    }

    @Test
    fun theActionKeyCanBeReadInEveryColour() {
        fun part(value: Int): Double = (value / 255.0).let { if (it <= 0.04045) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
        fun light(color: Color) = 0.2126 * part(color.red) + 0.7152 * part(color.green) + 0.0722 * part(color.blue)
        fun contrast(a: Color, b: Color) = (maxOf(light(a), light(b)) + 0.05) / (minOf(light(a), light(b)) + 0.05)
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) for (shape in KeyShape.entries) for ((name, color) in KeyColor.named) {
            val look = KeyboardLook().apply { choose(shape); choose(color) }
            val palette = keyboardThemes(mode, look).current.palette
            assertTrue(contrast(palette.accent, palette.onAccent) >= 4.5, "$name, $shape, $mode: the action key")
            assertTrue(contrast(palette.surface, palette.text) >= 7, "$name, $shape, $mode: the letters")
        }
    }
}
