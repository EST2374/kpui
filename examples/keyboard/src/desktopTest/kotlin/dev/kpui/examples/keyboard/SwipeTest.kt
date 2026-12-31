package dev.kpui.examples.keyboard

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import java.io.File
import java.util.Random
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** W10 of APPS-ROADMAP.md: a word drawn in one stroke over its letters. */
class SwipeTest {
    private val clock = VirtualClock()
    private val saved = Kpui.uiDispatcher

    init {
        Kpui.uiDispatcher = clock
    }

    @AfterTest
    fun restore() {
        Kpui.uiDispatcher = saved
    }

    private val list = WordList(
        listOf(
            "Haus" to 150, "aus" to 190, "hallo" to 120, "das" to 195, "dass" to 179, "ist" to 197, "und" to 209, "gut" to 160,
            "Straße" to 140, "heute" to 175, "euch" to 175, "tut" to 150, "geht's" to 130, "Berg" to 130, "wir" to 200,
        ),
    )

    // The words shown on the way are looked for on the test's clock too.
    private val model = KeyboardModel(background = clock).apply { wordLists = mapOf(KeyboardLanguage.German to list) }
    private var now = 0L

    private fun started(text: String = "", capitals: Capitals = Capitals.None, field: KeyboardField = KeyboardField(capitals = capitals)): FakeField =
        FakeField(text).also { model.start(field, it) }

    // A key's middle on a phone, in logical pixels.
    private class Cell(val key: Key, val x: Float, val y: Float, val width: Float)

    private val cells: Map<String, Cell> get() = buildMap {
        model.rows.forEachIndexed { r, row ->
            val scale = 386f / row.sumOf { it.width.toDouble() }.toFloat()
            var left = 0f
            for (key in row) {
                put(key.id, Cell(key, left + key.width * scale / 2f, r * 56f + 28f, key.width * scale))
                left += key.width * scale
            }
        }
    }

    private fun down(pointer: Int, id: String) {
        val cell = cells.getValue(id)
        model.down(pointer, cell.key, cell.x, now, cell.y, Landing(0f, 0f, cell.width, 56f))
    }

    private fun tap(id: String) {
        now += 400
        down(0, id)
        model.up(0)
        clock.advance(40)
    }

    /** Goes over the letters of [word] with finger [pointer], which stays down. */
    private fun go(word: String, pointer: Int = 0) {
        val at = cells
        now += 400
        down(pointer, "key-${word[0]}")
        for (i in 1 until word.length) {
            val a = at.getValue("key-${word[i - 1]}")
            val b = at.getValue("key-${word[i]}")
            for (step in 1..10) {
                now += 8
                clock.advance(8)
                model.move(pointer, a.x + (b.x - a.x) * step / 10f, a.y + (b.y - a.y) * step / 10f)
            }
        }
    }

    private fun swipe(word: String) {
        go(word)
        model.up(0)
        clock.advance(40)
    }

    @Test
    fun aStrokeOverTheLettersWritesTheWord() {
        val field = started()
        swipe("haus")
        assertEquals("Haus", field.value, "as the list writes it")
        assertEquals("Haus", model.composing, "still being typed: another can be picked for it")
        assertEquals("Haus", model.suggestions.first().word)
        tap("key-space")
        assertEquals("Haus ", field.value)
        swipe("ist")
        tap("key-.")
        assertEquals("Haus ist.", field.value)
        assertTrue(model.held.isEmpty() && model.swiping == null)
    }

    @Test
    fun aDrawnWordIsOfferedItsEmoji() {
        val house = "\uD83C\uDFE0"
        model.emoji = EmojiList.parse("5\t0\t$house\thouse\tHaus")
        val field = started()
        swipe("haus")
        model.pickEmoji(assertNotNull(model.emojiOffered))
        assertEquals("Haus $house", field.value)
        swipe("haus")
        go("ist")
        clock.advance(100)
        assertNull(model.emojiOffered, "not that of the word before while the next is drawn")
        model.up(0)
    }

    @Test
    fun wordsDrawnAndTypedOneAfterTheOtherGetTheirSpaces() {
        val field = started()
        swipe("das")
        swipe("haus")
        assertEquals("das Haus", field.value)
        tap("key-i")
        tap("key-s")
        tap("key-t")
        assertEquals("das Haus ist", field.value, "a letter tapped after a drawn word begins the next")
        swipe("gut")
        assertEquals("das Haus ist gut", field.value, "and one drawn after a typed word too")
        tap("key-.")
        swipe("und")
        assertEquals("das Haus ist gut. und", field.value)
    }

