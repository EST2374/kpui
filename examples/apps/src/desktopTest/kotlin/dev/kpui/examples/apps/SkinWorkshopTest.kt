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
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Making a skin of one's own (docs/SKINS.md, SK10): the controls, the text under them, and what comes out. */
class SkinWorkshopTest {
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

    private fun open(skins: SkinChoice, width: Int = 390, height: Int = 800, model: CalculatorModel = CalculatorModel()): HeadlessWindow {
        host?.dispose()
        val window = HeadlessWindow(width, height, clock = VirtualClock()) { CalculatorView(model, calculatorThemes(ThemeMode.Light), NumberSymbols.English, skins) }
        host = window
        window.renderFrame()
        return window
    }

    private fun HeadlessWindow.says(words: String): Boolean = semantics().nodes.any { words in it.label.orEmpty() }

    private fun HeadlessWindow.tap(key: String) {
        click(key)
        settle()
    }

    @Test
    fun aSkinWrittenAsAManifestIsTheSameSkin() {
        for (text in calculatorManifests) {
            val skin = validator.check(text).skin!!
            val written = readableJson(CalculatorContract.manifestOf(skin))
            val again = validator.check(written)
            assertEquals(emptyList(), again.issues)
            assertEquals(skin, again.skin)
        }
        // As somebody would write it: short objects and the rows of the grid on a line each.
        val pocket = readableJson(CalculatorContract.manifestOf(validator.check(calculatorManifests[1]).skin!!))
        assertTrue("\"shape\": { \"corners\": \"round\", \"radius\": 28, \"gap\": 8 }" in pocket, pocket)
        assertTrue("\n      [\"keypad.digit.0\", \"keypad.digit.0\", \"keypad.point\", \"keypad.plus\"],\n" in pocket, pocket)
        assertTrue("\"share\": 2.1" in pocket, pocket)
    }

    /** A user's way: another colour, other corners, a name, keep it. */
    @Test
    fun aLookOfOnesOwnIsMadeKeptAndChangedAgain() {
        val settings = SettingsStore.inMemory()
        val skins = calculatorSkins(settings)
        val model = CalculatorModel()
        val window = open(skins, model = model)
        window.click("key-7")
        window.tap("skin")
        window.tap("adjust-skin")
        val shop = assertNotNull(skins.workshop)
        assertTrue(shop.check.isClean, "${shop.check.issues}")
        assertFalse(shop.isChanged)
        window.tap("color-accent")
        val before = shop.draft.light.getValue(ColorToken.Accent)
        window.click("color-accent-hue")
        window.settle()
        val accent = shop.draft.light.getValue(ColorToken.Accent)
        assertNotEquals(before, accent)
        assertTrue(abs(accent.hsl().first - 180f) < 3f, "the middle of the hues, not ${accent.hsl()}")
        assertNotEquals(accent, shop.draft.dark.getValue(ColorToken.Accent), "the dark ones are another set")
        window.tap("workshop-Shape")
        window.tap("corners-Leaf")
        window.window.let { shop.set("name", value = "Lagoon") }
        shop.makeReadable()
        window.settle()
        assertTrue(shop.check.isClean, "${shop.check.issues}")
        window.tap("workshop-save")

        assertNull(skins.workshop)
        assertEquals("7", model.expression, "what was typed is still there")
        val made = skins.current
        assertEquals("Lagoon", made.name)
        assertEquals(CornerStyle.Leaf, made.corners)
        assertTrue(Regex("kpui\\.[a-z0-9]{6}").matches(made.id), made.id)
        assertEquals(listOf(made), calculatorSkins(settings).own)

        // It is the user's: changed itself, as its next version.
        skins.adjust()
        skins.workshop!!.set("shape", "gap", value = 5)
        assertTrue(skins.workshop!!.save())
        assertEquals(listOf(made.id to 2), skins.own.map { it.id to it.version })
        assertEquals(5f, skins.current.gap)

        // Another one's is copied, so that its next version does not take the changes away.
        skins.choose(skins.skins.first { it.name == "Pocket" })
        skins.adjust()
        assertEquals("My Pocket", skins.workshop!!.draft.name)
        assertEquals(6, skins.workshop!!.draft.layout!!.rows)
        assertFalse(skins.workshop!!.hasBothModes)
        assertTrue(skins.workshop!!.save())
        assertEquals(2, skins.own.size)
        assertEquals("", skins.current.author)
    }

