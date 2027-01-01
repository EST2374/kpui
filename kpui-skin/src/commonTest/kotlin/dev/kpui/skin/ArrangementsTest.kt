package dev.kpui.skin

import dev.kpui.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** A made-up app with several screens: one that is only ever wide, and keys that share a part. */
object RadioContract : SkinContract("radio", version = 1, RADIO) {
    val name = value("radio.name", role = "name", label = "Station", sample = "Station")
    val play = action("radio.play", role = "key", label = "Play", sign = "Go")
    val record = action("radio.record", role = "key", label = "Record", sign = "Rec")
    private val stations = (1..3).map { action("radio.station.$it", role = "station", label = "Station $it", sign = "$it") }
    val picker = area("radio.picker", role = "station", label = "Stations", room = Size(100f, 50f), required = false, covers = stations)

    val small = screen("small", listOf(name, play, record) + picker + stations, optional = listOf(record))
    val side = screen("side", listOf(name, play, record), wide = true)
}

private const val RADIO = """{
  "format": 1, "app": "radio", "contract": 1, "id": "default", "name": "kpui",
  "styles": { "name": { "size": 30 }, "key": { "size": 24, "fill": "surface" }, "station": { "size": 20 } },
  "screens": {
    "small": [{ "root": { "column": [{ "slot": "radio.name" }, { "space": 1 }, { "slot": "radio.picker" }, { "slot": "radio.play" }] } }],
    "side": [{ "styles": { "key": { "size": 40 } }, "root": { "row": [{ "slot": "radio.name", "weight": 1 }, { "slot": "radio.play", "width": 130 }, { "slot": "radio.record", "width": 130 }] } }]
  }
}"""

/** What belongs to one arrangement of a skin and not to the whole of it. */
class ArrangementsTest {
    private val validator = SkinValidator(RadioContract)

    private fun skin(rest: String) = """{ "format": 1, "app": "radio", "contract": 1, "id": "test", "name": "Test", $rest }"""

    private fun small(slots: String, styles: String = "{}") = """"small": [{ "styles": $styles, "root": { "column": [{ "slot": "radio.name" }, $slots] } }]"""

    private fun check(screens: String, rest: String = "") = validator.check(skin("""$rest "screens": { $screens }"""))

    private val play = """{ "slot": "radio.play" }"""
    private val stations = (1..3).joinToString { """{ "slot": "radio.station.$it" }""" }

    @Test
    fun theStylesOfAnArrangementHoldInItOnly() {
        val check = check(small("$play, $stations", """{ "key": { "size": 32, "fill": "#000000", "text": "#ffffff" } }"""), """"styles": { "key": { "radius": 7 } },""")
        assertEquals(emptyList(), check.issues)
        val worn = check.skin.wear(Theme.light())
        val there = worn.within(check.skin.arrangement("small", null))
        assertEquals(listOf(32f, 7f), there.look("key").run { listOf(size, radius) }, "over the skin's style")
        assertEquals(Color.Black, there.look("key").fill)
        assertEquals(24f, worn.look("key").size)
        assertSame(there, worn.within(check.skin.arrangement("small", null)), "asked for in every frame")
        // On the screen that the skin leaves to the app, the app's arrangement brings its own.
        val side = worn.within(check.skin.arrangement("side", null))
        assertEquals(40f, side.look(RadioContract.play, standsIn = true).size)
        // And all of it is written and read again.
        val again = validator.check(check.skin.manifest.write())
        assertEquals(check.skin.manifest, again.skin.manifest)
    }

    @Test
    fun theStylesOfAnArrangementAreCheckedLikeTheOthers() {
        val grey = check(small("$play, $stations", """{ "key": { "fill": "#ffffff", "text": "#eeeeee" } }"""))
        assertTrue(grey.errors.isNotEmpty() && grey.errors.all { it.part == SkinPart.Styles }, "${grey.errors}")
        assertTrue(grey.errors.any { it.path == "screens.small.styles.key" }, "${grey.errors}")
        // Only the colours go; the arrangement was made with its sizes.
        assertTrue(grey.skin.arranges("small") && validator.check(grey.skin).isClean)
        assertNull(grey.skin.manifest.screens.getValue("small").single().styles.getValue("key").fill)

        val unknown = check(small("$play, $stations", """{ "knob": { "size": 32 } }"""))
        assertEquals(listOf("screens.small[0].styles.knob" to "there is no style \"knob\""), unknown.errors.map { it.path to it.message })
        val large = check(small("""{ "slot": "radio.play", "height": 44 }, $stations""", """{ "key": { "size": 60 } }"""))
        assertEquals(listOf<SkinPart>(SkinPart.Screen("small")), large.errors.map { it.part }.distinct())
    }

    @Test
    fun aPartStandsForItsKeysOrEachHasItsPlace() {
        assertEquals(emptyList(), check(small("""$play, { "slot": "radio.picker" }""")).issues)
        assertEquals(emptyList(), check(small("$play, $stations")).issues)
        fun fault(slots: String) = check(small(slots)).errors.map { it.message }
        assertEquals(listOf("\"radio.station.2\" is in \"radio.picker\" already"), fault("""$play, { "slot": "radio.picker" }, { "slot": "radio.station.2" }"""))
        assertEquals((1..3).map { "\"radio.station.$it\" (Station $it) is missing" }, fault(play))
    }

    @Test
    fun aKeyThatDoesNothingOnAScreenMayBeLeftOutThere() {
        assertTrue(check(small("$play, $stations")).isClean)
        assertTrue(check(small("""$play, $stations, { "slot": "radio.record" }""")).isClean)
        val side = check(""""side": [{ "root": { "row": [{ "slot": "radio.name", "weight": 1 }, $play] } }]""")
        assertEquals(listOf("\"radio.record\" (Record) is missing"), side.errors.map { it.message })
    }

    @Test
    fun aScreenThatIsOnlyWideIsMeasuredOnAPhoneOnItsSide() {
        // 300 and two of 120 fit there, and not on an upright phone.
        fun side(name: Int) = check(""""side": [{ "root": { "row": [{ "slot": "radio.name", "width": $name }, { "slot": "radio.play", "width": 120 }, { "slot": "radio.record", "width": 120 }] } }]""")
        assertEquals(emptyList(), side(300).issues)
        val wide = side(400)
        assertTrue(wide.errors.any { "leaves the screen, on a small phone on its side" in it.message }, "${wide.errors}")
    }

    /** What is wrong on a screen the skin never arranged is the styles' fault, whatever else it arranges. */
    @Test
    fun aFaultIsBlamedOnWhatTheSkinBrought() {
        // The name fits into the skin's column, but not between the app's own keys on its side.
        val check = check(small("$play, $stations"), """"styles": { "name": { "size": 96 } },""")
        assertEquals(listOf<SkinPart>(SkinPart.Styles), check.errors.map { it.part }.distinct(), "${check.errors}")
        assertTrue(check.skin.arranges("small"), "nothing was wrong with that")
        assertTrue(validator.check(check.skin).isClean)
        assertFalse(check.isRefused)
    }
}