    @Test
    fun capitalsAreThoseOfThePlace() {
        val field = started(capitals = Capitals.Sentences)
        swipe("heute")
        swipe("ist")
        tap("key-.")
        swipe("und")
        assertEquals("Heute ist. Und", field.value)
        tap("key-shift")
        swipe("gut")
        assertEquals("Heute ist. Und Gut", field.value, "a shift pressed for it")
        assertEquals(ShiftState.Off, model.shift)
        val loud = started()
        model.down(0, cells.getValue("key-shift").key, 0f, now)
        model.up(0)
        model.down(0, cells.getValue("key-shift").key, 0f, now + 100)
        model.up(0)
        now += 100
        swipe("gut")
        swipe("ist")
        assertEquals("GUT IST", loud.value, "locked")
    }

    @Test
    fun aBackspaceTakesTheWordBackWholeAndTheSameStrokeThenMeansAnother() {
        val field = started()
        swipe("ist")
        swipe("das")
        val others = model.suggestions.map { it.word }
        assertEquals("das", others.first())
        assertTrue("dass" in others, "the same stroke: $others")
        tap("key-backspace")
        assertEquals("ist ", field.value)
        swipe("das")
        assertEquals("ist dass", field.value)
        model.pick(model.suggestions.first { it.word == "das" })
        assertEquals("ist das ", field.value, "another picked for it")
        swipe("gut")
        assertEquals("ist das gut", field.value, "whose space is there already")
        tap("key-backspace")
        tap("key-.")
        assertEquals("ist das. ", field.value, "a sign goes before it")
    }

    @Test
    fun aThumbThatRollsOrTypesFastStillTypes() {
        val field = started()
        // A tap that slides over half a key.
        down(0, "key-h")
        val h = cells.getValue("key-h")
        model.move(0, h.x + 12f, h.y + 14f)
        model.up(0)
        // The next letters follow within a moment, each finger slipping a whole key.
        for (id in listOf("key-a", "key-u", "key-s")) {
            now += 90
            down(0, id)
            val at = cells.getValue(id)
            model.move(0, at.x + 38f, at.y)
            model.up(0)
        }
        assertEquals("haus", field.value)
        assertNull(model.swiping)
    }

    @Test
    fun aStrokeIsNoLongPressAndALongPressIsNoStroke() {
        val field = started()
        val a = cells.getValue("key-a")
        down(0, "key-a")
        clock.advance(400)
        assertTrue(model.alternates != null)
        model.move(0, a.x - 40f, a.y)
        assertNull(model.swiping, "the finger chooses among the accents")
        model.up(0)
        assertEquals("æ", field.value)
        // A slow finger, over half a second on its way out of the key.
        val slow = started()
        now += 1000
        down(0, "key-a")
        clock.advance(100)
        model.move(0, a.x + 17f, a.y - 10f)
        clock.advance(500)
        assertNull(model.alternates)
        val u = cells.getValue("key-u")
        val s = cells.getValue("key-s")
        for (step in 1..10) model.move(0, a.x + 17f + (u.x - a.x - 17f) * step / 10f, a.y - 10f + (u.y - a.y + 10f) * step / 10f)
        for (step in 1..10) model.move(0, u.x + (s.x - u.x) * step / 10f, u.y + (s.y - u.y) * step / 10f)
        assertEquals(0, model.swiping)
        model.up(0)
        assertEquals("aus", slow.value)
    }

    @Test
    fun theWordShowsWhileTheFingerIsOnItsWay() {
        val field = started()
        go("haus")
        clock.advance(80)
        assertEquals("Haus", model.suggestionsShown.first().word)
        assertEquals("h", field.value, "written only once the finger lifts")
        model.up(0)
        assertEquals("Haus", field.value)
        clock.advance(500)
        assertEquals("Haus", model.suggestionsShown.first().word)
        tap("key-space")
        // A finger that went on: the word changes on the way.
        go("das")
        clock.advance(80)
        assertEquals("das", model.suggestionsShown.first().word)
        model.cancel(0)
        clock.advance(500)
        assertEquals("Haus d", field.value)
        assertNull(model.swiping)
    }

    @Test
    fun aRareWordDrawnCleanlyIsNotTakenForAUsualOne() {
        model.wordLists = mapOf(KeyboardLanguage.German to WordList(listOf("können" to 190, "könnten" to 129, "konnten" to 150, "hast" to 160, "Gast" to 108, "hat" to 190)))
        for (word in listOf("könnten", "Gast", "können")) {
            val field = started()
            go(word.lowercase())
            model.up(0)
            assertEquals(word, field.value)
        }
    }

