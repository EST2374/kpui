package dev.kpui.skin

import dev.kpui.*
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SQUARE = "M4 4h16v16H4z"

/** A made-up app whose buttons have words, come and go, and act as the finger goes down. */
object WalkieContract : SkinContract("walkie", version = 1, WALKIE) {
    val length = value("talk.length", role = "length", label = "Length", sample = "1:23", counting = true)
    val note = value("talk.note", role = "length", label = "Note", sample = "Weak signal", collapses = true)
    val others = area("talk.others", role = "others", label = "Others", room = Size(120f, 50f), collapses = true)
    val talk = action("talk.talk", role = "round", label = "Talk", icon = SQUARE, word = SlotWord("Talk", "word"))
    val mute = toggle("talk.mute", role = "round", label = "Mute", icon = SQUARE, icons = mapOf("on" to "M4 4l16 16v2z"), word = SlotWord("Mute", "word"))
    val add = action("talk.add", role = "round", label = "Add", icon = SQUARE, word = SlotWord("Add", "word"))
    val join = action("talk.join", role = "round", label = "Join", icon = SQUARE, word = SlotWord("Join", "word"), insteadOf = "talk.add")
    val channel = action("talk.channel", role = "channel", label = "Channel", sign = "5", word = SlotWord("JKL", "word"))

    val talking = screen("talking", slots, kept = 40f)
}

private const val WALKIE = """{
  "format": 1, "app": "walkie", "contract": 1, "id": "default", "name": "kpui",
  "styles": {
    "length": { "size": 20 }, "others": { "size": 16 }, "word": { "text": "textMuted", "size": 12 },
    "round": { "fill": "surface", "size": 24, "face": 60, "radius": 30, "fillOn": "text", "textOn": "window" },
    "channel": { "fill": "surface", "size": 24, "radius": 8 }
  },
  "screens": { "talking": [
    { "root": { "column": [
      { "slot": "talk.length" }, { "slot": "talk.note" }, { "slot": "talk.others" }, { "space": 1 },
      { "slot": "talk.channel", "height": 60 },
      { "row": [{ "slot": "talk.talk", "width": 90 }, { "space": 1 }, { "slot": "talk.mute", "width": 90 }, { "space": 1 }, { "slot": "talk.add", "width": 90 }] }
    ], "pad": [100, 20, 20, 20] } },
    { "when": "short", "root": { "column": [
      { "row": [{ "slot": "talk.talk", "width": 90 }, { "space": 1 }, { "slot": "talk.mute", "width": 90 }, { "space": 1 }, { "slot": "talk.add", "width": 90 }] },
      { "slot": "talk.channel", "height": 60 }, { "slot": "talk.length" }, { "slot": "talk.note" }, { "slot": "talk.others" }
    ], "pad": 10 } }
  ] }
}"""

/** What a button can have besides its sign, and slots that are not always there. */
class ButtonsTest {
    private class Talk : Entity() {
        var note by state("")
        var others by state(0)
        var muted by state(false)
        var canAdd by state(true)
        var canJoin by state(false)
        var talks by state(true)
        var route by state("Talk")
        val did = ArrayList<String>()
    }

    private val now = Talk()
    private val host = SkinHost(WalkieContract, listOf(BAR))
    private val themes = SkinThemes(host, Themes(Theme.light(), Theme.dark(), ThemeMode.Light))
    private val window = Window(Nowhere, SkinnedScreen(
        WalkieContract.talking.bind {
            with(WalkieContract) {
                length shows { "1:23" }
                note shows { now.note }
                others isThereWhen { now.others > 0 }
                others draws { div { id("rows"); col(); minH(0.px); overflowYScroll(); repeat(now.others) { div { h(50.px); flexNone() } } } }
                talk isThereWhen { now.talks }
                talk does { now.did.add("talk") }
                talk says { now.route }
                talk isSpokenAs { "Talk on ${now.route}" }
                mute does { now.muted = !now.muted }
                mute isOnWhen { now.muted }
                mute looksLike { if (now.muted) "on" else null }
                add does { now.did.add("add") }
                add isEnabledWhen { now.canAdd }
                join does { now.did.add("join") }
                join isThereWhen { now.canJoin }
                channel.acts(onLift = { now.did.add("up") }) { now.did.add("down") }
            }
        },
        themes,
    ))

    @AfterTest
    fun end() = window.dispose()

