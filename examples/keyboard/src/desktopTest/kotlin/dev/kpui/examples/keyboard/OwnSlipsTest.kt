package dev.kpui.examples.keyboard

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import java.io.File
import java.util.Random
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** W10 of APPS-ROADMAP.md: the keyboard learns from the slips of the one who types on it. */
class OwnSlipsTest {
    private val clock = VirtualClock()
    private val saved = Kpui.uiDispatcher

    init {
        Kpui.uiDispatcher = clock
    }

    @AfterTest
    fun restore() {
        Kpui.uiDispatcher = saved
    }

    // "gbt" is a slip the list does not explain: the b is far from the u.
    private val words = WordList(listOf("gut" to 200, "das" to 220, "dank" to 190, "sank" to 90, "ist" to 210, "haus" to 200, "hause" to 180))
    private val settings = SettingsStore.inMemory()
    private val model = keyboard()

    private fun keyboard() = KeyboardModel(settings).also { it.wordLists = mapOf(KeyboardLanguage.German to words) }

    private fun started(field: KeyboardField = KeyboardField(capitals = Capitals.None), on: KeyboardModel = model) =
        FakeField().also { on.start(field, it) }

    private fun tap(id: String, on: KeyboardModel = model) = on.tap(on.rows.flatten().first { it.id == id }, 0)

    /** Types [text]; `<` is the backspace. */
    private fun type(text: String, on: KeyboardModel = model) {
        for (c in text) {
            tap(if (c == ' ') "key-space" else if (c == '<') "key-backspace" else "key-$c", on)
            clock.advance(100)
        }
    }

    @Test
    fun aSlipPutRightByHandIsOfferedAndThenPutRight() {
        val field = started()
        type("gbt ")
        assertEquals("gbt ", field.value, "nothing explains it")
        // The space deleted and the word typed again.
        type("<<<ut ")
        assertEquals("gut ", field.value)
        assertEquals(listOf(OwnSlip("gbt", "gut", sure = false)), model.ownSlips)
        assertTrue("gbt" !in model.learnedWords, "nor is it a word of the user's any more")
        type("gbt")
        assertTrue(model.suggestions.any { it.word == "gut" } && model.suggestions.none { it.corrects }, "offered: ${model.suggestions}")
        // Noticed within the word this time.
        type("<<ut gbt")
        assertEquals(Suggestion("gut", corrects = true), model.suggestions.first())
        type(" ")
        assertEquals("gut gut gut ", field.value)
        // Another keyboard on the same phone knows it too.
        val later = keyboard()
        val again = started(on = later)
        type("gbt ", later)
        assertEquals("gut ", again.value)
    }

    @Test
    fun aWordPickedForASlipTeachesItToo() {
        val field = started()
        type("dnak")
        model.pick(Suggestion("dank"))
        assertEquals("dank ", field.value)
        assertEquals("dank", model.ownSlips.single().meant)
        type("huas")
        model.pick(Suggestion("haus"))
        assertEquals(2, model.ownSlips.size)
        // A longer word picked is no slip.
        type("hau")
        model.pick(model.suggestions.first { it.word == "haus" })
        assertEquals(2, model.ownSlips.size)
    }

    @Test
    fun aLetterThatCameTooLateIsASlip() {
        model.wordLists = mapOf(KeyboardLanguage.German to WordList(listOf("nicht" to 210, "recht" to 180)))
        val field = started()
        repeat(2) { type("nchit<<<<icht ") }
        type("nchit ")
        assertEquals("nicht nicht nicht ", field.value)
    }

    @Test
    fun aChangeOfMindIsNoSlip() {
        started()
        type("hause< ")
        type("haus<<<<gut ")
        type("das<<<<dank ")
        type("haus<<<<hause ")
        assertEquals(emptyList(), model.ownSlips)
    }

    @Test
    fun aUsualWordIsOnlyOfferedTheOther() {
        val field = started()
        repeat(3) { type("sank<<<<dank ") }
        assertTrue(model.ownSlips.single().sure)
        type("sank")
        assertEquals(listOf("sank", "dank"), model.suggestions.map { it.word }.take(2))
        type(" ")
        assertTrue(field.value.endsWith("sank "), "a word of its own: ${field.value}")
    }

    @Test
    fun takenBackASlipIsForgotten() {
        val field = started()
        repeat(2) { type("gbt<<ut ") }
        type("gbt ")
        assertEquals("gut gut gut ", field.value)
        type("<")
        assertEquals("gut gut gbt", field.value)
        assertEquals(emptyList(), model.ownSlips)
        type(" gbt ")
        assertEquals("gut gut gbt gbt ", field.value)
    }

