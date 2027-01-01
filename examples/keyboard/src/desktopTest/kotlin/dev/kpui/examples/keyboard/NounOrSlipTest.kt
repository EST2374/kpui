package dev.kpui.examples.keyboard

import dev.kpui.*
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * W10 of APPS-ROADMAP.md: a noun typed small gets its capital and a word without its dots gets them,
 * and that was all the keyboard asked of a word it knows. Many of them are a far more usual word with
 * one key missed ("fass" is "dass", "gabe" is "habe"), and where the finger landed tells the two apart.
 */
class NounOrSlipTest {
    private val clock = VirtualClock()
    private val saved = Kpui.uiDispatcher

    init {
        Kpui.uiDispatcher = clock
    }

    @AfterTest
    fun restore() {
        Kpui.uiDispatcher = saved
    }

    private val words = WordList(
        listOf(
            "dass" to 179, "Fass" to 83, "habe" to 175, "Gabe" to 67, "gäbe" to 103, "warte" to 120, "Warze" to 48, "das" to 195, "saß" to 122,
            "ist" to 197, "Ost" to 112, "keine" to 162, "Leine" to 91, "und" to 213, "ein" to 200, "nicht" to 205, "Licht" to 118,
        ),
    )
    private val keys = KeyNeighbours.of(KeyboardLanguage.German)

    /**
     * Where the fingers landed that typed [typed] and meant [meant]: in the middle of each key that
     * is right, and on a key beside the one meant [inside] of the way from the edge between the two
     * to its own middle.
     */
    private fun landings(typed: String, meant: String = typed, inside: Float = 0f): List<Landing?> = typed.indices.map { i ->
        val hit = typed[i]
        val aim = meant[i]
        val width = keys.widthOf(hit) * 35f
        if (hit == aim) return@map Landing(0f, 0f, width, 56f)
        val dx = (keys.columnOf(aim) - keys.columnOf(hit)) * 35f
        val dy = (keys.rowOf(aim) - keys.rowOf(hit)) * 56f
        Landing(dx / 2f * (1f - inside), dy / 2f * (1f - inside), width, 56f)
    }

    private fun beside(typed: String, meant: String = typed, inside: Float = 0f) = words.beside(typed, keys, 4, landings(typed, meant, inside))?.word

    @Test
    fun aNounTypedSmallIsTheCommonWordWhoseKeyTheFingerWasAllButOn() {
        assertEquals("dass", beside("fass", "dass", 0.1f))
        assertEquals("habe", beside("gabe", "habe", 0.1f), "no \"gäbe\", which has only dots more")
        assertEquals("warte", beside("warze", "warte", 0.1f), "a word the list hardly sees gives way to a usual one")
    }

    @Test
    fun theNounStaysWhereTheFingerWasWellInsideItsKey() {
        assertNull(beside("fass"), "in the middle")
        assertNull(beside("fass", "dass", 0.3f), "5 px from the edge")
        assertNull(beside("gabe"))
        assertNull(words.beside("fass", keys, 4, emptyList()), "not known where")
        assertNull(words.beside("fass", keys, 4, listOf(null, null, null, null)), "not known where")
    }

    @Test
    fun aUsualNounGivesWayOnlyToOneOfTheCommonestWords() {
        assertNull(beside("leine", "keine", 0.1f), "\"keine\" is usual, not in every other sentence")
        assertNull(beside("ost", "ist", 0.1f), "common itself")
        assertNull(beside("licht", "nicht", 0.1f), "common itself")
    }

    @Test
    fun dotsLeftOutGiveWayToAFarMoreUsualWordAtTheEdge() {
        fun space(typed: String, meant: String = typed, inside: Float = 0f): String =
            landings(typed, meant, inside).let { words.correction(typed, words.corrections(typed, keys, 4, it))?.word ?: typed }
        // The d is to the right of the s.
        assertEquals("das", space("sas", "das", 0.1f))
        assertEquals("saß", space("sas"), "typed with care, an s for the ß")
        assertEquals("saß", space("sas", "das", 0.3f))
    }

    @Test
    fun aSpaceWritesTheWordThatWasMeant() {
        val model = KeyboardModel(SettingsStore.inMemory(), background = clock).also { it.wordLists = mapOf(KeyboardLanguage.German to words) }

        /** What stands in a field after [typed], which was meant as [meant], and a space. */
        fun type(typed: String, meant: String = typed, inside: Float = 0f): String {
            val field = FakeField()
            model.start(KeyboardField(capitals = Capitals.None), field)
            val places = landings(typed, meant, inside)
            typed.forEachIndexed { i, c ->
                model.down(0, model.rows.flatten().first { it.id == "key-$c" }, 0f, 0, 0f, places[i])
                model.up(0)
            }
            clock.advance(50)
            model.tap(model.rows.flatten().first { it.kind == KeyKind.Space }, 0)
            return field.value
        }
        assertEquals("dass ", type("fass", "dass", 0.1f))
        assertEquals("Fass ", type("fass"), "typed with care it is the noun")
        assertEquals("habe ", type("gabe", "habe", 0.1f))
        assertEquals("gäbe ", type("gabe"))
        assertEquals("Ost ", type("ost", "ist", 0.1f))

        // Taken back with the backspace, as any correction: what was typed stands again.
        val field = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), field)
        val places = landings("fass", "dass", 0.1f)
        "fass".forEachIndexed { i, c ->
            model.down(0, model.rows.flatten().first { it.id == "key-$c" }, 0f, 0, 0f, places[i])
            model.up(0)
        }
        clock.advance(50)
        assertEquals("dass", model.suggestions.first { it.corrects }.word, "shown before the space")
        model.tap(model.rows.flatten().first { it.kind == KeyKind.Space }, 0)
        model.tap(model.rows.flatten().first { it.kind == KeyKind.Backspace }, 0)
        assertEquals("fass", field.value)
    }

    /** The words of everyday messages that are a noun with one key missed. */
    @Test
    fun theRealListTellsTheNounFromTheSlip() {
        val file = File("../keyboard-android/src/main/assets/keyboard/de.txt")
        if (!file.exists()) return
        val list = WordList.parse(file.readText()).plus(EverydayWords.of(KeyboardLanguage.German))
        for ((typed, meant) in listOf("fass" to "dass", "gabe" to "habe", "warze" to "warte", "dor" to "dir", "gast" to "hast", "hut" to "gut", "nuss" to "muss")) {
            assertEquals(meant, list.beside(typed, keys, 4, landings(typed, meant, 0.1f))?.word, typed)
            assertNull(list.beside(typed, keys, 4, landings(typed)), "$typed in the middle of its keys")
        }
        for ((typed, meant) in listOf("ost" to "ist", "leine" to "keine", "licht" to "nicht")) {
            assertNull(list.beside(typed, keys, 4, landings(typed, meant, 0.1f)), typed)
        }
    }
}