    @Test
    fun aSkinFromAFileIsCopiedToo() {
        val skins = calculatorSkins()
        val window = open(skins)
        skins.offer(PickedFile("a.json", null) { """{ "format": 1, "app": "calculator", "contract": 1, "id": "ada.sea", "name": "Sea", "later": { "x": 1.5 } }""".encodeToByteArray() })
        window.settle()
        skins.add()
        skins.adjust()
        assertTrue(skins.workshop!!.draft.id.startsWith("sea."))
        assertTrue("\"later\": { \"x\": 1.5 }" in skins.workshop!!.manifest, "what this app does not know is no loss")
        skins.leaveWorkshop()
        assertEquals(listOf("ada.sea"), skins.own.map { it.id })
    }

    @Test
    fun whatTheUserPickedForAllAppsIsWhereItStarts() {
        AppLook.choose(AppColor.named.first { it.first == "Orange" }.second)
        AppLook.choose(AppShape.entries.first { it.corners == CornerStyle.Square })
        val skins = calculatorSkins()
        skins.adjust()
        assertEquals(calculatorThemes(ThemeMode.Light).current.palette.accent, skins.workshop!!.draft.light[ColorToken.Accent])
        assertEquals(CornerStyle.Square, skins.workshop!!.draft.corners)
        skins.leaveWorkshop()
    }

    @Test
    fun anUnreadableSkinIsShownAsItIsAndMadeReadable() {
        val skins = calculatorSkins()
        val window = open(skins, 1200, 800)
        skins.adjust()
        window.settle()
        val shop = skins.workshop!!
        shop.set(ColorToken.Window, rgb(0x14456B))
        shop.set(ColorToken.Surface, rgb(0x1D5A8A))
        window.settle()
        assertFalse(shop.check.isClean)
        assertEquals(rgb(0x14456B), shop.preview.current.light[ColorToken.Window], "the picture does not jump back")
        assertFalse(shop.save(), "but nobody keeps it so")
        assertNotNull(skins.workshop)
        window.tap("workshop-readable")
        assertTrue(shop.check.isClean, "${shop.check.issues}")
        assertEquals(rgb(0x14456B), shop.draft.light[ColorToken.Window], "the page stays what was picked")
        assertEquals(skins.skins.first().light, emptyMap())
        // What could be read before is not touched.
        for ((token, color) in CalculatorContract.dark.palette.let { palette -> ColorToken.entries.associateWith { it.of(palette) } }) {
            assertEquals(color, shop.draft.dark[token], "$token in dark mode")
        }

        // A role of its own ground, in both modes.
        shop.set("roles", "operator", "fill", value = "accent")
        shop.set("roles", "display", "fill", value = "#b9c2a8")
        shop.set("roles", "display", "text", value = "#a0a890")
        assertFalse(shop.check.isClean)
        shop.makeReadable()
        assertTrue(shop.check.isClean, "${shop.check.issues}")
        assertEquals("#b9c2a8", shop.draft.roles["display"]!!.fill!!.written())
    }

    /** Every pair of page and accent a user can come up with ends in something that can be read, or is told. */
    @Test
    fun almostEveryColourCanBeMadeReadable() {
        val base = validator.check(readableJson(CalculatorContract.manifestOf(calculatorSkins().apply { adjust() }.workshop!!.draft))).skin!!
        var tried = 0
        for (hue in 0 until 360 step 40) for (light in listOf(0.05f, 0.2f, 0.35f, 0.5f, 0.65f, 0.8f, 0.97f)) {
            val page = hsla(hue.toFloat(), 0.6f, light)
            val skin = base.copy(light = base.light + mapOf(ColorToken.Window to page, ColorToken.Surface to page.lighten(0.08f), ColorToken.Accent to hsla(hue + 150f, 0.8f, 0.5f)), dark = emptyMap())
            val check = validator.check(CalculatorContract.readable(skin))
            assertTrue(check.isClean, "$page: ${check.issues}")
            tried++
        }
        assertEquals(63, tried)
    }