    @Test
    fun aWordOfTheOtherLanguageIsDrawnToo() {
        model.wordLists = mapOf(KeyboardLanguage.German to list, KeyboardLanguage.English to WordList(listOf("wit" to 110, "the" to 222, "are" to 200, "house" to 170, "out" to 190)))
        val field = started()
        for (word in listOf("das", "ist", "the", "wir")) swipe(word)
        assertEquals("das ist the wir", field.value, "\"wir\" and not \"wit\": German is written")
        model.bothLanguages = false
        val alone = started()
        swipe("the")
        assertTrue(alone.value != "the", alone.value)
    }

    @Test
    fun aWordCanBePickedWhileTheFingerDraws() {
        val field = started()
        tap("key-u"); tap("key-n"); tap("key-d")
        go("das")
        clock.advance(80)
        val dass = model.suggestionsShown.first { it.word == "dass" }
        model.pick(dass)
        assertEquals("und dass ", field.value)
        // The finger that drew goes on and lifts, and that writes nothing.
        val at = cells.getValue("key-p")
        model.move(0, at.x, at.y)
        clock.advance(200)
        model.up(0)
        clock.advance(500)
        assertEquals("und dass ", field.value)
        assertNull(model.swiping)
    }

    @Test
    fun anotherFingerEndsTheStroke() {
        val field = started()
        go("haus")
        assertEquals(0, model.swiping)
        down(1, "key-space")
        model.up(1)
        model.up(0)
        assertEquals("Haus ", field.value)
        go("gut")
        now += 20
        down(1, "key-i")
        // The first is no longer looked at.
        model.move(0, 0f, 0f)
        model.up(0)
        model.up(1)
        assertEquals("Haus gut i", field.value)
    }

    @Test
    fun onlyWhereWordsAreWrittenAndNotOnceSwitchedOff() {
        val mail = started(field = KeyboardField(FieldKind.Email, capitals = Capitals.None))
        swipe("haus")
        assertEquals("h", mail.value)
        model.swipes = false
        val field = started()
        swipe("haus")
        assertEquals("h", field.value)
        model.swipes = true
        // The system takes the touch, for its own gesture from the edge.
        go("gut")
        model.cancel(0)
        assertNull(model.swiping)
        assertEquals("hg", field.value, "the letter stays")
    }

    @Test
    fun wordsOfTheUserAreDrawnTooAndTheWordBeforeHelps() {
        val field = started()
        for (i in 0..1) {
            for (c in "zoran") tap("key-$c")
            tap("key-space")
        }
        assertEquals(listOf("zoran"), model.learnedWords)
        swipe("zoran")
        assertEquals("zoran zoran zoran", field.value)
        tap("key-space")
        assertEquals(listOf("zoran"), model.learnedWords)
        // "wir" and then "dass", though "das" is more usual.
        val pairs = started()
        for (i in 0..1) for (word in listOf("wir", "dass")) {
            for (c in word) tap("key-$c")
            tap("key-space")
        }
        swipe("wir")
        swipe("das")
        assertEquals("wir dass wir dass wir dass", pairs.value)
        // Not in a field that asked not to learn: it would show what was written elsewhere.
        val private = started(field = KeyboardField(capitals = Capitals.None, learns = false))
        swipe("wir")
        swipe("das")
        assertEquals("wir das", private.value)
    }

    @Test
    fun aSearchTakesDrawnWordsAndKeepsTheTypedOnes() {
        val search = KeyboardField(action = ActionKey.Search, capitals = Capitals.None, words = FieldWords.Offered)
        val field = started(field = search)
        swipe("haus")
        assertEquals("Haus", field.value)
        assertTrue(model.suggestions.isNotEmpty())
        // The word typed before a drawn one ends as it is, though it looks like a slip.
        val typed = started(field = search)
        for (c in "hsus") tap("key-$c")
        swipe("das")
        assertEquals("hsus das", typed.value)
        model.finish()
        assertEquals(0, model.learnedPairs)
        assertEquals(emptyList(), model.learnedWords)
    }

    @Test
    fun theTrailShowsInPlaceOfTheLetterWhileTheFingerDraws() {
        started()
        val host = HeadlessWindow(390, 400, clock = clock) { KeyboardView(model) }
        host.renderFrame()
        val h = host.boundsOf("key-h")
        host.window.touchDown(0, h.x + h.width / 2, h.y + h.height / 2, 0)
        host.renderFrame()
        assertEquals(2, host.find { it.text == "h" }.size, "a letter under the finger")
        var at = h
        for (id in listOf("key-a", "key-u", "key-s")) {
            val to = host.boundsOf(id)
            for (step in 1..6) host.window.touchMove(0, at.x + at.width / 2 + (to.x - at.x) * step / 6f, at.y + at.height / 2 + (to.y - at.y) * step / 6f, 8)
            host.advance(16)
            host.renderFrame()
            at = to
        }
        assertEquals(0, model.swiping)
        assertEquals(1, host.find { it.text == "h" }.size, "no letter, a trail")
        host.window.touchUp(0, at.x + at.width / 2, at.y + at.height / 2, 100)
        host.advance(400)
        host.renderFrame()
        assertEquals("Haus", model.composing)
        host.dispose()
    }

