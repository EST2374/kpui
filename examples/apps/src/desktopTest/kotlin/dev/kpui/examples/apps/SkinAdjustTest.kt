package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calculator.*
import dev.kpui.examples.apps.launcher.launcherSkins
import dev.kpui.examples.apps.notes.notesSkins
import dev.kpui.examples.apps.phone.phoneSkins
import dev.kpui.skin.*
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What a user changes about the skins that come with the apps. What is kept of it and how is tested in kpui-skin. */
class SkinAdjustTest {
    private var host: HeadlessWindow? = null

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    private fun SkinHost.choose(name: String) = choose(skins.first { it.name == name })

    private fun HeadlessWindow.tap(id: String) {
        click(id)
        settle()
    }

    private fun HeadlessWindow.says(words: String): Boolean = semantics().nodes.any { words in it.label.orEmpty() } || shows(words)

    /** From the page with the skins to another colour, and back to what is being calculated. */
    @Test
    fun aColourIsChangedBesideTheRunningCalculator() {
        val settings = SettingsStore.inMemory()
        val skins = calculatorSkins(settings)
        val model = CalculatorModel()
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { CalculatorView(model, calculatorThemes(ThemeMode.Light), NumberSymbols.English, skins) }
        host = window
        window.renderFrame()
        for (key in listOf("7", "5")) window.click("keypad.digit.$key")
        window.tap("tools.look")
        assertEquals(0, window.find { it.key == "adjust-skin" }.size, "the app's own look has its settings")
        skins.choose("Pocket")
        window.settle()
        window.tap("adjust-skin")

        fun accent() = skins.current.manifest.tokens.dark.getValue("accent")
        window.tap("adjust-color-accent")
        window.drag("adjust-hue", 60f, 0f)
        window.settle()
        val dragged = accent()
        assertTrue(dragged != rgb(0xF2C230), "$dragged")
        window.click("adjust-code")
        fun type(code: String) {
            window.window.keyDown("a", Modifiers(control = true))
            window.window.textInput(code)
            window.settle()
        }
        type("6fd0")
        assertEquals(dragged, accent(), "no colour yet")
        type("#6fd0c0")
        assertEquals(rgb(0x6FD0C0), accent())

        // One on which its text cannot be read is shown in the picture only.
        type("#303030")
        assertEquals(rgb(0x6FD0C0), accent())
        assertTrue(window.says("hard to read"))
        window.tap("adjust-mend")
        assertFalse(window.says("hard to read"))
        assertTrue(SkinValidator(CalculatorContract).check(skins.current).isClean)

        val size = skins.current.manifest.tokens.sizes.getValue("keyCorners")
        skins.adjustment!!.setSize("keyCorners", 10f)
        window.settle()
        assertEquals(10f, skins.current.manifest.tokens.sizes["keyCorners"])
        window.tap("adjust-reset")
        assertEquals(size, skins.current.manifest.tokens.sizes["keyCorners"])
        window.tap("adjust-undo")
        assertEquals(10f, skins.current.manifest.tokens.sizes["keyCorners"])

        // Escape goes one step back at a time.
        window.window.keyDown(Keys.Escape)
        window.settle()
        assertTrue(window.find { it.key == "skin-default" }.isNotEmpty())
        window.window.keyDown(Keys.Escape)
        window.settle()
        window.click("keypad.digit.1")
        assertEquals("751", model.expression)
        assertEquals(10f, calculatorSkins(settings).current.manifest.tokens.sizes["keyCorners"])
    }

    /** Whatever somebody does to a skin that comes with an app, the app can be read and used, and there is a way out. */
    @Test
    fun noChangeMakesAnAppUnusable() {
        val extremes = listOf(rgb(0x000000), rgb(0xFFFFFF), rgb(0x808080), rgb(0xFF0000), rgb(0xFFFF00), rgb(0x1030FF))
        for (host in listOf(calculatorSkins(), phoneSkins(), notesSkins(), launcherSkins())) {
            val validator = SkinValidator(host.contract)
            for (skin in host.skins.drop(1)) {
                host.choose(skin)
                host.open()
                host.adjust()
                val work = host.adjustment!!
                val what = "${host.contract.app}, ${skin.name}"
                for (dark in if (work.hasBothModes) listOf(false, true) else listOf(false)) for (name in work.colors(dark).keys) for (color in extremes) {
                    work.setColor(name, color, dark)
                    work.mend()
                    assertFalse(work.isHardToRead || work.isTooTight, "$what: $name as $color")
                }
                assertEquals(emptyList(), validator.check(host.current).errors, what)
                for (name in skin.manifest.tokens.sizes.keys) for (size in work.rangeOf(name).let { listOf(it.start, it.endInclusive) }) {
                    work.setSize(name, size)
                    work.mend()
                    assertFalse(work.isHardToRead || work.isTooTight, "$what: $name as $size")
                }
                assertEquals(emptyList(), validator.check(host.current).errors, what)
                work.reset()
                host.close()
                assertEquals(skin.manifest, host.current.manifest, what)
            }
        }
    }
}
