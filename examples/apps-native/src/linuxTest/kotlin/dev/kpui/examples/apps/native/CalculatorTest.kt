package dev.kpui.examples.apps.native

import dev.kpui.SettingsStore
import dev.kpui.ThemeMode
import dev.kpui.examples.apps.calculator.CalculatorModel
import dev.kpui.examples.apps.calculator.CalculatorView
import dev.kpui.examples.apps.calculator.NumberSymbols
import dev.kpui.examples.apps.calculator.calculatorSkins
import dev.kpui.examples.apps.calculator.calculatorThemes
import dev.kpui.examples.platform.PosixFolder
import dev.kpui.kpuiTest
import dev.kpui.native.HeadlessWindow
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import platform.posix.mkdir

/** The calculator as a program for Linux has it: its views drawn without Skia, its numbers counted without Java. */
class CalculatorTest {
    @Test
    fun theKeysCalculate() = kpuiTest {
        for ((name, mode) in listOf("calculator" to ThemeMode.Light, "calculator-dark" to ThemeMode.Dark)) {
            val model = CalculatorModel()
            val host = HeadlessWindow(400, 720, scale = 2f) { CalculatorView(model, calculatorThemes(mode), NumberSymbols.English) }
            host.settle()
            for (key in listOf("keypad.digit.0", "keypad.point", "keypad.digit.1", "keypad.plus", "keypad.digit.0", "keypad.point", "keypad.digit.2")) host.click(key)
            host.settle()
            assertTrue(host.shows("0.1+0.2"))
            // Exact, where a double gives 0.30000000000000004.
            assertTrue(host.shows("0.3"))
            host.click("keypad.equals")
            host.settle()
            assertEquals("0.3", model.expression)
            for (key in listOf("keypad.times", "keypad.digit.1", "keypad.digit.2", "keypad.digit.3", "keypad.digit.4", "keypad.digit.5", "keypad.digit.6", "keypad.digit.7")) host.click(key)
            host.settle()
            assertTrue(host.shows("370,370.1"), "the preview of ${model.expression}")
            picture(host, name)
            model.release()
            host.dispose()
        }
    }

    @Test
    fun onItsSideItHasTheScientificKeys() = kpuiTest {
        val model = CalculatorModel()
        val host = HeadlessWindow(800, 390, scale = 2f) { CalculatorView(model, symbols = NumberSymbols(',', '.')) }
        host.settle()
        for (key in listOf("keypad.sin", "keypad.digit.3", "keypad.digit.0")) host.click(key)
        host.settle()
        assertTrue(host.shows("sin(30"), model.expression)
        picture(host, "calculator-wide")
        host.click("keypad.equals")
        host.settle()
        // Radians unless the user chose degrees; the expression keeps a point whatever sign the display writes.
        assertEquals(if (model.degrees) "0.5" else "−0.988031624093", model.expression)
        model.release()
        host.dispose()
    }

    @Test
    fun aSkinIsReadFromItsFile() = kpuiTest {
        val place = "/tmp/kpui-skin-${Random.nextLong().toULong()}"
        val folder = PosixFolder(place)
        assertNull(runBlocking { designedSkin("$place/none.json").read() })
        folder.write("pocket.json", "{ \"format\": 1 }".encodeToByteArray())
        folder.write("assets/wood.png", byteArrayOf(1, 2, 3))
        folder.write("assets/notes.txt", byteArrayOf(4))
        val skin = runBlocking { designedSkin("$place/pocket.json").read() }!!
        assertEquals("{ \"format\": 1 }", skin.manifest)
        assertEquals(setOf("wood.png"), skin.files.keys)
        // A manifest that is none is told of, and the skin before stays.
        val skins = calculatorSkins(SettingsStore.inMemory())
        val check = runBlocking { skins.tryOut(skin) }
        assertTrue(check.isRefused && check.skin.isDefault, check.issues.toString())
        skins.release()
        for (file in listOf("assets/wood.png", "assets/notes.txt", "assets")) folder.delete(file)
        folder.delete("pocket.json")
        folder.delete("")
    }

    // For looking at, in examples/apps-native/build/apps/.
    private fun picture(host: HeadlessWindow, name: String) {
        mkdir("build", 0x1FFu)
        mkdir("build/apps", 0x1FFu)
        assertTrue(host.screenshot("build/apps/$name.png"))
    }
}
