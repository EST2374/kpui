package dev.kpui.skin

import dev.kpui.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a manifest may say, where the reader puts its finger, and that writing loses nothing. */
class SkinReaderTest {
    private val issues = ArrayList<SkinIssue>()

    private fun read(text: String): SkinManifest? {
        issues.clear()
        return SkinReader(CallContract, CallContract.defaultSkin.manifest, issues).read(text)
    }

    private fun errors() = issues.filter { it.isError }.map { it.path }

    @Test
    fun whatIsWrittenReadsAsTheSameSkin() {
        for (text in listOf(PAPER, CallContract.defaultSkin.manifest.copy(id = "own").write(), manifest(
            """"author": "Ä \"B\" \\ C", "version": 7,
               "tokens": { "colors": { "light": { "ink": "#010203" }, "dark": { "ink": "#fefdfc", "window": "#000000" } }, "sizes": { "a": 0.5, "b": 12 },
                 "icons": { "call.mute": "M4 4h16v16z" }, "corners": "leaf", "font": "serif" },
               "styles": { "answer": { "fill": "none", "text": "ink", "size": "b", "weight": "semibold", "font": "sans", "radius": 7.5, "corners": "pill", "border": "accent", "align": "end" } },
               "screens": { "incoming": [
                 { "when": "wide", "root": { "grid": [["call.name", "call.name", null], ["call.status", "call.mute", "call.accept"], ["call.status", null, "call.decline"]], "gap": "b", "pad": [1, 2, 3, "b"], "weight": 2 } },
                 { "root": { "row": [{ "space": 1.5 }, { "column": [{ "slot": "call.name" }, { "slot": "call.status", "weight": 3 }] }, { "slot": "call.mute" }, { "slot": "call.accept" }, { "slot": "call.decline" }] } } ] }""",
        ))) {
            val first = assertNotNull(read(text))
            assertEquals(emptyList(), issues)
            val again = read(first.write())
            assertEquals(emptyList(), issues)
            assertEquals(first, again)
            assertEquals(first.write(), again!!.write())
        }
    }