    /** A designer's way: the text beside the calculator. */
    @Test
    fun theTextAndTheControlsAreOneSkin() {
        val skins = calculatorSkins()
        val window = open(skins, 1200, 800)
        skins.choose(skins.skins.first { it.name == "Paper" })
        skins.adjust()
        window.settle()
        val shop = skins.workshop!!
        // The calculator beside it is a real one, upright, without a way out of the page.
        val key = window.boundsOf("key-7")
        assertTrue(key.x > 380f && key.width in 60f..90f, "$key")
        assertEquals(emptyList(), window.find { it.key == "skin" || it.key == "feedback" })
        window.tap("key-equals")
        assertTrue(window.says("187.5"))

        window.tap("workshop-Text")
        window.tap("workshop-manifest")
        shop.write(shop.manifest.replace("\"gap\": 6", "\"gap\": 600"))
        window.settle()
        assertTrue(window.says("shape.gap"))
        assertTrue(window.find { it.key == "workshop-save" }.isNotEmpty())
        window.tap("workshop-save")
        assertNotNull(skins.workshop, "a faulty one cannot be kept")
        // No JSON for a moment: the calculator keeps the last look, the controls wait.
        val good = shop.manifest.replace("\"gap\": 600", "\"gap\": 3")
        shop.write(good.dropLast(8))
        window.settle()
        assertFalse(shop.canEdit)
        assertEquals("My Paper", shop.draft.name)
        window.tap("workshop-Shape")
        assertTrue(window.says("no JSON at the moment"))
        shop.write(good)
        window.settle()
        window.tap("layout-Numpad")
        assertEquals(5, shop.draft.layout!!.columns)
        assertTrue("\"keypad.clear\"" in shop.manifest)
        window.tap("layout-kpui")
        assertEquals(4, shop.draft.layout?.columns ?: 4)
        shop.set("name", value = "")
        window.settle()
        assertTrue(shop.canEdit, "the field without a word in it can still be written in")
        assertFalse(shop.check.isClean)
        shop.set("name", value = "Pulp")

        // The ids of others are not for the taking.
        shop.set("id", value = "dev.kpui.paper")
        assertFalse(shop.save())
        assertTrue("comes with the app" in shop.problem!!)
    }

    @Test
    fun aSkinIsSharedAsAFileThatSomebodyElseCanAdd() {
        val skins = calculatorSkins()
        val window = open(skins)
        window.answerRequests = null
        skins.adjust()
        skins.workshop!!.set("name", value = "Äpfel & Birnen")
        window.settle()
        window.tap("workshop-share")
        val request = window.openRequests.single() as ShareFilesRequest
        window.answer(request, Unit)
        assertEquals("pfel-birnen.json", request.files.single().name)
        val other = calculatorSkins()
        val bytes = kotlinx.coroutines.runBlocking { request.files.single().read() }
        skins.leaveWorkshop()
        host = null
        window.dispose()
        val there = open(other)
        other.offer(PickedFile("pfel-birnen.json", bytes.size.toLong()) { bytes })
        there.settle()
        assertTrue(other.offer!!.check.isClean)
        assertTrue(there.says("Äpfel & Birnen"))
    }

    @Test
    fun leavingAsksOnlyWhenSomethingWasChanged() {
        val skins = calculatorSkins()
        val window = open(skins)
        skins.adjust()
        window.settle()
        window.tap("back")
        assertNull(skins.workshop)
        skins.adjust()
        window.settle()
        skins.workshop!!.set("shape", "gap", value = 4)
        window.settle()
        window.window.keyDown(Keys.Escape)
        window.settle()
        assertTrue(window.says("Discard your changes?"))
        assertNotNull(skins.workshop)
        window.tap("confirm-action")
        assertNull(skins.workshop)
        assertTrue(skins.own.isEmpty())
    }

    @Test
    fun aColourIsTheSameAfterItsHueStrengthAndLightness() {
        for (hex in listOf(0x000000, 0xFFFFFF, 0x808080, 0xFF0000, 0x00FF00, 0x0000FF, 0x14456B, 0xF2C230, 0xB9C2A8)) {
            val (hue, strength, light) = rgb(hex).hsl()
            val back = hsla(hue, strength, light)
            assertTrue(abs(back.red - rgb(hex).red) <= 1 && abs(back.green - rgb(hex).green) <= 1 && abs(back.blue - rgb(hex).blue) <= 1, "${rgb(hex)} became $back")
        }
    }
}
