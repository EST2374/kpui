package dev.kpui.skin

import dev.kpui.*
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** What makes a skin unusable, and that what is left of it never is. */
class SkinValidatorTest {
    private val validator = SkinValidator(CallContract)
    private val incoming = SkinPart.Screen("incoming")

    private val slots = """{ "slot": "call.name" }, { "slot": "call.status" }, { "slot": "call.mute" }"""
    private val answers = """{ "row": [{ "slot": "call.decline", "weight": 1 }, { "slot": "call.accept", "weight": 1 }], "gap": 24 }"""

    private fun layoutFaults(root: String): List<String> {
        val check = validator.check(manifest(arranged(root)))
        assertTrue(check.errors.isNotEmpty() && check.errors.all { it.part == incoming }, check.issues.joinToString("\n"))
        assertFalse("incoming" in check.skin.manifest.screens)
        assertTrue(validator.check(check.skin).isClean)
        return check.errors.map { it.message }
    }

    @Test
    fun theAppsOwnLookAndACleanSkinAreClean() {
        assertEquals(emptyList(), validator.check(CallContract.defaultSkin).issues)
        assertEquals(emptyList(), validator.check(PAPER).issues)
        assertEquals(emptyList(), validator.check(manifest()).issues, "what a skin leaves out is the app's")
        assertEquals(emptyList(), validator.check(manifest(arranged("""{ "column": [$slots, { "space": 1 }, $answers], "pad": 24 }"""))).issues)
    }

    @Test
    fun aRefusedFileIsTheAppsOwnLook() {
        val check = validator.check("{")
        assertTrue(check.isRefused && !check.isClean)
        assertSame(CallContract.defaultSkin, check.skin)
        assertFalse(validator.check(manifest(""""version": 0""")).isRefused)
    }

    @Test
    fun aButtonNeedsRoomForAFinger() {
        assertTrue(layoutFaults("""{ "column": [$slots, { "row": [{ "slot": "call.decline", "weight": 1 }, { "space": 30 }, { "slot": "call.accept", "weight": 1 }] }] }""").any { it.startsWith("\"call.accept\" is 11 × 48, a finger needs 44 × 44") })
        assertTrue(layoutFaults("""{ "column": [$slots, { "slot": "call.decline", "weight": 0.1 }, { "space": 1 }, { "slot": "call.accept" }] }""").any { it.startsWith("\"call.decline\" is") })
    }

    @Test
    fun aButtonNeedsRoomForWhatIsOnIt() {
        assertTrue(layoutFaults("""{ "column": [$slots, { "row": [{ "slot": "call.decline", "weight": 1 }, { "space": 4 }, { "slot": "call.accept", "weight": 1 }] }] }""").any { it.startsWith("what is on \"call.decline\" is larger than its") })
    }

    @Test
    fun everySlotIsOnTheScreen() {
        val space = List(5) { """{ "column": [], "pad": 64 }""" }.joinToString()
        assertTrue(layoutFaults("""{ "column": [$space, $slots, $answers] }""").any { it.startsWith("\"call.accept\" leaves the screen") })
    }

    @Test
    fun whatMustNotBeMixedUpStaysApart() {
        assertEquals(listOf("\"call.accept\" is 4 from \"call.decline\", at least 24 is needed, on a small phone"), layoutFaults("""{ "column": [$slots, ${answers.replace("24", "4")}] }"""))
    }

    @Test
    fun aPartOfTheAppsNeedsItsRoomAndATextItsLine() {
        assertTrue(layoutFaults("""{ "column": [$slots, { "row": [{ "slot": "call.notes", "weight": 1 }, { "space": 9 }] }, $answers] }""").any { it.startsWith("\"call.notes\" is") })
        assertTrue(layoutFaults("""{ "column": [{ "slot": "call.name", "weight": 0.02 }, { "slot": "call.status" }, { "slot": "call.mute" }, { "space": 1 }, $answers] }""").any { "too small for its text" in it })
    }