    @Test
    fun whatIsNoSkinForThisAppIsRefused() {
        for (text in listOf("", "{", "[]", "3", "\u0000", "{".repeat(100_000), "[".repeat(60_000), "{\"a\":".repeat(9_000), manifest() + "x", " ".repeat(70_000), "{\"a\":1,\"a\":2}", "{\"a\":01}", "{\"a\":1e}", "\"\\u12\"", "nul")) {
            assertNull(read(text), text.take(20))
            assertEquals(SkinPart.Whole, issues.single().part)
        }
        fun head(format: String = "1", app: String = "call", contract: String = "2", id: String = "test", name: String = "Test") =
            manifest(head = """"format": $format, "app": "$app", "contract": $contract, "id": "$id", "name": "$name"""")
        fun refused(text: String): SkinIssue { assertNull(read(text)); return issues.single { it.part == SkinPart.Whole } }
        assertTrue("please update" in refused(head(format = "2")).message)
        assertEquals("app", refused(head(app = "phone")).path)
        assertTrue("please update" in refused(head(contract = "3")).message)
        assertEquals("id", refused(head(id = "../x")).path)
        assertEquals("id", refused(head(id = "default")).path, "nobody takes the app's own look's place")
        assertEquals("name", refused(head(name = " ")).path)
        assertNotNull(read(head(contract = "1")), "one made for an older version goes on")
    }

    @Test
    fun jsonFaultsSayWhereTheyAre() {
        read("{\n  \"format\": 1,\n  \"app\" \"call\"\n}")
        // The rest of the sentence is the library's.
        assertTrue(issues.single().message.startsWith("no JSON: in line 3 at character 9: "), issues.single().message)
    }

    @Test
    fun aValueOfTheWrongTypeIsLeftOutAlone() {
        val skin = read(manifest(
            """"tokens": { "colors": { "light": { "accent": "red", "ink": "#102030", "my ink": "#000000" } }, "sizes": { "big": "x", "edge": 12, "none": 3 }, "icons": { "call.mute": "zzz", "call.name": "M4 4h9v9z" }, "corners": "wavy" },
               "styles": { "name": { "size": "huge", "radius": 900, "font": "comic", "fill": "ink", "text": "sky" }, "status": { "size": "edge", "gap": 2 }, "digits": {} }, "colour": 1, "version": 0""",
        ))!!
        assertEquals(
            setOf("version", "tokens.colors.light.accent", "tokens.colors.light.my ink", "tokens.sizes.big", "tokens.sizes.none", "tokens.icons.call.mute", "tokens.icons.call.name", "tokens.corners",
                "styles.name.size", "styles.name.radius", "styles.name.font", "styles.name.text"),
            errors().toSet(),
        )
        assertEquals(listOf("styles.status.gap", "colour", "styles.digits"), issues.filter { !it.isError }.map { it.path }, "slips of the pen are noted")
        assertEquals(1, skin.version)
        assertEquals(mapOf("ink" to rgb(0x102030)), skin.tokens.light)
        assertEquals(SlotStyle(fill = SkinPaint("ink")), skin.styles["name"])
        assertEquals(SkinSize("edge"), skin.styles["status"]!!.size)
    }

    @Test
    fun anArrangementHasEveryNeededSlotOnce() {
        fun fault(root: String): List<String> {
            val skin = assertNotNull(read(manifest(arranged(root))))
            assertTrue(skin.screens.isEmpty(), "the whole arrangement goes")
            assertTrue(issues.filter { it.isError }.all { it.part == SkinPart.Screen("incoming") })
            return issues.filter { it.isError }.map { it.path.removePrefix("screens.incoming") + ": " + it.message }
        }
        val rest = """{ "slot": "call.name" }, { "slot": "call.status" }, { "slot": "call.mute" }, { "slot": "call.decline" }"""
        assertEquals(listOf("[0].root: \"call.accept\" (Answer) is missing"), fault("""{ "column": [$rest] }"""))
        assertEquals(listOf("[0].root: \"call.accept\" is there 2 times"), fault("""{ "column": [$rest, { "slot": "call.accept" }, { "grid": [["call.accept"]] }] }"""))
        assertTrue("[0].root: there is no slot \"call.hold\" on this screen" in fault("""{ "column": [$rest, { "slot": "call.hold" }] }"""))
        assertTrue(fault("""{ "grid": [["call.accept", "call.name"], ["call.name", "call.accept"]] }""").any { "no rectangle" in it })
        assertTrue(fault("""{ "grid": [["call.accept"], ["call.name", null]] }""").any { "different lengths" in it })
        assertTrue(fault("""{ "column": [$rest, { "slot": "call.accept", "style": "x", "row": [] }] }""").any { "one of column, row, grid, slot, page, image, space is expected" in it })
        assertTrue(fault("""{ "column": [$rest, 3, { "slot": "call.accept" }], "style": "glass", "gap": -1 }""").let { found ->
            found.any { it.startsWith("[0].root.column[4]") } && found.any { "no style \"glass\"" in it } && found.any { it.startsWith("[0].root.gap") }
        })
        assertTrue(fault("""{ "column": [${"{ \"column\": [".repeat(12)}$rest${"] }".repeat(12)}] }""").any { "inside each other" in it })
        assertTrue(fault("""{ "column": [${List(200) { "{ \"space\": 1 }" }.joinToString()}] }""").any { "more than" in it })
        // The notes are not needed.
        read(manifest(arranged("""{ "column": [$rest, { "slot": "call.accept" }] }""")))
        assertEquals(emptyList(), issues)
    }

    @Test
    fun screensAndSizesAreTheApps() {
        for (screens in listOf("3", "{ \"dialpad\": [] }", "{ \"incoming\": [] }", "{ \"incoming\": [1] }", "{ \"incoming\": [{}] }", "{ \"incoming\": [{ \"when\": \"square\", \"root\": { \"space\": 1 } }] }", "{ \"incoming\": [{},{},{}] }")) {
            val skin = assertNotNull(read(manifest("\"screens\": $screens")))
            assertTrue(errors().isNotEmpty(), screens)
            assertTrue(skin.screens.isEmpty())
        }
    }

    @Test
    fun anIconStaysInItsButton() {
        fun icon(data: String) = read(manifest(""""tokens": { "icons": { "call.mute": "$data" } }"""))!!.tokens.icons["call.mute"]
        assertEquals("M4 4h16v16z", icon("M4 4h16v16z"))
        for (bad in listOf("", "M4 4", "zzz", "M4", "M-900 -900h2000v2000h-2000z", "M4 4L1e30 4", "<svg/>")) assertNull(icon(bad), bad)
    }

    @Test
    fun anAppsOwnLookHasNoFaultAndNamesEverything() {
        class Broken(text: String) : SkinContract("call", 1, text) {
            val one = action("one", role = "key", label = "One", sign = "1")
            val main = screen("main", slots)
        }
        fun fails(rest: String) = assertFailsWith<IllegalStateException> {
            Broken(manifest(rest, """"format": 1, "app": "call", "contract": 1, "id": "default", "name": "x"""")).defaultSkin
        }.message!!
        assertTrue("no style \"key\"" in fails(""))
        assertTrue("no arrangement of \"main\"" in fails(""""styles": { "key": {} }"""))
        assertTrue("\"one\" (One) is missing" in fails(""""styles": { "key": {} }, "screens": { "main": [{ "root": { "space": 1 } }] }"""))
    }
}
