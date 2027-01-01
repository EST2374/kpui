package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calculator.CalculatorContract
import dev.kpui.examples.apps.calculator.CalculatorModel
import dev.kpui.examples.apps.calculator.CalculatorView
import dev.kpui.examples.apps.calculator.NumberSymbols
import dev.kpui.examples.apps.calculator.calculatorManifests
import dev.kpui.examples.apps.calculator.calculatorSkins
import dev.kpui.examples.apps.calculator.calculatorThemes
import dev.kpui.skin.*
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The calculator in its skins (docs/SKINS.md). What a manifest may say and what falls back is tested in kpui-skin. */
class SkinTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        AppLook.reset()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private val validator = SkinValidator(CalculatorContract)

    private fun open(width: Int = 390, height: Int = 800, mode: ThemeMode = ThemeMode.Light, skins: SkinHost = calculatorSkins(), model: CalculatorModel = CalculatorModel()): HeadlessWindow {
        host?.dispose()
        val window = HeadlessWindow(width, height, clock = VirtualClock()) { CalculatorView(model, calculatorThemes(mode), NumberSymbols.English, skins) }
        host = window
        window.renderFrame()
        return window
    }

    private fun SkinHost.choose(name: String) = choose(skins.first { it.name == name })

    private fun HeadlessWindow.keypad(vararg keys: String) {
        for (key in keys) click(if (key.length == 1) "keypad.digit.$key" else "keypad.$key")
    }

    private fun places(window: HeadlessWindow) = CalculatorContract.keys.map { window.boundsOf(it.slot.id) }

    @Test
    fun theSkinsThatComeWithTheAppAndItsOwnLookAreClean() {
        for (text in calculatorManifests) assertEquals(emptyList(), validator.check(text).issues)
        assertEquals(emptyList(), validator.check(CalculatorContract.defaultSkin).issues)
        assertEquals(listOf("kpui", "Paper", "Pocket", "Till roll", "Numpad"), calculatorSkins().skins.map { it.name })
    }

    /** What docs/SKINS.md shows a designer works as it is there, and it names all there is to use. */
    @Test
    fun theManifestOfTheDocumentIsClean() {
        val document = java.io.File("../../docs/SKINS.md").readText()
        assertEquals(emptyList(), validator.check(document.substringAfter("```json").substringBefore("```")).issues)
        for (name in CalculatorContract.roles + ThemeColor.entries.map { it.key } + SkinFont.entries.map { it.key }) {
            assertTrue("`$name`" in document, "the document says nothing of $name")
        }
        for (slot in CalculatorContract.slots) {
            val name = if (slot.id.startsWith("keypad.digit.")) "keypad.digit.0" else slot.id
            assertTrue("`$name`" in document, "the document says nothing of $slot")
        }
    }

    /** What the validator works out with its rule of thumb holds with real text: on the smallest phone every key can be hit. */
    @Test
    fun everythingIsThereAndLargeEnoughOnTheSmallestPhone() {
        val skins = calculatorSkins()
        for (skin in skins.skins) {
            skins.choose(skin)
            // 360 × 640 less its bars.
            val window = open(360, 640 - 72, skins = skins)
            val labels = window.semantics().nodes.map { it.label }
            for (slot in CalculatorContract.slots.filterIsInstance<ActionSlot>()) {
                val box = window.boundsOf(slot.id)
                assertTrue(box.width >= SkinValidator.TOUCH && box.height >= SkinValidator.TOUCH, "${skin.name}: $slot $box")
                // A screen reader hears the same words whatever it looks like.
                assertTrue(slot.label in labels, "${skin.name}: ${slot.label}")
            }
            assertTrue("Send feedback" in labels, skin.name)
        }
    }

    @Test
    fun everySkinCalculatesTheSame() {
        val skins = calculatorSkins()
        for (skin in skins.skins) {
            skins.choose(skin)
            val model = CalculatorModel()
            val window = open(skins = skins, model = model)
            window.keypad("1", "2", "point", "5", "times", "brackets", "3", "plus", "4", "brackets", "minus", "6", "percent")
            assertEquals("12.5×(3+4)−6%", model.expression, skin.name)
            window.keypad("clear", "7", "8", "9", "0", "divide", "2", "sign", "equals")
            assertEquals("−3945", model.expression, skin.name)
            window.click("tools.backspace")
            assertEquals("−394", model.expression, skin.name)
        }
    }

    /** A long calculation gets smaller until all of it is there, on the smallest phone as well. */
    @Test
    fun aLongCalculationIsAllThereInTheAppsOwnLook() {
        val model = CalculatorModel()
        repeat(10) { for (key in listOf("1", "2", "3", "4", "+")) model.press(key) }
        val window = open(360, 640 - 72, model = model)
        val display = window.boundsOf("display.primary")
        val first = window.boundsOf("glyph-0")
        assertTrue(first.y >= display.y - 1f, "$first in $display")
    }

    /** Every mode opens from every skin and is left again by the same button. */
    @Test
    fun everySkinLeadsToEveryMode() {
        val skins = calculatorSkins()
        for (skin in skins.skins) {
            skins.choose(skin)
            val model = CalculatorModel()
            val window = open(skins = skins, model = model)
            val modes = mapOf<String, () -> Boolean>(
                "tools.history" to { model.historyOpen }, "tools.converter" to { model.converter.open },
                "tools.programmer" to { model.programmer.open }, "tools.scientific" to { model.scientific },
            )
            for ((button, isOpen) in modes) {
                window.click(button)
                window.settle()
                assertTrue(isOpen(), "${skin.name}: $button")
                assertTrue(window.find { it.key == "tools.look" }.isNotEmpty() || button in listOf("tools.converter", "tools.programmer"), "${skin.name}: $button")
                window.click(button)
                window.settle()
                assertFalse(isOpen(), "${skin.name}: $button")
            }
        }
    }

    /** The switch in the middle of a calculation, by the user's own taps. */
    @Test
    fun switchingTheSkinKeepsWhatIsBeingDone() {
        val settings = SettingsStore.inMemory()
        val skins = calculatorSkins(settings)
        val model = CalculatorModel()
        val window = open(skins = skins, model = model)
        window.keypad("8", "plus", "1", "equals", "clear", "1", "2", "times", "3")
        model.placeCaret(1)
        window.settle()
        for (name in listOf("Pocket", "Till roll", "Numpad", "Paper", "kpui", "Till roll")) {
            val before = places(window) to skins.current.id
            window.click("tools.look")
            window.settle()
            window.click("skin-${skins.skins.first { it.name == name }.id}")
            window.settle()
            window.window.keyDown(Keys.Escape)
            window.settle()
            assertEquals(name, skins.current.name)
            // Paper is the only one that leaves the arrangement as it is.
            if (name != "kpui") assertNotEquals(before.first, places(window), "from ${before.second} to $name")
            assertEquals("12×3", model.expression)
            assertEquals(1, model.caret)
            assertEquals("36", model.preview)
            assertEquals(listOf("9"), model.history.map { it.result })
        }
        // And it goes on where it was: at the caret, with keys and keyboard.
        window.keypad("5")
        window.window.keyDown("0")
        assertEquals("1502×3", model.expression)
        // The roll shows what was done before this skin was put on, and takes a tap.
        window.click("calc-1")
        assertTrue(model.expression.startsWith("9") || "9" in model.expression, model.expression)

        // The next start finds the choice; a skin that is gone is the app's own look.
        assertEquals("Till roll", calculatorSkins(settings).current.name)
        settings["skin"] = "somebody.elses"
        assertTrue(skins.current.isDefault)
    }

    @Test
    fun aManifestIsFollowedWhileItIsWritten() {
        val skins = calculatorSkins()
        val model = CalculatorModel()
        val window = open(skins = skins, model = model)
        window.keypad("7")
        fun file(size: Int) = """{ "format": 1, "app": "calculator", "contract": 1, "id": "test", "name": "Test", "styles": { "digit": { "size": $size } } }"""
        fun size() = skins.current.manifest.styles["digit"]?.size
        var text: String? = file(20)
        val told = ArrayList<SkinCheck>()
        skins.follow({ text }, told::add)
        window.advance(1000)
        assertEquals(SkinSize(fixed = 20f), size())
        assertEquals(1, told.size, "told once per text")
        // Half a file, as an editor writes it, leaves the last good one.
        text = text!!.dropLast(9)
        window.advance(1000)
        assertEquals(SkinSize(fixed = 20f), size())
        assertTrue(told.last().isRefused)
        text = file(24)
        window.advance(1000)
        assertEquals(SkinSize(fixed = 24f), size())
        window.keypad("1")
        assertEquals("71", model.expression)
        // Choosing one ends it.
        skins.choose(skins.skins.first())
        assertTrue(skins.current.isDefault)
        skins.release()
    }

    @Test
    fun theAppsOwnLookFollowsTheUsersAndASkinBringsItsOwn() {
        val skins = calculatorSkins()
        val app = calculatorThemes(ThemeMode.Light)
        val themes = SkinThemes(skins, app)
        assertSame(app.current, themes.current)
        AppLook.choose(AppColor.ofHue(300f))
        assertSame(app.current, themes.current)
        skins.choose("Numpad")
        val numpad = themes.current
        assertEquals(rgb(0x4338CA), numpad.palette.accent)
        assertSame(numpad, themes.current, "asked for by every component of a frame")
        app.mode = ThemeMode.Dark
        assertEquals(rgb(0xA5B4FC), themes.current.palette.accent)
        // One set of colours holds in both modes, and the status bar's signs go by what is seen.
        skins.choose("Pocket")
        app.mode = ThemeMode.Light
        assertTrue(themes.current.isDark)
        assertFalse(app.current.isDark)
    }
}