    @Test
    fun textNobodyCanReadTakesColoursAndStylesBack() {
        val check = validator.check(PAPER.replace("\"text\": \"#241a12\"", "\"text\": \"#fff0dd\""))
        assertTrue(check.errors.isNotEmpty() && check.errors.all { it.part == SkinPart.Styles })
        assertTrue(check.errors.any { it.path == "styles.name" && "behind \"call.name\"" in it.message }, "on the sheet, not on the window behind it")
        assertTrue(check.skin.manifest.styles.isEmpty() && check.skin.manifest.tokens.light.isEmpty())
        assertTrue("incoming" in check.skin.manifest.screens, "the arrangement is as good as it was")
        assertTrue(validator.check(check.skin).isClean)
        // In a mode the designer may not have looked at, and only there.
        val dark = validator.check(manifest(""""styles": { "name": { "text": "#202020" } }"""))
        assertEquals(listOf("styles.name"), dark.errors.map { it.path })
        assertTrue("in dark mode" in dark.errors.single().message)
        // Large text needs less.
        assertTrue(validator.check(manifest(""""tokens": { "colors": { "light": { "window": "#ffffff", "grey": "#8a8a8a" } } }, "styles": { "name": { "text": "grey" } }""")).isClean)
        assertFalse(validator.check(manifest(""""tokens": { "colors": { "light": { "window": "#ffffff", "grey": "#8a8a8a" } } }, "styles": { "status": { "text": "grey" } }""")).isClean)
        assertEquals(21f, contrast(Color.Black, Color.White), 0.01f)
    }

    @Test
    fun aWindowColourAloneIsEnough() {
        // What goes with it is worked out, whatever it is.
        for (color in listOf("#ffffff", "#000000", "#808080", "#ff0000", "#00ff00", "#0000ff", "#ffe000", "#123456", "#777777", "#f4c2c2")) {
            val check = validator.check(manifest(""""tokens": { "colors": { "light": { "window": "$color" } } }"""))
            assertNull(check.errors.firstOrNull { it.path == "tokens.colors" && "text on" in it.message }, "$color: ${check.errors}")
        }
    }

    @Test
    fun aSignTooLargeInTheAppsOwnArrangementIsTheStylesFault() {
        val check = validator.check(manifest(""""styles": { "answer": { "size": 60 } }"""))
        assertTrue(check.errors.isNotEmpty() && check.errors.all { it.part == SkinPart.Styles }, check.issues.joinToString("\n"))
        assertTrue(check.skin.manifest.styles.isEmpty())
    }

    @Test
    fun noTextMakesItThrowAndWhatIsLeftIsAlwaysClean() {
        val random = Random(7)
        val pieces = listOf("\"", "{", "}", "[", "]", ":", ",", "0", "-1", "1e9", "null", "true", "\"none\"", "\"call.accept\"", "\"column\"", "\"wide\"", "#", "\\", "\u0000", "999", "\"window\"", "0.01")
        var usable = 0
        repeat(400) {
            val text = StringBuilder(if (it % 2 == 0) PAPER else CallContract.defaultSkin.manifest.copy(id = "own").write())
            repeat(1 + random.nextInt(3)) {
                val at = random.nextInt(text.length)
                when (random.nextInt(3)) {
                    0 -> text.deleteRange(at, minOf(text.length, at + 1 + random.nextInt(12)))
                    1 -> text.insert(at, pieces[random.nextInt(pieces.size)])
                    else -> {
                        // A whole number or name for another one, which keeps the JSON whole.
                        val values = Regex("""(?<=: )("[^"]*"|[0-9.]+)""").findAll(text).toList()
                        val from = values[random.nextInt(values.size)]
                        val to = if (random.nextBoolean()) pieces[random.nextInt(pieces.size)] else values[random.nextInt(values.size)].value
                        text.deleteRange(from.range.first, from.range.last + 1).insert(from.range.first, to)
                    }
                }
            }
            val check = validator.check(text.toString())
            if (check.isRefused) return@repeat
            usable++
            assertEquals(emptyList(), validator.check(check.skin).errors, text.toString())
        }
        assertTrue(usable > 50, "$usable")
    }

    @Test
    fun manyFaultsOfAKindAreCounted() {
        val check = validator.check(manifest(arranged("""{ "column": [{ "grid": [["call.name", "call.status", "call.mute", "call.decline", "call.accept", "call.notes"]], "weight": 0.01 }, { "space": 9 }] }""")))
        assertTrue(check.errors.size <= 6)
        assertTrue(check.errors.last().message.startsWith("and ") )
        assertNotNull(check.skin)
    }
}
