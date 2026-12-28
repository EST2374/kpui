package dev.kpui.examples.keyboard

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** W10 of APPS-ROADMAP.md: the backspace, slid to the left, takes words, and gives them back on the way back. */
class WipeWordsTest {
    private val clock = VirtualClock()
    private val saved = Kpui.uiDispatcher

    init {
        Kpui.uiDispatcher = clock
    }

    @AfterTest
    fun restore() {
        Kpui.uiDispatcher = saved
    }

    private val model = KeyboardModel(background = clock)

    private fun key(id: String) = model.rows.flatten().first { it.id == id }

    private fun tap(id: String) = model.tap(key(id), 0)

    private fun open(text: String): FakeField = FakeField(text).also { model.start(KeyboardField(capitals = Capitals.None), it) }

    /** The backspace's finger, which came down at 340, is [left] of there now. */
    private fun slide(left: Float, down: Float = 0f) = model.move(0, 340f - left, down)

    private fun press(at: Long = 0) = model.down(0, key("key-backspace"), 340f, at)

    @Test
    fun everyBitOfTheWayTakesAWordAndGivesItBack() {
        val field = open("wir fahren morgen an den See")
        press()
        assertEquals("wir fahren morgen an den Se", field.value, "a character at once, as ever")
        slide(20f)
        assertEquals("wir fahren morgen an den Se", field.value, "a thumb that rolls takes no word")
        slide(30f)
        assertEquals("wir fahren morgen an den ", field.value)
        assertTrue(model.wiping)
        slide(60f)
        assertEquals("wir fahren morgen an ", field.value)
        slide(120f)
        assertEquals("wir fahren ", field.value)
        slide(108f)
        assertEquals("wir fahren ", field.value, "resting between two, it does not go to and fro")
        slide(60f)
        assertEquals("wir fahren morgen an ", field.value)
        slide(0f)
        assertEquals("wir fahren morgen an den See", field.value, "back on the key, nothing is gone")
        slide(30f)
        assertEquals("wir fahren morgen an den ", field.value, "and it may leave again")
        model.up(0)
        assertFalse(model.wiping)
        assertEquals("wir fahren morgen an den ", field.value)
        clock.advance(2000)
        assertEquals("wir fahren morgen an den ", field.value, "nothing repeats")
        assertTrue(field.caretTicks >= 6)
    }

    @Test
    fun theWordBeingTypedIsTheFirst() {
        val field = open("ich habe ")
        for (letter in "kein") tap("key-$letter")
        press()
        slide(30f)
        assertEquals("ich habe ", field.value)
        slide(0f)
        assertEquals("ich habe kein", field.value)
        model.up(0)
        clock.advance(100)
        // Typed on, it is that word.
        tap("key-e")
        clock.advance(100)
        assertEquals("ich habe keine", field.value)
        assertEquals("keine", model.composing)
    }

    @Test
    fun aWordOfOneLetterIsOneWord() {
        val field = open("das ist a")
        press()
        assertEquals("das ist ", field.value)
        slide(30f)
        assertEquals("das ist ", field.value, "it went with the touch")
        slide(60f)
        assertEquals("das ", field.value)
        slide(0f)
        assertEquals("das ist a", field.value)
        model.up(0)
    }

    @Test
    fun aFingerThatRestedFirstGivesAllBack() {
        val field = open("ja bis bald \uD83D\uDC4B")
        press()
        clock.advance(400 + 60 * 5)
        assertTrue(field.value.length < 8, field.value)
        val rested = field.value
        slide(30f)
        clock.advance(1000)
        assertEquals(rested, field.value, "sliding, it repeats no more")
        slide(0f)
        assertEquals("ja bis bald \uD83D\uDC4B", field.value)
        slide(400f)
        assertEquals("", field.value)
        model.up(0)
        assertEquals("", field.value)
    }

    @Test
    fun anotherFingerEndsIt() {
        val field = open("bis morgen dann")
        press()
        slide(30f)
        model.down(1, key("key-a"), 0f, 30)
        assertFalse(model.wiping)
        slide(200f)
        model.up(1)
        model.up(0)
        assertEquals("bis morgen a", field.value)

        // And one that came down before the slide leaves the key a tap.
        press(3000)
        model.down(1, key("key-b"), 0f, 3030)
        slide(200f)
        model.up(1)
        model.up(0)
        assertEquals("bis morgen b", field.value)
    }

    @Test
    fun upToTheLettersIsNoSlide() {
        val field = open("bis morgen")
        press()
        slide(40f, down = -60f)
        assertEquals("bis morge", field.value)
        assertFalse(model.wiping)
        model.up(0)
    }

    @Test
    fun overASearchForAnEmojiItTakesFromTheSearchAlone() {
        val field = open("bis morgen")
        tap("key-layer-emoji")
        tap("key-emojisearch")
        for (letter in "herz") tap("key-$letter")
        press()
        slide(200f)
        model.up(0)
        assertEquals("her", model.emojiQuery)
        assertEquals("bis morgen", field.value)
    }

    @Test
    fun aFingerInTheWindowTakesWords() {
        val field = open("wir fahren morgen an den See")
        val host = HeadlessWindow(360, 400, clock = clock) { KeyboardView(model) }
        host.renderFrame()
        val key = host.boundsOf("key-backspace").center
        host.window.touchDown(0, key.x, key.y, 0)
        host.window.touchMove(0, key.x - 40f, key.y + 4f, 50)
        host.window.touchMove(0, key.x - 90f, key.y + 6f, 100)
        host.renderFrame()
        assertEquals("wir fahren morgen ", field.value)
        host.window.touchUp(0, key.x - 90f, key.y + 6f, 150)
        assertEquals("wir fahren morgen ", field.value)
        assertFalse(model.wiping)
        host.dispose()
    }
}