    private fun draw(height: Float = 800f) = window.draw(360f, height)
    private fun has(id: String) = window.find { it.key == id }.isNotEmpty()
    private fun texts() = window.find { it.text != null }.mapNotNull { it.text }

    @Test
    fun theAppsOwnLookAndTheBarAreClean() {
        val validator = SkinValidator(WalkieContract)
        assertEquals("", validator.check(WalkieContract.defaultSkin).issues.joinToString("\n"))
        assertEquals("", validator.check(BAR).issues.joinToString("\n"))
        // What is written comes back: every new field.
        assertEquals(WalkieContract.defaultSkin.manifest, SkinReader(WalkieContract, null, ArrayList()).read(WalkieContract.defaultSkin.manifest.write()))
        val bar = host.skins[1].manifest
        assertEquals(bar, SkinReader(WalkieContract, WalkieContract.defaultSkin.manifest, ArrayList()).read(bar.write()))
    }

    @Test
    fun aWordIsUnderTheFaceBesideTheSignOrNotThere() {
        draw()
        fun word() = window.find { it.text == "Talk" }.single().bounds
        val button = window.boundsOf("talk.talk")
        // The face of 60, 8 of room, and the word outside of it in the middle.
        assertEquals(button.y + 68f, word().y, 0.5f)
        assertEquals(button.center.x, word().center.x, 0.5f)
        assertTrue(window.find { it.text == "JKL" }.single().bounds.y >= window.find { it.text == "5" }.single().bounds.bottom, "the letters are on the key itself")
        host.choose(host.skins[1])
        draw()
        assertEquals(window.boundsOf("talk.talk").center.y, word().center.y, 1f)
        assertTrue(word().x > window.boundsOf("talk.talk").center.x, "beside the icon: ${word()}")
        assertEquals(listOf("JKL"), texts().filter { it == "JKL" })
        assertTrue(host.tryOut(BAR.replace("\"word\": \"beside\"", "\"word\": \"none\"")).isClean)
        draw()
        assertFalse("Talk" in texts())
    }

    @Test
    fun whatTheAppSaysOfAButtonShowsAndIsSpoken() {
        now.route = "Headphones"
        draw()
        assertTrue("Headphones" in texts())
        val labels = window.semantics().nodes.mapNotNull { it.label }
        assertTrue("Talk on Headphones" in labels && "Mute" in labels, "$labels")
    }

    @Test
    fun aSlotThatIsNotThereKeepsItsPlaceOrGivesUpItsRoom() {
        draw()
        val channel = window.boundsOf("talk.channel")
        val mute = window.boundsOf("talk.mute")
        now.talks = false
        draw()
        assertFalse(has("talk.talk"))
        assertEquals(mute, window.boundsOf("talk.mute"), "nothing around it moves")
        now.note = "Weak signal"
        draw()
        assertTrue("Weak signal" in texts())
        assertEquals(channel, window.boundsOf("talk.channel"))
        now.others = 1
        draw()
        val rows = window.boundsOf("rows")
        assertEquals(50f, rows.height)
        // More of them than there is room for scroll, and push nothing off the screen.
        now.others = 30
        draw()
        assertTrue(window.boundsOf("rows").bottom <= window.boundsOf("talk.channel").y + 0.5f)
        assertEquals(channel, window.boundsOf("talk.channel"))
    }

    @Test
    fun oneSlotStandsWhereAnotherHasItsPlace() {
        draw()
        val place = window.boundsOf("talk.add")
        window.click("talk.add")
        now.canJoin = true
        draw()
        assertFalse(has("talk.add"))
        assertEquals(place, window.boundsOf("talk.join"))
        window.click("talk.join")
        assertEquals(listOf("add", "join"), now.did)
        // A designer places the first; the other comes by itself.
        val check = SkinValidator(WalkieContract).check(BAR.replace("talk.add", "talk.join"))
        assertTrue(check.errors.any { "\"talk.join\" comes by itself where \"talk.add\" is" in it.message }, "${check.errors}")
    }

    @Test
    fun aButtonThatIsOffDoesNothing() {
        now.canAdd = false
        draw()
        window.click("talk.add")
        assertEquals(emptyList(), now.did)
    }

