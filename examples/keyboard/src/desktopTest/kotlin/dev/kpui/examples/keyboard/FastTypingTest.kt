package dev.kpui.examples.keyboard

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * W10 of APPS-ROADMAP.md, typed fast, beside KeyboardTest's cases of it: a whole sentence through
 * the keys in a window, with two thumbs whose touches overlap, land anywhere in a key's cell and
 * come several to a frame, and what a key that is still held must not do to the letters after
 * it. On an emulator `examples/keyboard-android/scripts/typing_check.py` types the same through
 * Android's own touch path.
 */
class FastTypingTest {
    private val clock = VirtualClock()
    private val saved = Kpui.uiDispatcher

    init {
        Kpui.uiDispatcher = clock
    }

    @AfterTest
    fun restore() {
        Kpui.uiDispatcher = saved
    }

    private val model = KeyboardModel()

    private fun key(id: String): Key = (model.rows.flatten() + codeRow).first { it.id == id }

    private fun idOf(char: Char): String = if (char == ' ') "key-space" else "key-$char"

    private class Touch(val at: Long, val down: Boolean, val index: Int)

    /**
     * The touches of [text] typed with finger n down [interval] ms after finger n - 1 and up
     * [hold] ms later, in the order they happen; of a finger that lifts in the millisecond the
     * next comes down, [upFirst] says which the keyboard hears of first.
     */
    private fun touches(text: String, interval: Long, hold: Long, upFirst: Boolean): List<Touch> {
        val all = ArrayList<Touch>()
        for (index in text.indices) {
            all += Touch(index * interval, true, index)
            all += Touch(index * interval + hold, false, index)
        }
        return all.sortedWith(compareBy<Touch> { it.at }.thenBy { if (it.down == upFirst) 1 else 0 })
    }

    /**
     * Types [text] into a window with the keys as two thumbs do, each finger with the lowest
     * pointer id that is free, as Android numbers them. Touches scatter [scatter] of the way from
     * a key's middle to the edge of its cell; a frame is drawn every [frameMillis], or never.
     */
    private fun typeInWindow(
        host: HeadlessWindow, text: String, interval: Long, hold: Long,
        upFirst: Boolean = true, scatter: Float = 0f, frameMillis: Long = 16, random: Random = Random(7),
    ) {
        val pointers = HashMap<Int, Int>()
        val places = HashMap<Int, Point>()
        var now = 0L
        var nextFrame = frameMillis
        for (touch in touches(text, interval, hold, upFirst)) {
            while (frameMillis > 0 && nextFrame <= touch.at) {
                host.advance(nextFrame - now)
                now = nextFrame
                host.renderFrame()
                nextFrame += frameMillis
            }
            host.advance(touch.at - now)
            now = touch.at
            if (touch.down) {
                val cell = host.boundsOf(idOf(text[touch.index]))
                val x = cell.x + cell.width / 2 + (random.nextFloat() * 2 - 1) * scatter * (cell.width / 2 - 0.5f)
                val y = cell.y + cell.height / 2 + (random.nextFloat() * 2 - 1) * scatter * (cell.height / 2 - 0.5f)
                val pointer = (0..pointers.size).first { it !in pointers.values }
                pointers[touch.index] = pointer
                places[touch.index] = Point(x, y)
                host.window.touchDown(pointer, x, y, touch.at)
            } else {
                val place = places.remove(touch.index)!!
                // No finger keeps still: it lifts a little beside where it came down.
                host.window.touchMove(pointers.getValue(touch.index), place.x + 1.5f, place.y + 1f, touch.at)
                host.window.touchUp(pointers.remove(touch.index)!!, place.x + 1.5f, place.y + 1f, touch.at)
            }
        }
        host.advance(100)
        host.renderFrame()
    }

    private fun window(): HeadlessWindow = HeadlessWindow(390, 400, clock = clock) { KeyboardView(model) }.also { it.renderFrame() }

    @Test
    fun aPangramTypedFastWithTwoThumbsArrivesWhole() {
        val text = "franz jagt im komplett verwahrlosten taxi quer durch bayern"
        // From one touch to the next, and how long a finger stays: apart, overlapping, and
        // overlapping so far that a finger lifts as the next but one comes down.
        val speeds = listOf(60L to 40L, 60L to 60L, 60L to 80L, 45L to 60L, 30L to 50L, 30L to 60L, 16L to 20L, 5L to 8L, 1L to 2L, 1L to 1L)
        for ((interval, hold) in speeds) for (upFirst in listOf(true, false)) for (scatter in listOf(0f, 1f)) for (frame in listOf(16L, 0L)) {
            val field = FakeField()
            model.start(KeyboardField(capitals = Capitals.None), field)
            val host = window()
            typeInWindow(host, text, interval, hold, upFirst, scatter, frame)
            assertEquals(text, field.value, "every $interval ms for $hold ms, ${if (upFirst) "up" else "down"} first, scatter $scatter, a frame every $frame ms")
            assertTrue(model.held.isEmpty(), "no finger is left on a key")
            host.dispose()
        }
    }