    @Test
    fun privateFieldsAndTheSwitchTeachNothing() {
        started(KeyboardField(capitals = Capitals.None, learns = false))
        repeat(2) { type("gbt<<ut ") }
        assertEquals(emptyList(), model.ownSlips)
        started()
        model.learnsSlips = false
        repeat(2) { type("gbt<<ut ") }
        assertEquals(emptyList(), model.ownSlips)
        model.learnsSlips = true
        repeat(2) { type("gbt<<ut ") }
        model.learnsSlips = false
        type("gbt")
        assertTrue(model.suggestions.none { it.corrects }, "nor are those learned used: ${model.suggestions}")
    }

    @Test
    fun theSettingsShowTheSlipsAndForgetThem() {
        started()
        repeat(2) { type("gbt<<ut ") }
        type("dnak<<<ank ")
        // High enough for the whole page in a wide font too, whose texts take more lines.
        val host = HeadlessWindow(390, 2400, clock = clock) { KeyboardSettingsView(model) }
        host.renderFrame()
        assertTrue(host.find { it.text == "gbt \u2192 gut" }.isNotEmpty())
        host.click("forget-slip-gbt")
        host.renderFrame()
        assertEquals(listOf("dnak"), model.ownSlips.map { it.typed })
        assertTrue(host.find { it.text == "gbt \u2192 gut" }.isEmpty())
        host.click("forget-all")
        host.renderFrame()
        host.click("confirm-action")
        host.renderFrame()
        assertTrue(model.ownSlips.isEmpty() && settings.lines("keyboard.slips").isEmpty() && settings.lines("keyboard.thumbs").isEmpty())
        host.dispose()
    }

    @Test
    fun theThumbsPlacesAreKeptAndJudgedBy() {
        val thumbs = ThumbPlaces(settings)
        val keys = KeyNeighbours.of(KeyboardLanguage.German, thumbs)
        fun landings(x: Float) = List(4) { Landing(x, 0f, 35f, 56f) }
        val before = keys.distance("hsus", "haus", 1f, landings(8f))
        // This user hits every key 8 px right of its middle.
        repeat(100) { keys.learn("haus", "haus", landings(8f)) }
        thumbs.save()
        assertEquals(8f / 35f, ThumbPlaces(settings).right, 0.03f)
        val after = KeyNeighbours.of(KeyboardLanguage.German, ThumbPlaces(settings)).distance("hsus", "haus", 1f, landings(8f))
        assertTrue(before > after + 0.05f, "the s in its usual place is no nearer to the a than one in the middle: $before, $after")
        assertEquals(KeyNeighbours.of(KeyboardLanguage.German).distance("hsus", "haus", 1f, landings(0f)), after, 0.05f)
    }

    @Test
    fun thumbsPlacesThatAreNoneAreNotReadAndTypingGoesOn() {
        // A count below nought, one of nought, places far outside any key, a count that cannot grow.
        val kept = listOf("-1\t-1\t120\t-80", "97\t-1\t5\t34", "101\t0\t20\t20", "104\t50\t2000000000\t-2000000000", "115\t2147483647\t100\t100", "x\t\t\t", "97\t3")
        settings.setLines("keyboard.thumbs", kept)
        val thumbs = ThumbPlaces(settings)
        assertEquals(0, thumbs.letters, "what was counted below nought letters is not kept")
        assertEquals(0f, thumbs.right)
        assertTrue(thumbs.rightOn('h') <= 0.35f && thumbs.belowOn('h') >= -0.35f, "${thumbs.rightOn('h')}, ${thumbs.belowOn('h')}")
        val keys = KeyNeighbours.of(KeyboardLanguage.German, thumbs)
        repeat(60) { keys.learn("haes", "haes", List(4) { Landing(8f, 0f, 35f, 56f) }) }
        thumbs.save()
        val written = settings.lines("keyboard.thumbs")
        assertTrue(written.size == 5 && written.all { line -> line.split('\t').size == 4 && line.split('\t').all { it.toIntOrNull() != null } }, "$written")
        val again = ThumbPlaces(settings)
        assertEquals(240, again.letters)
        assertEquals(8f / 35f, again.rightOn('a'), 0.03f)
        assertTrue(again.rightOn('s') in 0.1f..0.35f, "the s is counted on from the most that is kept: ${again.rightOn('s')}")
    }

