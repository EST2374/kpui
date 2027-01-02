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
        for (screen in CalculatorContract.screens) assertTrue("`${screen.id}`" in document, "the document says nothing of ${screen.id}")
        for (slot in CalculatorContract.slots) {
            val name = if (slot.id.startsWith("keypad.digit.")) "keypad.digit.0" else if (slot.id.startsWith("keypad.hex.")) "keypad.hex.a" else slot.id
            assertTrue("`$name`" in document, "the document says nothing of $slot")
        }
    }

    /** Each screen on the smallest phone, less its bars: how high it is, and how the model gets there. */
    private val screens: Map<SkinScreen, List<Pair<Size, CalculatorModel.() -> Unit>>> = with(CalculatorContract) {
        val upright = Size(360f, 568f)
        val wide = Size(592f, 336f)
        fun both(open: CalculatorModel.() -> Unit) = listOf(upright to open, wide to open)
        mapOf(
            basic to listOf(upright to {}),
            CalculatorContract.scientific to listOf(upright to { scientific = true }),
            sideways to listOf(wide to {}),
            past to both { historyOpen = true },
            CalculatorContract.converter to both { converter.open = true },
            CalculatorContract.programmer to both { programmer.open = true },
        )
    }

    /** What the validator works out with its rule of thumb holds with real text: on the smallest phone every key can be hit. */
    @Test
    fun everythingIsThereAndLargeEnoughOnTheSmallestPhone() {
        assertEquals(CalculatorContract.screens, screens.keys.toList())
        val skins = calculatorSkins()
        for (skin in skins.skins) for ((screen, sizes) in screens) for ((size, open) in sizes) {
            skins.choose(skin)
            val at = "${skin.name}, ${screen.id}, $size"
            val window = open(size.width.toInt(), size.height.toInt(), skins = skins, model = CalculatorModel().apply(open))
            val labels = window.semantics().nodes.map { it.label }
            val nameless = window.semantics().nodes.filter { AccessibilityAction.Default in it.actions && it.label.isBlank() && it.value.isNullOrBlank() }
            assertEquals(emptyList(), nameless.map { "${it.role} ${it.bounds}" }, "$at: a screen reader stops at a button without a name")
            val hasGroups = window.find { it.key == "group-Trig" }.isNotEmpty()
            for (slot in screen.slots.filterIsInstance<ActionSlot>()) {
                if (window.find { it.key == slot.id }.isEmpty()) {
                    assertTrue(slot in screen.optional || hasGroups && slot in CalculatorContract.scienceKeys.covers, "$at: $slot is missing")
                    continue
                }
                val box = window.boundsOf(slot.id)
                assertTrue(box.width >= SkinValidator.TOUCH - 1f && box.height >= SkinValidator.TOUCH - 1f, "$at: $slot $box")
                assertTrue(box.x >= 0f && box.y >= 0f && box.right <= size.width && box.bottom <= size.height, "$at: $slot $box")
                // A screen reader hears the same words whatever it looks like.
                val name = if (slot == CalculatorContract.angleUnit) "Use radians" else slot.label
                assertTrue(name in labels || slot == CalculatorContract.angleUnit && "Use degrees" in labels, "$at: $name in $labels")
            }
            assertTrue("Send feedback" in labels, at)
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

    /** The keys of the other modes, wherever a skin has them: on their own or in groups. */
    @Test
    fun everySkinDoesTheSameInEveryMode() {
        val skins = calculatorSkins()
        for (skin in skins.skins) for (wide in listOf(false, true)) {
            skins.choose(skin)
            val at = "${skin.name}, ${if (wide) "on its side" else "upright"}"
            fun open(model: CalculatorModel) = if (wide) open(800, 360, skins = skins, model = model) else open(skins = skins, model = model)

            var model = CalculatorModel().apply { scientific = true; degrees = true }
            var window = open(model)
            val groups = mapOf("Trig" to listOf("second", "hyp", "angle", "sin", "cos", "tan"), "Powers" to listOf("square", "power", "root", "cbrt", "inverse", "abs"),
                "Log" to listOf("ln", "log", "log2", "powe", "pow10", "e"), "More" to listOf("pi", "factorial", "ncr", "npr", "mod", "rand"))
            fun tap(key: String) {
                if (window.find { it.key == "keypad.$key" }.isEmpty()) {
                    window.click("group-${groups.entries.first { key in it.value }.key}")
                    window.settle()
                }
                window.click("keypad.$key")
                window.settle()
            }
            tap("sin"); window.keypad("3", "0", "brackets", "plus"); tap("root"); window.keypad("1", "6", "brackets", "equals")
            assertEquals("4.5", model.expression, at)
            for (key in groups.values.flatten()) tap(key)
            assertTrue(model.inverse && model.hyperbolic && !model.degrees, at)
            assertTrue("sinh⁻¹(" in model.expression && "mod" in model.expression, "$at: ${model.expression}")

            model = CalculatorModel().apply { converter.open = true }
            window = open(model)
            window.keypad("2", "point", "5")
            val (from, to) = model.converter.from to model.converter.to
            window.click("convert.swap")
            assertEquals(to to from, model.converter.from to model.converter.to, at)
            window.click("cat-Mass")
            window.settle()
            window.click("convert.to")
            window.settle()
            window.clickText("oz")
            window.settle()
            assertEquals("oz", model.converter.to.name, at)
            assertEquals("2500", model.converter.input, "$at: what was the result")

            model = CalculatorModel().apply { programmer.open = true }
            window = open(model)
            window.click("programmer.hex")
            window.keypad("hex.f", "hex.a", "xor", "1", "equals")
            assertEquals(0xFBL, model.programmer.value, at)
            window.click("programmer.bin")
            window.keypad("clear", "1", "not", "equals")
            // All 64 bits are to be seen.
            window.renderFrame()
            val bits = window.boundsOf("programmer.bin")
            for (text in window.find { it.text?.startsWith("1111 1111") == true }) assertTrue(text.bounds.y >= bits.y - 1f && text.bounds.bottom <= bits.bottom + 1f, "$at: ${text.bounds} in $bits")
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

    private fun manifest(rest: String = "", id: String = "test") =
        """{ "format": 1, "app": "calculator", "contract": 1, "id": "$id", "name": "${id.replaceFirstChar { it.uppercase() }}"${if (rest.isEmpty()) "" else ", $rest"} }"""

    private fun file(text: String, name: String = "mine.json") = PickedFile(name, text.length.toLong()) { text.encodeToByteArray() }

    private fun HeadlessWindow.says(words: String): Boolean = semantics().nodes.any { words in it.label.orEmpty() }

    /** From the picker to the calculator in it, and back out again. What is kept and how is tested in kpui-skin. */
    @Test
    fun aSkinFromAFileIsLookedAtAddedReplacedAndRemoved() {
        val settings = SettingsStore.inMemory()
        val skins = calculatorSkins(settings)
        val model = CalculatorModel()
        val window = open(skins = skins, model = model)
        window.keypad("7")
        var picked = emptyList<PickedFile>()
        window.answerRequests = { if (it is PickFilesRequest) PickFilesAnswer(picked) else it.fallback }
        fun tap(id: String) {
            window.click(id)
            window.settle()
        }
        tap("tools.look")
        // Closed without a choice, the page is as it was.
        tap("add-skin")
        assertTrue(window.find { it.key == "skin-default" }.isNotEmpty())

        picked = listOf(file(manifest(""""tokens": { "corners": "square" }, "author": "Ada"""")))
        tap("add-skin")
        assertTrue(window.says("How Test, by Ada looks"))
        assertTrue(skins.current.isDefault, "only looked at")
        tap("skin-add")
        assertEquals("Test", skins.current.name)
        assertEquals("7", model.expression)
        assertEquals(emptyList(), window.find { it.key == "skins" }, "the calculator is seen in it")
        window.keypad("5")
        assertEquals("75", model.expression)
        assertEquals("Test", calculatorSkins(settings).current.name)

        tap("tools.look")
        assertEquals(1, window.find { it.key.toString().startsWith("remove-") }.size, "those of the app stay")
        picked = listOf(file(manifest(""""version": 2""")))
        tap("add-skin")
        assertTrue(window.says("Version 2 takes the place of your version 1."))
        tap("skin-add")
        tap("tools.look")
        tap("remove-test")
        assertTrue(skins.current.isDefault)
        tap("snackbar-action")
        assertEquals(2, skins.current.manifest.version)
    }

    @Test
    fun aSkinWithAFaultIsNotAddedAndSaysWhy() {
        val skins = calculatorSkins()
        val model = CalculatorModel()
        val window = open(skins = skins, model = model)
        window.keypad("7")
        // As it is dragged onto the calculator from a file manager.
        fun drop(file: PickedFile) {
            window.dropFiles("display.primary", files = listOf(file))
            window.settle()
        }
        drop(file(manifest(""""styles": { "digit": { "radius": 900 } }""")))
        assertTrue(window.says("Test has a fault"))
        assertTrue(window.says("styles.digit.radius"))
        assertTrue(window.find { it.key == "skin-add" }.isEmpty())
        window.click("skin-copy")
        assertTrue("styles.digit.radius" in window.window.clipboardText.orEmpty(), window.window.clipboardText)
        window.click("skin-decline")
        window.settle()
        assertTrue(window.find { it.key == "skin-list" }.isNotEmpty())

        skins.offer(file(manifest().replace("\"calculator\"", "\"phone\"")))
        window.settle()
        assertTrue(window.says("This is no skin for this app"))
        assertTrue(window.says("this skin is for \"phone\""))
        skins.offer(file(manifest().replace("\"contract\": 1", "\"contract\": 7")))
        window.settle()
        assertTrue(window.says("This skin needs a newer version of the app"))
        // Escape goes back first, then closes, and leaves the calculation alone.
        window.window.keyDown(Keys.Escape)
        window.settle()
        assertTrue(skins.isOpen && skins.offer == null)
        window.window.keyDown(Keys.Escape)
        window.settle()
        assertFalse(skins.isOpen)
        assertEquals("7", model.expression)

        skins.offer(PickedFile("gone.json", null) { throw java.io.FileNotFoundException("ENOENT") })
        window.settle()
        assertTrue(window.says("gone.json could not be read. It is no longer there."))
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
