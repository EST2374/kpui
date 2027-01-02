package dev.kpui.skin

import dev.kpui.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The engine: slots connected to an app, drawn by whatever skin is worn, and changing it while the app runs. */
class SkinnedScreenTest {
    private val model = CallModel()
    private val host = SkinHost(CallContract, listOf(PAPER))
    private val app = Themes(Theme.light(), Theme.dark(), ThemeMode.Light)
    private val themes = SkinThemes(host, app)
    private val view = CallView(model, themes)
    private val window = Window(Nowhere, view)

    private fun draw(width: Float = 360f, height: Float = 640f) { repeat(3) { window.draw(width, height) } }

    private fun textColor(text: String) =
        window.scene.ops.filterIsInstance<DrawOp.Text>().map { it.layout as RuledLayout }.first { it.text == text }.style.color

    private fun texts() = window.find { it.text != null }.map { it.text }

    @Test
    fun aForgottenSlotIsNamed() {
        val message = assertFailsWith<IllegalStateException> {
            CallContract.incoming.bind {
                with(CallContract) {
                    caller shows { "" }; status shows { "" }; notes draws {}; mute does {}; accept does {}
                }
            }
        }.message!!
        assertTrue("call.mute isOnWhen" in message && "call.decline does" in message, message)
        assertFalse("call.accept" in message)
        assertFailsWith<IllegalArgumentException> { CallContract.incoming.bind { ActionSlot("x", "tool", "X", true, false, "", null, null, null, null, false, emptyMap(), null) does {} } }
    }

    @Test
    fun aSwitchMovesEverySlotAndLosesNothing() {
        draw()
        val before = window.boundsOf("call.accept")
        assertEquals(listOf("Ada Lovelace", "Incoming", "Decline", "Answer"), texts())
        window.click("call.mute")
        assertTrue(model.muted)
        draw()
        val renders = view.renders

        host.choose(host.skins[1])
        draw()
        assertEquals(renders + 1, view.renders, "one render for a switch")
        val after = window.boundsOf("call.accept")
        assertNotEquals(before, after)
        assertTrue(after.y < window.boundsOf("call.decline").y && before.y == 640f - 24f - 48f)
        assertTrue(model.muted)
        window.click("call.accept")
        window.click("call.decline")
        assertEquals(listOf("accept", "decline"), model.did)

        // What the app changes shows in every skin.
        model.name = "Grace Hopper"
        draw()
        assertTrue("Grace Hopper" in texts())
    }

    @Test
    fun aListStaysWhereItWasAndTheFocusToo() {
        host.choose(host.skins[1])
        draw()
        val list = window.boundsOf("lines")
        window.scroll(list.x + 5, list.y + 5, 0f, 200f)
        window.keyDown(Keys.Tab)
        draw()
        fun first() = window.find(within = "lines") { it.text != null }.first().text
        val top = first()
        assertNotEquals("line 0", top)
        val focused = window.focused!!.key

        // The same slots, one box further in.
        assertFalse(host.tryOut(PAPER.replace("""{ "slot": "call.notes", "weight": 1 }""", """{ "column": [{ "slot": "call.notes", "weight": 1 }], "weight": 1 }""")).isRefused)
        draw()
        assertEquals(top, first())
        assertEquals(focused, window.focused!!.key)
    }

    @Test
    fun aScreenReaderHearsTheSameInEverySkin() {
        fun labels() = window.semantics().nodes.mapNotNull { it.label }.filter { label -> CallContract.slots.any { label.startsWith(it.label) } }.toSet()
        draw()
        val own = labels()
        assertEquals(setOf("Caller: Ada Lovelace", "Status: Incoming", "Mute", "Answer", "Decline"), own)
        host.choose(host.skins[1])
        draw()
        assertEquals(own, labels())
    }

    @Test
    fun aWideWindowHasItsOwnArrangementOrTheAppsInTheSkinsColours() {
        draw(640f, 360f)
        assertEquals(window.boundsOf("call.accept").x, window.boundsOf("call.decline").x)
        val own = window.boundsOf("call.accept")
        host.choose(host.skins[1])
        draw(640f, 360f)
        assertEquals(own, window.boundsOf("call.accept"))
        // Its text was made for its own paper, and lies on the window now.
        assertEquals(themes.current.palette.text, textColor("Incoming"))
        assertEquals(rgb(0xE88A5C), themes.current.palette.window)
    }

    @Test
    fun aHalfWrittenFileKeepsTheLastGoodOne() {
        val good = host.tryOut(PAPER)
        assertTrue(good.isClean)
        assertSame(good.skin, host.current)
        assertTrue(host.tryOut(PAPER.take(300)).isRefused)
        assertSame(good.skin, host.current)
        // A fault in a part leaves the rest to be seen.
        host.tryOut(PAPER.replace("\"call.decline\"", "\"call.accept\""))
        assertNotSame(good.skin, host.current)
        assertEquals("Test", host.current.name)
        assertTrue(host.current.manifest.screens.isEmpty())
    }

    @Test
    fun theChoiceIsKeptAndASkinThatIsGoneIsTheAppsOwn() {
        val settings = SettingsStore.inMemory()
        val first = SkinHost(CallContract, listOf(PAPER), settings)
        first.choose(first.skins[1])
        assertEquals("test", SkinHost(CallContract, listOf(PAPER), settings).current.id)
        assertTrue(SkinHost(CallContract, emptyList(), settings).current.isDefault)
        first.choose(first.skins[0])
        assertTrue(SkinHost(CallContract, listOf(PAPER), settings).current.isDefault)
    }

    @Test
    fun theAppsOwnLookIsItsThemeItself() {
        assertSame(app.current, themes.current)
        app.mode = ThemeMode.Dark
        assertSame(app.current, themes.current)
        host.choose(host.skins[1])
        assertSame(themes.worn, themes.worn, "asked for by every component of a frame")
        // One set of colours holds in both modes, and the status bar's signs go by what is seen.
        val inDark = themes.current.palette
        app.mode = ThemeMode.Light
        assertEquals(inDark.window, themes.current.palette.window)
        assertEquals(rgb(0xE88A5C).tone < 50f, themes.current.isDark)
    }

    @Test
    fun meaningfulColoursAreNoSkinsToChange() {
        val skin = host.tryOut(manifest(""""styles": { "answer": { "fill": "#1b7a43", "text": "#ffffff", "size": 22 } }""")).skin.wear(Theme.light())
        assertEquals(rgb(0xB3261E), skin.look(CallContract.decline).fill)
        assertEquals(22f, skin.look(CallContract.decline).size, "the size is")
    }

    @Test
    fun aFaultLooksLikeOneWhereItCanBeRead() {
        model.status = "No network"
        model.failed = true
        draw()
        assertEquals(themes.current.palette.danger, textColor("No network"))
        host.tryOut(manifest(""""tokens": { "colors": { "light": { "danger": "#b3261e", "window": "#ffffff" } } }, "styles": { "status": { "fill": "#a8342b", "text": "#ffffff" } }"""))
        draw()
        assertEquals(Color.White, textColor("No network"))
    }

    @Test
    fun aPictureTakesNoClicks() {
        val shown = Window(Nowhere, object : View() {
            override fun render(): Element = div { sizeFull(); skinPicture(CallContract.incoming, host.skins[1].wear(Theme.light()), 0.4f) { w(150.px); h(260.px) } }
        })
        shown.draw(300f, 300f)
        assertEquals(emptyList(), shown.find { it.text == null })
        assertTrue(shown.find { it.text == "Answer" }.isNotEmpty())
    }
}