    @Test
    fun aKeyActsAsTheFingerGoesDown() {
        draw()
        val at = window.boundsOf("talk.channel").center
        window.mouseDown(at.x, at.y)
        assertEquals(listOf("down"), now.did)
        window.mouseUp(at.x, at.y)
        assertEquals(listOf("down", "up"), now.did)
        draw()
        val node = window.semantics().nodes.single { it.label == "Channel" }
        assertEquals(Role.Button, node.role)
        assertTrue(window.performAccessibilityAction(node.id, AccessibilityAction.Default))
        assertEquals(listOf("down", "up", "down", "up"), now.did)
    }

    @Test
    fun aButtonThatIsOnHasTheSkinsColoursForIt() {
        draw()
        window.click("talk.mute")
        draw()
        assertTrue(now.muted)
        val look = themes.worn.look("round")
        assertEquals(themes.current.palette.text, look.fillOn)
        // And they are checked like any others.
        val check = SkinValidator(WalkieContract).check(BAR.replace("\"textOn\": \"#ffffff\"", "\"textOn\": \"#b04a10\""))
        assertTrue(check.errors.any { "while it is on" in it.message }, "${check.errors}")
    }

    @Test
    fun aShortScreenHasItsArrangementAndASkinWithoutOneItsUsual() {
        draw(700f)
        val channel = window.boundsOf("talk.channel").y
        assertTrue(channel > window.boundsOf("talk.length").y)
        draw(699f)
        assertTrue(window.boundsOf("talk.channel").y < window.boundsOf("talk.length").y)
        // What comes and goes needs room as well.
        now.others = 1
        draw(750f)
        assertTrue(window.boundsOf("talk.channel").y < window.boundsOf("talk.length").y)
        draw(790f)
        assertTrue(window.boundsOf("talk.channel").y > window.boundsOf("talk.length").y)
        host.choose(host.skins[1])
        draw(600f)
        assertTrue(window.boundsOf("talk.talk").y < window.boundsOf("talk.channel").y && window.boundsOf("talk.talk").width > 300f, "the skin's own, not the app's for short ones")
    }

    @Test
    fun theFormOfAButtonBelongsToTheArrangement() {
        // Where the app's arrangement stands in, its round faces do too, in the skin's colours.
        val broken = host.tryOut(BAR.replace("\"slot\": \"talk.length\"", "\"slot\": \"talk.nothing\"")).skin
        assertTrue(broken.standsIn("talking", null))
        val worn = broken.wear(Theme.light())
        assertNull(worn.look(WalkieContract.talk, standsIn = false).face)
        val look = worn.look(WalkieContract.talk, standsIn = true)
        assertEquals(60f, look.face)
        assertEquals(WordPlace.Under, look.word)
        assertEquals(rgb(0xB04A10), look.fill)
    }

    @Test
    fun aWordNobodyCanReadOnTheButtonHasTheButtonsColour() {
        val skin = host.tryOut(BAR.replace("\"word\": \"beside\"", "\"word\": \"under\"")).skin.wear(Theme.light())
        val look = skin.look(WalkieContract.talk)
        assertEquals(Color.White, skin.look(WalkieContract.talk.word!!, look, skin.theme.palette.window).text, "grey on brown is not to be read")
        assertNotEquals(Color.White, skin.look("word").text)
    }

    @Test
    fun aFixedMeasureIsReadAndMeasured() {
        val check = SkinValidator(WalkieContract).check(BAR.replace("\"height\": 64", "\"height\": 40"))
        assertTrue(check.errors.any { "\"talk.talk\" is 320 × 40, a finger needs 44 × 44" in it.message }, "${check.errors}")
        assertNotNull(SkinValidator(WalkieContract).check(BAR.replace("\"height\": 64", "\"height\": \"tall\"")).errors.firstOrNull { "height" in it.path })
    }
}

/** Bars from edge to edge, the word beside the icon. */
private const val BAR = """{
  "format": 1, "app": "walkie", "contract": 1, "id": "bar", "name": "Bar",
  "styles": { "round": { "fill": "#b04a10", "text": "#ffffff", "face": "none", "word": "beside", "radius": 0, "fillOn": "#202020", "textOn": "#ffffff", "stroke": 2 } },
  "screens": { "talking": [{ "root": { "column": [
    { "slot": "talk.length" }, { "slot": "talk.note" }, { "slot": "talk.others" },
    { "slot": "talk.talk", "height": 64 }, { "slot": "talk.mute", "height": 64 }, { "slot": "talk.add", "height": 64 }, { "slot": "talk.channel", "height": 60 }
  ], "gap": 4, "pad": 20 } }] }
}"""