    @Test
    fun aPlaceOfAllThumbsFarOutsideAKeyIsNotBelieved() {
        settings.setLines("keyboard.thumbs", listOf("-1\t500\t2000000000\t-2000000000"))
        val thumbs = ThumbPlaces(settings)
        assertTrue(thumbs.right in 0f..2f && thumbs.below in -2f..0f, "${thumbs.right}, ${thumbs.below}")
        assertEquals(0.35f, thumbs.rightOn('a'))
    }

    @Test
    fun swappedAndOtherLettersSayNothingOfTheThumbs() {
        val thumbs = ThumbPlaces()
        val keys = KeyNeighbours.of(KeyboardLanguage.German, thumbs)
        val middle = { count: Int -> List(count) { Landing(0f, 0f, 35f, 56f) } }
        keys.learn("dsa", "das", middle(3))
        keys.learn("haus", "maus", middle(4))
        keys.learn("hau", "haus", middle(3))
        assertEquals(0, thumbs.letters)
        keys.learn("hsus", "haus", middle(4))
        assertEquals(4, thumbs.letters)
        assertTrue(thumbs.rightOn('a') > thumbs.rightOn('h'), "the a was missed to the right")
    }

    @Test
    fun aThumbThatLandsBesideTheKeysIsUnderstoodBetterOnceItIsKnown() {
        val file = File("../keyboard-android/src/main/assets/keyboard/de.txt")
        if (!file.exists()) return
        val list = WordList.parse(file.readText()).plus(EverydayWords.of(KeyboardLanguage.German))
        val letters = "qwertzuiopüasdfghjklöäyxcvbnm"
        val usual = file.readLines().sortedByDescending { it.substringAfter('\t').toInt() }.take(20000).map { it.substringBefore('\t').lowercase() }
            .filter { it.length >= 3 && it.all { c -> c in letters } }

        class Cell(val key: Key, val x: Float, val y: Float, val width: Float)
        val cells = ArrayList<Cell>()
        keyRows(Layer.Letters, KeyboardLanguage.German, KeyboardField(), numberRow = false).take(3).forEachIndexed { r, row ->
            val scale = 386f / row.sumOf { it.width.toDouble() }.toFloat()
            var left = 0f
            for (key in row) {
                if (key.kind == KeyKind.Char) cells += Cell(key, left + key.width * scale / 2f, r * 56f + 28f, key.width * scale)
                left += key.width * scale
            }
        }
        val places = cells.associateBy { it.key.text[0] }

        /** How many of [count] words come out wrong, typed by a thumb that scatters by [scatter] and lands [right] and [below] of the keys. */
        fun KeyboardModel.wrong(seed: Long, count: Int, scatter: Float, right: Float, below: Float, learns: Boolean): Int {
            val random = Random(seed)
            val space = rows.flatten().first { it.kind == KeyKind.Space }
            return (0 until count).count {
                val word = usual[random.nextInt(usual.size)]
                val field = FakeField()
                start(KeyboardField(capitals = Capitals.None, learns = learns), field)
                for (char in word) {
                    val aim = places.getValue(char)
                    val x = aim.x + right + random.nextGaussian().toFloat() * scatter
                    val y = aim.y + below + random.nextGaussian().toFloat() * scatter
                    val hit = cells.minBy { maxOf(abs(it.x - x) - it.width / 2f, abs(it.y - y) - 28f) }
                    down(0, hit.key, x, 0, y, Landing(x - hit.x, y - hit.y, hit.width, 56f))
                    up(0)
                }
                tap(space, 0)
                clock.advance(50)
                field.value.trim().lowercase() != word
            }
        }

        /** The same of 2,000 words, by a keyboard that has seen [typed] words of this user before. */
        fun after(typed: Int, right: Float, below: Float): Int {
            val keyboard = KeyboardModel()
            keyboard.wordLists = mapOf(KeyboardLanguage.German to list)
            keyboard.wrong(1, typed, 8f, right, below, learns = true)
            return keyboard.wrong(2, 2000, 8f, right, below, learns = false)
        }
        // 6 px to the right and 8 low, on keys 35 px wide.
        val before = after(0, 6f, 8f)
        val learned = after(50, 6f, 8f)
        // 32 and 21. They were 66 and 34 before long words with several slips were put right, which
        // such a thumb makes most of ([WordList.slipped]): less is left for knowing it.
        assertTrue(learned < before * 0.75f, "wrong words of 2000: $before, and $learned once the thumb is known")
        val straight = after(0, 0f, 0f)
        val known = after(200, 0f, 0f)
        assertTrue(known <= straight + 3, "a thumb that hits the middle loses nothing: $straight, $known")
    }
}
