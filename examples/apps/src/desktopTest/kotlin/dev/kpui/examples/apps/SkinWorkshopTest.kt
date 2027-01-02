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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The workshop on the apps that have skins. What it does to an arrangement is tested in kpui-skin. */
class SkinWorkshopTest {
    private var host: HeadlessWindow? = null

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    /** Whatever somebody begins with, the app's own look included, every screen can be arranged without anything else going wrong. */
    @Test
    fun everySkinOfEveryAppCanBeBegunWith() {
        val wrong = ArrayList<String>()
        for (make in listOf({ calculatorSkins() }, { phoneSkins() }, { notesSkins() }, { launcherSkins() })) for (i in make().skins.indices) {
            val host = make()
            val skin = host.skins[i]
            host.choose(skin)
            host.make()
            val shop = host.workshop!!
            val app = host.contract.app
            if (!shop.check.isClean) wrong += "$app ${skin.name}: ${shop.check.errors}"
            assertTrue(shop.isReadable)
            for ((screen, size) in shop.arrangements) {
                shop.open(screen, size)
                val parts = shop.parts()
                val a = parts.firstOrNull { one -> parts.any { shop.canSwap(one, it) } } ?: continue
                val b = parts.last { shop.canSwap(a, it) }
                shop.swap(a, b)
                shop.swap(a, b)
                if (!shop.check.isClean) wrong += "$app ${skin.name} ${screen.id} $size $a $b: ${shop.check.errors}"
                while (shop.canUndo) shop.undo()
            }
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    private fun HeadlessWindow.tap(id: String) {
        click(id)
        settle()
    }

    private fun HeadlessWindow.carry(from: String, to: String) {
        val (start, end) = listOf(from, to).map { key -> find { it.key == "part-$key" }.single().bounds.center }
        drag("part-$from", end.x - start.x, end.y - start.y)
        settle()
    }

    /** From the page with the skins to a calculator with its keys somewhere else, a calculation running all the while. */
    @Test
    fun aKeyIsDraggedSomewhereElseAndCountsThere() {
        val settings = SettingsStore.inMemory()
        val skins = calculatorSkins(settings)
        val model = CalculatorModel()
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { CalculatorView(model, calculatorThemes(ThemeMode.Light), NumberSymbols.English, skins) }
        host = window
        window.renderFrame()
        window.tap("keypad.digit.7")
        fun place(key: String) = window.find { it.key == key }.single().bounds
        val (seven, equals) = place("keypad.digit.7") to place("keypad.equals")
        window.tap("tools.look")
        window.tap("make-skin")
        window.carry("keypad.digit.7", "keypad.equals")
        val shop = assertNotNull(skins.workshop)
        assertTrue(shop.check.isClean, "${shop.check.issues}")
        assertEquals("keypad.digit.7", shop.selected)

        // The long display does not fit where a key was: the picture shows it, and the app does not.
        window.carry("display.primary", "keypad.digit.8")
        assertFalse(shop.check.isClean)
        assertTrue(window.shows("Calculation"))
        window.tap("workshop-keep")
        assertNotNull(skins.workshop, "with a fault it is not kept")
        window.tap("workshop-undo")
        assertTrue(shop.check.isClean)

        // Without dragging.
        window.tap("part-keypad.digit.1")
        window.tap("part-tool-swap")
        window.tap("part-keypad.digit.3")
        window.clickText("Name")
        window.settle()
        window.click("workshop-name")
        window.window.keyDown("a", Modifiers(control = true))
        window.window.textInput("Left hand")
        window.settle()
        window.tap("workshop-keep")
        assertFalse(skins.isOpen)
        assertEquals("Left hand", calculatorSkins(settings).current.name)
        assertEquals(equals.center, place("keypad.digit.7").center)
        assertEquals(seven.center, place("keypad.equals").center)
        window.tap("keypad.digit.7")
        window.tap("keypad.digit.1")
        assertEquals("771", model.expression)
    }

    @Test
    fun aFinishedSkinIsHandedOnAsAFileThatCanBeAdded() {
        val skins = calculatorSkins()
        val window = HeadlessWindow(1200, 800, clock = VirtualClock()) { CalculatorView(CalculatorModel(), calculatorThemes(ThemeMode.Light), NumberSymbols.English, skins) }
        host = window
        var given: SharedFile? = null
        skins.hand = { _, file -> given = file }
        skins.choose(skins.skins.first { it.name == "Paper" })
        window.settle()
        skins.open()
        skins.make()
        window.settle()
        window.tap("part-keypad.equals")
        window.tap("part-tool-larger")
        window.tap("workshop-share")
        val file = assertNotNull(given)
        assertEquals("My-Paper.json", file.name)
        val text = kotlinx.coroutines.runBlocking { file.read() }.decodeToString()
        assertTrue(SkinValidator(CalculatorContract).check(text).isClean)

        // Escape goes back to the skins, where it is gone on with, and then to the app.
        window.window.keyDown(Keys.Escape)
        window.settle()
        assertNull(skins.workshop)
        assertTrue(window.shows("Go on with My Paper"))
        window.tap("make-skin")
        window.tap("workshop-discard")
        assertTrue(window.shows("My Paper thrown away"))
        assertEquals("Paper", skins.current.name)
    }

    /** Every arrangement of every app has a picture whose parts can be picked. */
    @Test
    fun everyScreenHasItsPicture() {
        for (skins in listOf(calculatorSkins(), phoneSkins(), notesSkins(), launcherSkins())) for (wide in listOf(false, true)) {
            val themes = SkinThemes(skins, Themes(skins.contract.light, skins.contract.dark, ThemeMode.Light))
            val window = HeadlessWindow(if (wide) 1000 else 360, 700, clock = VirtualClock()) {
                object : View() {
                    override fun render(): Element = surface(themes) { skinSheet(themes, skins.contract.screens.first()) }
                }
            }
            window.renderFrame()
            skins.open()
            skins.make()
            window.settle()
            val shop = skins.workshop!!
            for ((screen, size) in shop.arrangements) {
                shop.open(screen, size)
                window.settle()
                val there = window.find { (it.key as? String)?.startsWith("part-") == true }.map { (it.key as String).removePrefix("part-") }
                // What comes and goes has nothing to show.
                val missing = (shop.parts() - there.toSet()).filter { skins.contract.slot(it)?.collapses != true }
                assertEquals(emptyList(), missing, "${skins.contract.app} ${screen.id} $size")
                val picture = window.find { it.key == "workshop-picture" }.single()
                assertEquals(picture.bounds, picture.visibleBounds, "${skins.contract.app} ${screen.id} $size")
            }
            window.dispose()
            skins.close()
        }
    }
}
