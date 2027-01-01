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
import dev.kpui.examples.apps.skin.*
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The calculator's skins (docs/SKINS.md): what a manifest may say, what falls back, and switching. */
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

    private fun manifest(rest: String = "", head: String = """"format": 1, "app": "calculator", "contract": 1, "id": "test", "name": "Test"""") =
        "{ $head${if (rest.isEmpty()) "" else ", $rest"} }"

    private fun paths(check: SkinCheck) = check.errors.map { it.path }

    /** The app's own keys as a manifest writes them, each row changed by [change]. */
    private fun grid(change: (List<String>) -> List<String?> = { it }): String {
        val own = CalculatorContract.layout
        val rows = (1..own.rows).map { row -> own.grid.filter { it.row == row }.sortedBy { it.column }.map { it.slot } }
        return """"layout": { "grid": [${rows.joinToString { row -> change(row).joinToString(prefix = "[", postfix = "]") { if (it == null) "null" else "\"$it\"" } }}] }"""
    }

    private fun open(width: Int = 390, height: Int = 800, mode: ThemeMode = ThemeMode.Light, skins: SkinChoice = calculatorSkins(), model: CalculatorModel = CalculatorModel()): HeadlessWindow {
        host?.dispose()
        val window = HeadlessWindow(width, height, clock = VirtualClock()) { CalculatorView(model, calculatorThemes(mode), NumberSymbols.English, skins) }
        host = window
        window.renderFrame()
        return window
    }

    @Test
    fun theSkinsThatComeWithTheAppAndItsOwnLookAreClean() {
        for (text in calculatorManifests) assertEquals(emptyList(), validator.check(text).issues)
        assertEquals(4, calculatorSkins().skins.size)
        assertEquals(emptyList(), validator.check(calculatorSkins().skins.first()).issues)
        // What a skin leaves out is the app's.
        assertTrue(validator.check(manifest()).isClean)
    }

    /** What docs/SKINS.md shows a designer works as it is there. */
    @Test
    fun theManifestOfTheDocumentIsClean() {
        val document = java.io.File("../../docs/SKINS.md").readText()
        val check = validator.check(document.substringAfter("```json").substringBefore("```"))
        assertEquals(emptyList(), check.issues)
        assertEquals(6, check.skin!!.layout!!.rows)
        for (name in CalculatorContract.roles.map { it.id } + CalculatorContract.icons + ColorToken.entries.map { it.key }) {
            assertTrue("`$name`" in document, "the document says nothing of $name")
        }
    }

    @Test
    fun whatIsNoSkinForThisAppIsRefused() {
        for (text in listOf("", "{", "[]", "3", "\u0000", "{".repeat(100_000), manifest() + "x", " ".repeat(70_000))) {
            val check = validator.check(text)
            assertNull(check.skin)
            assertTrue(check.errors.isNotEmpty())
        }
        fun head(format: String = "1", app: String = "calculator", contract: String = "1", id: String = "test", name: String = "Test") =
            manifest(head = """"format": $format, "app": "$app", "contract": $contract, "id": "$id", "name": "$name"""")
        assertEquals(listOf("format"), paths(validator.check(head(format = "2"))))
        assertEquals(listOf("app"), paths(validator.check(head(app = "phone"))))
        assertEquals(listOf("contract"), paths(validator.check(head(contract = "2"))))
        assertEquals(listOf("id"), paths(validator.check(head(id = "../x"))))
        assertEquals(listOf("id"), paths(validator.check(head(id = "default"))), "nobody takes the app's own look's place")
        assertEquals(listOf("name"), paths(validator.check(head(name = " "))))
    }

    @Test
    fun aValueOfTheWrongTypeFallsBackAlone() {
        val check = validator.check(
            manifest(
                """"shape": { "corners": "wavy", "radius": 900, "gap": 6 }, "colors": { "light": { "accent": "red", "danger": "#d05050" } },
                   "roles": { "digit": { "size": "big", "radius": 4 }, "wheel": {} }, "icons": { "tools.history": "zzz", "tools.exit": "M0 0" }, "colour": 1, "version": 0""",
            ),
        )
        assertEquals(
            setOf("version", "shape.corners", "shape.radius", "colors.light.accent", "roles.digit.size", "roles.wheel", "icons.tools.history", "icons.tools.exit"),
            paths(check).toSet(),
        )
        assertEquals(listOf("colour"), check.issues.filter { !it.isError }.map { it.path }, "a slip of the pen is noted")
        val skin = assertNotNull(check.skin)
        assertEquals(1, skin.version)
        assertEquals(6f, skin.gap)
        assertEquals(mapOf(ColorToken.Danger to rgb(0xD05050)), skin.light)
        assertEquals(RoleStyle(radius = 4f), skin.roles["digit"])
        assertTrue(skin.icons.isEmpty())
    }

    @Test
    fun anIconStaysInItsButton() {
        fun icon(data: String) = validator.check(manifest(""""icons": { "tools.backspace": "$data" }""")).skin!!.icons["tools.backspace"]
        assertEquals("M4 4h16v16z", icon("M4 4h16v16z"))
        for (bad in listOf("", "M4 4", "zzz", "M4", "M-900 -900h2000v2000h-2000z", "M4 4L1e30 4", "<svg/>")) assertNull(icon(bad), bad)
    }

    @Test
    fun aLayoutNeedsEveryKeyOnceAndWhole() {
        fun wrong(change: (List<String>) -> List<String?>): SkinCheck = validator.check(manifest(""""shape": { "radius": 9 }, """ + grid(change)))
        assertTrue(wrong { it }.isClean)
        val missing = wrong { row -> row.map { slot -> slot.takeIf { it != "keypad.equals" } } }
        assertTrue("\"keypad.equals\" (Equals) is missing" in missing.errors.single().message)
        assertNull(missing.skin!!.layout, "the app's own keys are there instead")
        assertEquals(9f, missing.skin!!.radius, "the rest of the skin stays")
        // Unknown, in two places, rows of different lengths.
        assertTrue(wrong { row -> row.map { if (it == "keypad.percent") "keypad.launch" else it } }.errors.any { "no slot \"keypad.launch\"" in it.message })
        assertTrue(wrong { row -> row.map { if (it == "keypad.percent") "keypad.digit.1" else it } }.errors.any { "no rectangle" in it.message })
        assertTrue(wrong { row -> if ("keypad.clear" in row) row + null else row }.errors.any { "different lengths" in it.message })
        // A region left out would take the tools away.
        assertEquals(listOf("layout.regions"), paths(validator.check(manifest(""""layout": { "regions": ["display", "keypad"] }"""))))
        // An empty grid is no way around it.
        assertTrue(validator.check(manifest(""""layout": { "grid": [] }""")).errors.isNotEmpty())
    }

    @Test
    fun textNobodyCanReadTakesAllColoursBack() {
        val check = validator.check(manifest(""""colors": { "light": { "text": "#dddddd", "accent": "#7030a0" } }, "shape": { "gap": 5 }"""))
        assertTrue(check.errors.all { it.path == "colors.light" })
        assertTrue(check.errors.any { it.message.startsWith("text on the window in light mode: contrast 1.") })
        assertTrue(check.skin!!.light.isEmpty())
        assertEquals(5f, check.skin!!.gap)
        // One role alone, in a mode the designer may not have looked at.
        val role = validator.check(manifest(""""roles": { "operator": { "fill": "accent" } }"""))
        assertTrue(role.errors.any { "the text of operator in dark mode: contrast 1.0" in it.message })
        assertNull(role.skin!!.roles["operator"]!!.fill)
        // The result is written on the display's panel, whatever the page behind it is.
        val panel = validator.check(manifest(""""roles": { "display": { "fill": "#b9c2a8", "text": "#1d2118" } }"""))
        assertTrue(panel.errors.any { "the text of preview in light mode" in it.message })
        val ground = validator.check(manifest(""""roles": { "preview": { "fill": "#ffffff" } }"""))
        assertEquals(listOf("roles.preview.fill"), paths(ground))
        assertEquals(21f, contrast(Color.Black, Color.White), 0.01f)
    }

    @Test
    fun keysTooSmallForAFingerFallBack() {
        val eight = (0 until 8).joinToString { row ->
            (0 until 8).joinToString(prefix = "[", postfix = "]") { column -> CalculatorContract.slots.getOrNull(row * 8 + column)?.let { "\"${it.id}\"" } ?: "null" }
        }
        val check = validator.check(manifest(""""layout": { "grid": [$eight] }"""))
        assertTrue("small phone" in check.errors.single().message)
        assertNull(check.skin!!.layout)
        // A sign wider than its key takes the size back, not the arrangement.
        val wide = validator.check(manifest(""""roles": { "digit": { "size": 40 } }, "shape": { "gap": 16 }, """ + grid()))
        assertEquals(listOf("roles.digit.size"), paths(wide))
        assertNotNull(wide.skin!!.layout)
    }

    /** What the validator works out is what is drawn: on the smallest phone every key of every skin can be hit. */
    @Test
    fun everyKeyIsThereAndLargeEnoughOnTheSmallestPhone() {
        val skins = calculatorSkins()
        for (skin in skins.skins) {
            skins.choose(skin)
            // 360 × 640 less its bars.
            val window = open(360, 640 - 72, skins = skins)
            val keys = window.find { it.key.toString().startsWith("key-") }
            assertEquals(CalculatorContract.slots.size, keys.size, skin.name)
            for (key in keys) {
                assertTrue(key.bounds.width >= SkinValidator.TOUCH && key.bounds.height >= SkinValidator.TOUCH, "${skin.name}: ${key.key} ${key.bounds}")
            }
            // A screen reader hears the same words whatever it looks like.
            val labels = window.semantics().nodes.map { it.label }
            for (slot in CalculatorContract.slots) assertTrue(slot.label in labels, "${skin.name}: ${slot.label}")
        }
    }

    @Test
    fun everySkinCalculatesTheSame() {
        val skins = calculatorSkins()
        for (skin in skins.skins) {
            skins.choose(skin)
            val model = CalculatorModel()
            val window = open(skins = skins, model = model)
            for (key in listOf("1", "2", "point", "5", "times", "brackets", "3", "plus", "4", "brackets", "minus", "6", "percent")) window.click("key-$key")
            assertEquals("12.5×(3+4)−6%", model.expression, skin.name)
            for (key in listOf("clear", "7", "8", "9", "0", "divide", "2", "sign", "equals")) window.click("key-$key")
            assertEquals("−3945", model.expression, skin.name)
        }
    }

    /** The switch in the middle of a calculation, by the user's own taps. */
    @Test
    fun switchingTheSkinKeepsWhatIsBeingDone() {
        val settings = SettingsStore.inMemory()
        val skins = calculatorSkins(settings)
        val model = CalculatorModel()
        val window = open(skins = skins, model = model)
        for (key in listOf("8", "plus", "1", "equals", "clear", "1", "2", "times", "3")) window.click("key-$key")
        model.placeCaret(1)
        window.click("scientific")
        window.settle()
        val before = window.boundsOf("key-equals")

        window.click("skin")
        window.settle()
        window.click("skin-dev.kpui.pocket")
        window.settle()
        assertEquals("Pocket", skins.current.name)
        assertNotEquals(before, window.boundsOf("key-equals"), "the arrangement is another")
        assertEquals("12×3", model.expression)
        assertEquals(1, model.caret)
        assertEquals("36", model.preview)
        assertTrue(model.scientific)
        assertEquals(listOf("9"), model.history.map { it.result })
        window.window.keyDown(Keys.Escape)
        window.settle()
        // And it goes on where it was: at the caret, with keys and keyboard.
        window.click("key-5")
        window.window.keyDown("0")
        assertEquals("1502×3", model.expression)

        // The next start finds the choice; a skin that is gone is the app's own look.
        assertEquals("Pocket", calculatorSkins(settings).current.name)
        settings["skin"] = "somebody.elses"
        assertTrue(skins.current.isDefault)
    }

    @Test
    fun aManifestIsFollowedWhileItIsWritten() {
        val skins = calculatorSkins()
        val model = CalculatorModel()
        val window = open(skins = skins, model = model)
        window.click("key-7")
        var file: String? = manifest(""""shape": { "gap": 4 }""")
        val told = ArrayList<SkinCheck>()
        skins.follow({ file }, told::add)
        window.advance(1000)
        assertEquals(4f, skins.current.gap)
        assertEquals(1, told.size, "told once per text")
        // Half a file, as an editor writes it, leaves the last good one.
        file = file!!.dropLast(9)
        window.advance(1000)
        assertEquals(4f, skins.current.gap)
        assertNull(told.last().skin)
        file = manifest(""""shape": { "gap": 12 }""")
        window.advance(1000)
        assertEquals(12f, skins.current.gap)
        assertEquals("7", model.expression)
        // Choosing one ends it.
        skins.choose(skins.skins.first())
        assertTrue(skins.current.isDefault)
        skins.release()
    }

    private fun file(text: String, name: String = "mine.json", size: Long? = null) = PickedFile(name, size) { text.encodeToByteArray() }

    /** The way a user goes: the button, the file, a look at it, yes. */
    @Test
    fun aSkinFromAFileIsLookedAtAddedAndKept() {
        val settings = SettingsStore.inMemory()
        val skins = calculatorSkins(settings)
        val model = CalculatorModel()
        val window = open(skins = skins, model = model)
        window.click("key-7")
        var picked = emptyList<PickedFile>()
        window.answerRequests = { if (it is PickFilesRequest) PickFilesAnswer(picked) else it.fallback }
        window.click("skin")
        window.settle()
        // Closed without a choice, the page is as it was.
        window.click("add-skin")
        window.settle()
        assertNull(skins.offer)

        picked = listOf(file("\uFEFF" + manifest(""""shape": { "gap": 4 }, "author": "Ada", "later": 1""")))
        window.click("add-skin")
        window.settle()
        val labels = window.semantics().nodes.map { it.label }
        assertTrue("How Test, by Ada looks" in labels, labels.toString())
        assertTrue(skins.current.isDefault, "only looked at")
        window.click("skin-add")
        window.settle()
        assertEquals("Test", skins.current.name)
        assertEquals(4f, skins.current.gap)
        assertEquals("7", model.expression)
        assertFalse(skins.open, "the calculator is seen in it")
        window.click("skin")
        window.settle()
        assertTrue(window.find { it.key == "remove-test" }.isNotEmpty())
        assertEquals(1, window.find { it.key.toString().startsWith("remove-") }.size, "those of the app stay")

        // The next start has it, and another window of this one.
        val next = calculatorSkins(settings)
        assertEquals("Test", next.current.name)
        assertEquals(listOf("Test"), next.own.map { it.name })
        assertTrue("later" in settings.lines("skin-files").single(), "what a newer app knows is not lost")
        next.release()
    }

    @Test
    fun aSkinWithAFaultIsNotAddedAndSaysWhy() {
        val skins = calculatorSkins()
        val window = open(skins = skins)
        fun offer(file: PickedFile) {
            skins.offer(file)
            window.settle()
        }
        offer(file(manifest(""""shape": { "radius": 900 }""")))
        assertTrue(window.says("Test has a fault"))
        assertTrue(window.says("shape.radius"))
        skins.add()
        assertTrue(skins.own.isEmpty(), "not by another way either")
        window.click("skin-copy")
        assertTrue("error at shape.radius" in window.window.clipboardText.orEmpty())
        window.click("skin-decline")
        window.settle()
        assertNull(skins.offer)
        assertTrue(skins.open)

        offer(file("no skin at all", "shopping.txt"))
        assertTrue(window.says("This is no skin for this app"))
        offer(file(manifest().replace("\"contract\": 1", "\"contract\": 7")))
        assertTrue(window.says("This skin needs a newer version of the app"))
        // Escape goes back first, then closes, and leaves the calculation alone.
        window.window.keyDown(Keys.Escape)
        window.settle()
        assertNull(skins.offer)
        window.window.keyDown(Keys.Escape)
        window.settle()
        assertFalse(skins.open)

        // A film is not read at all; one that hides its size is not taken either.
        offer(PickedFile("film.mp4", 4_000_000_000L) { error("read") })
        assertEquals("film.mp4 is too large for a skin.", skins.problem)
        offer(file(" ".repeat(300_000)))
        assertEquals("mine.json is too large for a skin.", skins.problem)
        offer(PickedFile("gone.json", null) { throw java.io.FileNotFoundException("ENOENT") })
        assertEquals("gone.json could not be read. It is no longer there. It may have been moved or deleted.", skins.problem)
        // Nobody brings another Pocket in the place of the app's.
        offer(file(calculatorManifests[1]))
        assertTrue("comes with the app" in skins.problem.orEmpty())
        assertNull(skins.offer)
        assertTrue(window.says(skins.problem!!))
    }

    private fun HeadlessWindow.says(words: String): Boolean = semantics().nodes.any { words in it.label.orEmpty() }

    @Test
    fun anOwnSkinIsReplacedByItsNextVersionAndRemoved() {
        val settings = SettingsStore.inMemory()
        val skins = calculatorSkins(settings)
        val window = open(skins = skins)
        fun add(rest: String, id: String = "test") {
            skins.offer(file(manifest(rest).replace("\"id\": \"test\"", "\"id\": \"$id\"")))
            window.settle()
            window.click("skin-add")
            window.settle()
        }
        add(""""version": 1""")
        add(""""version": 1""", "other")
        skins.offer(file(manifest(""""version": 2, "shape": { "gap": 6 }""")))
        window.settle()
        assertTrue(window.says("Version 2 takes the place of your version 1."))
        window.click("skin-add")
        window.settle()
        assertEquals(listOf("test", "other"), skins.own.map { it.id }, "in its old place")
        assertEquals(6f, skins.current.gap)

        window.click("skin")
        window.settle()
        window.click("remove-test")
        window.settle()
        assertEquals(listOf("other"), skins.own.map { it.id })
        assertTrue(skins.current.isDefault)
        window.click("snackbar-action")
        window.settle()
        assertEquals(listOf("test", "other"), skins.own.map { it.id })
        assertEquals("test", skins.current.id)
        assertNull(skins.removed)
        // One that does not apply takes nothing else with it, and the offer to undo ends with the page.
        window.click("remove-other")
        assertEquals("test", skins.current.id)
        skins.close()
        assertNull(skins.removed)
        // Those that come with the app stay.
        skins.remove(skins.skins[1])
        assertEquals(5, skins.skins.size)

        // There is an end to them.
        repeat(30) {
            skins.offer(file(manifest().replace("\"test\"", "\"n$it\"")))
            window.settle()
            skins.add()
        }
        assertEquals(24, skins.own.size)
        assertTrue("room for 24" in skins.problem.orEmpty())
        // Something broken in the settings is no skin, and no crash.
        settings.setLines("skin-files", listOf("{", "[]", manifest()))
        assertEquals(listOf("test"), skins.own.map { it.id })
    }

    /** What is dragged onto the calculator is looked at, as on the page. */
    @Test
    fun aSkinIsDroppedOntoTheCalculator() {
        val skins = calculatorSkins()
        val window = open(skins = skins)
        window.dropFiles("display", files = listOf(file(manifest())))
        window.settle()
        assertEquals("test", skins.offer?.check?.skin?.id)
        assertTrue(skins.open)
    }

    @Test
    fun theAppsOwnLookFollowsTheUsersAndASkinBringsItsOwn() {
        val skins = calculatorSkins()
        val app = calculatorThemes(ThemeMode.Light)
        val themes = SkinThemes(skins, app)
        assertSame(app.current, themes.current)
        AppLook.choose(AppColor.ofHue(300f))
        assertSame(app.current, themes.current)
        skins.choose(skins.skins.first { it.name == "Numpad" })
        val numpad = themes.current
        assertEquals(rgb(0x4338CA), numpad.palette.accent)
        assertSame(numpad, themes.current, "asked for by every component of a frame")
        app.mode = ThemeMode.Dark
        assertEquals(rgb(0xA5B4FC), themes.current.palette.accent)
        // One set of colours holds in both modes, and the status bar's signs go by what is seen.
        skins.choose(skins.skins.first { it.name == "Pocket" })
        app.mode = ThemeMode.Light
        assertTrue(themes.current.isDark)
        assertFalse(app.current.isDark)
    }
}
