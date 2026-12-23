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

/**
 * W10 of APPS-ROADMAP.md: a correction weighs where in its key the finger landed. A letter hit
 * at its edge was more likely meant as the one beside it than a letter hit in its middle, so
 * that slips are put right and a name typed with care is left as it is.
 */
class LandingTest {
    private val clock = VirtualClock()
    private val saved = Kpui.uiDispatcher

    init {
        Kpui.uiDispatcher = clock
    }

    @AfterTest
    fun restore() {
        Kpui.uiDispatcher = saved
    }

    private val keys = KeyNeighbours.of(KeyboardLanguage.German)

    /** Fingers in the middle of their keys, but [x] beside it on the letter at [index]. */
    private fun landings(length: Int, index: Int, x: Float): List<Landing?> = List(length) { Landing(if (it == index) x else 0f, 0f, 35f, 56f) }

    @Test
    fun aLetterHitAtItsEdgeIsNearerToTheOneBesideIt() {
        val edge = keys.distance("hsus", "haus", 1f, landings(4, 1, -17.5f))
        val middle = keys.distance("hsus", "haus", 1f, landings(4, 1, 0f))
        val away = keys.distance("hsus", "haus", 1f, landings(4, 1, 17.5f))
        assertTrue(edge < 0.3f && edge > KeyNeighbours.MARK_ONLY, "between a and s: $edge")
        assertTrue(middle in 0.5f..0.6f, "in the middle of s: $middle")
        assertTrue(away > middle, "at the far edge of s: $away")
        assertEquals(0.2f, keys.distance("mussen", "müssen", 1f, landings(6, 1, 0f)), 0.001f, "dots left out are no slip")
    }

    @Test
    fun theNeighboursAreThoseOfTheKeysAsTheyAreShown() {
        // Below the shift key's width, the y is under the s and the d, not under the a.
        assertTrue('d' in keys.near('y') && 'a' !in keys.near('y'), "${keys.near('y')}")
        assertTrue('h' in keys.near('v') && 'f' !in keys.near('v'), "${keys.near('v')}")
        val english = KeyNeighbours.of(KeyboardLanguage.English)
        assertTrue('s' in english.near('z') && 'g' in english.near('v'), "${english.near('z')} ${english.near('v')}")
    }

    @Test
    fun aLetterTooManyIsASlipOnlyBesideItsNeighbours() {
        assertEquals(0.8f, keys.distance("hsaus", "haus", 1f), 0.001f, "the s was brushed on the way to the a")
        assertEquals(1f, keys.distance("torben", "toren", 1f), 0.001f, "nothing near the b explains it")
        assertEquals(0.5f, keys.distance("hauus", "haus", 1f), 0.001f, "a finger that bounced")
    }

    @Test
    fun theKeysTellTheModelWhereTheFingerLanded() {
        val model = KeyboardModel()
        // Three letters: in so short a word only a cheap slip is corrected.
        model.wordLists = mapOf(KeyboardLanguage.German to WordList(listOf("das" to 130)))
        val host = HeadlessWindow(390, 400, clock = clock) { KeyboardView(model) }
        host.renderFrame()

        var now = 0L

        /** Types "das" with the a missed: the finger lands on the s, [side] of the way to its edge. */
        fun typed(side: Float): String {
            val field = FakeField()
            model.start(KeyboardField(capitals = Capitals.None, learns = false), field)
            host.renderFrame()
            for ((id, at) in listOf("key-d" to 0f, "key-s" to side, "key-s" to 0f, "key-space" to 0f)) {
                val cell = host.boundsOf(id)
                host.window.touchDown(0, cell.x + cell.width * (0.5f + at / 2f), cell.y + cell.height / 2f, now)
                host.window.touchUp(0, cell.x + cell.width * (0.5f + at / 2f), cell.y + cell.height / 2f, now)
                now += 100
                host.advance(100)
                host.renderFrame()
            }
            return field.value
        }
        assertEquals("das ", typed(-0.8f), "nearly on the a")
        assertEquals("dss ", typed(0f), "in the middle of the s: meant so")
        host.dispose()
    }

    @Test
    fun wordsTypedInAHurryComeOutRightMoreOftenAndNamesAreLeft() {
        val file = File("../keyboard-android/src/main/assets/keyboard/de.txt")
        if (!file.exists()) return
        val list = WordList.parse(file.readText()).plus(EverydayWords.of(KeyboardLanguage.German))
        val letters = "qwertzuiopüasdfghjklöäyxcvbnm"
        val words = file.readLines().sortedByDescending { it.substringAfter('\t').toInt() }.take(20000).map { it.substringBefore('\t').lowercase() }.filter { it.length >= 3 && it.all { c -> c in letters } }
        val names = listOf("torben", "zoran", "liesl", "beisl", "gradle", "matteo", "ylvi", "dunja", "azra", "emir", "lejla")
            .filter { list.frequency(it) < 0 }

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

        /** How many of [count] words come out as they were meant, typed with a thumb that scatters by [scatter]. */
        fun right(from: List<String>, count: Int, scatter: Float, told: Boolean): Int {
            val random = Random(5)
            val model = KeyboardModel()
            model.wordLists = mapOf(KeyboardLanguage.German to list)
            val space = model.rows.flatten().first { it.kind == KeyKind.Space }
            return (0 until count).count {
                val word = from[random.nextInt(from.size)]
                val field = FakeField()
                model.start(KeyboardField(capitals = Capitals.None, learns = false), field)
                for (char in word) {
                    val aim = places.getValue(char)
                    val x = aim.x + random.nextGaussian().toFloat() * scatter
                    val y = aim.y + random.nextGaussian().toFloat() * scatter
                    val hit = cells.minBy { maxOf(abs(it.x - x) - it.width / 2f, abs(it.y - y) - 28f) }
                    model.down(0, hit.key, x, 0, y, if (told) Landing(x - hit.x, y - hit.y, hit.width, 56f) else null)
                    model.up(0)
                }
                model.tap(space, 0)
                clock.advance(100)
                field.value.trim().lowercase() == word
            }
        }
        val told = right(words, 1000, 9f, told = true)
        val untold = right(words, 1000, 9f, told = false)
        // Some slips make another word the list has ("dank" is "sank"): those stay.
        assertTrue(told > untold && told >= 980, "words in a hurry: $told of 1000, $untold without the places")
        val care = right(names, 300, 5f, told = true)
        assertTrue(care >= 290, "names typed with care: $care of 300 left as they are")
    }
}