    @Test
    fun aKeyHeldWhileOthersAreTypedDoesNothingLater() {
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        // A thumb rests on "a", which has alternates, while the other goes on typing.
        model.down(0, key("key-a"), 0f, 0)
        model.down(1, key("key-b"), 0f, 50)
        model.up(1)
        clock.advance(500)
        assertNull(model.alternates, "no alternates for a letter that others followed")
        model.up(0)
        assertEquals("ab", field.value, "it took \"b\" away and wrote \"ä\" behind the \"a\"")
        assertEquals("ab", model.composing)
        // A backspace that is still down when the next letter comes does not start repeating.
        model.down(0, key("key-backspace"), 0f, 1000)
        model.down(1, key("key-c"), 0f, 1050)
        model.up(1)
        clock.advance(2000)
        model.up(0)
        assertEquals("ac", field.value)
    }

    @Test
    fun alternatesThatAreOpenAreTakenWhenAnotherFingerComesDown() {
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        model.down(0, key("key-o"), 100f, 0)
        clock.advance(400)
        assertNotNull(model.alternates)
        model.down(1, key("key-l"), 0f, 420)
        assertNull(model.alternates)
        assertEquals("öl", field.value, "the one chosen, then the next letter")
        model.up(0)
        model.up(1)
        assertEquals("öl", field.value)
    }

    @Test
    fun twoCapitalsTypedFastDoNotLockShift() {
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        fun tap(id: String, at: Long) { model.down(0, key(id), 0f, at); model.up(0) }
        tap("key-shift", 0); tap("key-a", 80); tap("key-shift", 160); tap("key-b", 240); tap("key-c", 320)
        assertEquals("ABc", field.value, "shift twice within 300 ms, but a letter between")
        assertEquals(ShiftState.Off, model.shift)
        tap("key-shift", 1000); tap("key-shift", 1100)
        assertEquals(ShiftState.Locked, model.shift, "two taps with nothing between still lock")
    }

    @Test
    fun aShiftHeldMakesCapitalsUntilItLifts() {
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        fun tap(id: String, at: Long) { model.down(1, key(id), 0f, at); model.up(1) }
        model.down(0, key("key-shift"), 0f, 0)
        tap("key-u", 150); tap("key-s", 300); tap("key-b", 450)
        assertEquals("USB", field.value, "one thumb on the shift, the other types")
        assertEquals(ShiftState.Once, model.shift, "the keys show capitals as long")
        model.up(0)
        assertEquals(ShiftState.Off, model.shift)
        tap("key-c", 600)
        assertEquals("USBc", field.value)
        // A sign between them, after which a field may want a capital by itself.
        model.down(0, key("key-shift"), 0f, 1000)
        tap("key-a", 1150); tap("key-,", 1300); tap("key-b", 1450)
        model.cancel(0)
        tap("key-c", 1600)
        assertEquals("USBcA,Bc", field.value)
        assertEquals(ShiftState.Off, model.shift, "a finger the system took lets go as well")
    }

    @Test
    fun aShiftThatIsSlowToLiftMakesOneCapital() {
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        // Three thumbs' touches within a fifth of a second: the shift is still down at the second letter.
        model.down(0, key("key-shift"), 0f, 0)
        model.down(1, key("key-h"), 0f, 60)
        model.down(2, key("key-a"), 0f, 120)
        model.up(0); model.up(1); model.up(2)
        assertEquals("Ha", field.value)
        assertEquals(ShiftState.Off, model.shift)
        // Held for nothing, the shift is the next letter's as after a tap.
        model.down(0, key("key-shift"), 0f, 1000); model.up(0)
        assertEquals(ShiftState.Once, model.shift)
        // The second of two quick taps locks, held or not.
        model.down(0, key("key-shift"), 0f, 1100)
        model.down(1, key("key-a"), 0f, 1500); model.up(1)
        model.up(0)
        assertEquals(ShiftState.Locked, model.shift)
    }

    /** A field that counts how often it is asked for its text: each time waits for the app. */
    private class Counting(private val field: FakeField) : TextTarget by field {
        var asked = 0

        override fun textBefore(length: Int): String {
            asked++
            return field.textBefore(length)
        }
    }

    @Test
    fun aKeyAsksTheFieldForItsTextAtMostOnce() {
        val field = FakeField()
        val counting = Counting(field)
        val keyboard = KeyboardModel()
        keyboard.wordLists = mapOf(KeyboardLanguage.German to WordList.parse("das\t190\nist\t197\ntag\t134\nund\t213"))
        keyboard.start(KeyboardField(capitals = Capitals.None), counting)
        fun tap(id: String): Int {
            val before = counting.asked
            val key = keyboard.rows.flatten().first { it.id == id }
            keyboard.down(0, key, 0f, 0); keyboard.up(0)
            return counting.asked - before
        }
        assertEquals(0, tap("key-d") + tap("key-a") + tap("key-s"), "letters ask nothing")
        assertTrue(tap("key-space") <= 1, "a space once at most (it was three times): the word before, and what to offer after it")
        for (c in "ist") tap("key-$c")
        assertTrue(tap("key-space") <= 1, "the field is remembered across keys")
        for (c in "tag") tap("key-$c")
        assertTrue(tap("key-.") <= 1, "a sign that ends the word")
        // What was kept is carried through the keyboard's own edits, and is right after them.
        assertEquals("das ist tag.", field.value)
        assertEquals(2, keyboard.learnedPairs, "the pairs of words are learned from what was kept: das ist, ist tag")
        // Before the next key it is forgotten: the field may have changed by itself.
        field.text.setLength(0); field.text.append("und "); field.caret = 4
        keyboard.selectionMoved()
        for (c in "das") tap("key-$c")
        tap("key-space")
        assertEquals(3, keyboard.learnedPairs, "und das, from the field as it is now")
    }
}