    /**
     * Draws words of the shipped lists as a hand might: movements that begin and end slowly, one
     * beginning before the last has ended (so that corners are cut), between places beside the
     * keys' middles, over a hand that shakes a little.
     */
    @Test
    fun mostWordsDrawnInAHurryAreFound() {
        for ((language, name) in listOf(KeyboardLanguage.German to "de", KeyboardLanguage.English to "en")) {
            val file = File("../keyboard-android/src/main/assets/keyboard/$name.txt")
            if (!file.exists()) return
            val list = WordList.parse(file.readText()).plus(EverydayWords.of(language))
            val keys = KeyNeighbours.of(language)
            val words = file.readLines().map { it.substringBefore('\t').lowercase() to it.substringAfter('\t').toInt() }
                .filter { (word, frequency) -> frequency > 60 && word.toSet().size >= 2 && word.all { keys.has(it) } }
            val sums = DoubleArray(words.size)
            var total = 0.0
            words.forEachIndexed { i, (_, frequency) -> total += 1.078.pow(frequency - 255); sums[i] = total }
            val random = Random(4)
            var first = 0
            var offered = 0
            repeat(500) {
                val word = words[sums.binarySearch(random.nextDouble() * total).let { if (it < 0) -it - 1 else it }.coerceAtMost(words.size - 1)].first
                val (stroke, begun) = drawn(word, keys, random)
                val found = list.swiped(SwipeCosts(stroke, keys, begun, keys.widthOf(begun) * WIDTH, HEIGHT), 8).map { it.word.lowercase() }.distinct()
                if (found.firstOrNull() == word) first++
                if (word in found.take(3)) offered++
            }
            assertTrue(first >= 450 && offered >= 480, "$name: $first of 500 found, $offered offered")
        }
    }

    /** The stroke for [word] beside the key it begins on, and that key. */
    private fun drawn(word: String, keys: KeyNeighbours, random: Random): Pair<Stroke, Char> {
        val aims = word.fold(emptyList<Char>()) { all, c -> if (all.lastOrNull() == c) all else all + c }.map {
            floatArrayOf(keys.columnOf(it) * WIDTH + random.nextGaussian().toFloat() * 0.35f * WIDTH, keys.rowOf(it) * HEIGHT + random.nextGaussian().toFloat() * 0.35f * WIDTH)
        }
        val begins = FloatArray(aims.size)
        val lasts = FloatArray(aims.size)
        var end = 0f
        for (i in 1 until aims.size) {
            val far = hypot(aims[i][0] - aims[i - 1][0], aims[i][1] - aims[i - 1][1]) / WIDTH
            lasts[i] = 90f + 65f * kotlin.math.ln(1f + far)
            begins[i] = if (i == 1) 0f else end - 0.4f * min(lasts[i], lasts[i - 1])
            end = begins[i] + lasts[i]
        }
        val stroke = Stroke()
        var begun = ' '
        var left = 0f
        var top = 0f
        var time = 0f
        while (time <= end) {
            var x = aims[0][0] + 2f * sin(time * 0.013f)
            var y = aims[0][1] + 2f * sin(time * 0.017f)
            for (i in 1 until aims.size) {
                val t = ((time - begins[i]) / lasts[i]).coerceIn(0f, 1f)
                val part = t * t * t * (10f - 15f * t + 6f * t * t)
                x += (aims[i][0] - aims[i - 1][0]) * part
                y += (aims[i][1] - aims[i - 1][1]) * part
            }
            if (time == 0f) {
                begun = (('a'..'z') + listOf('ä', 'ö', 'ü')).filter { keys.has(it) }
                    .minBy { max(abs(keys.columnOf(it) * WIDTH - x) - keys.widthOf(it) * WIDTH / 2f, abs(keys.rowOf(it) * HEIGHT - y) - HEIGHT / 2f) }
                left = keys.columnOf(begun) * WIDTH
                top = keys.rowOf(begun) * HEIGHT
                stroke.begin(x - left, y - top)
            } else {
                stroke.add(x - left, y - top)
            }
            time += 8f
        }
        return stroke to begun
    }

    private companion object {
        const val WIDTH = 35f
        const val HEIGHT = 56f
    }
}
