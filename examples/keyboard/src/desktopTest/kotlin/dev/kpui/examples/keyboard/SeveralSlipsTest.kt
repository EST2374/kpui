package dev.kpui.examples.keyboard

import dev.kpui.*
import java.io.File
import java.util.Random
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * W10 of APPS-ROADMAP.md: thumbs in a hurry miss every fifth key, so a long word often has three
 * letters of the keys beside. No single slip explains it, and it was left as it stood
 * ("schilsrneut"). Where the fingers landed tells such a word from one the list lacks.
 */
class SeveralSlipsTest {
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
            "Schularbeit" to 100, "Schule" to 150, "eigentlich" to 150, "angekommen" to 120, "angenommen" to 125, "Zeitung" to 130,
            "verstehen" to 140, "versteht" to 120, "das" to 215, "ist" to 220, "die" to 225, "Winter" to 124, "Jacke" to 79, "Abend" to 130,
        ),
    )
    private val keys = KeyNeighbours.of(KeyboardLanguage.German)

    /**
     * Where the fingers landed that typed [typed] and meant [meant]: in the middle of each key
     * that is right, and on a key beside the one meant [inside] of the way from the edge between
     * the two to its own middle.
     */
    private fun landings(typed: String, meant: String, inside: Float): List<Landing?> = typed.indices.map { i ->
        val hit = typed[i]
        val aim = meant[i]
        val width = keys.widthOf(hit) * 35f
        if (hit == aim) return@map Landing(0f, 0f, width, 56f)
        val dx = (keys.columnOf(aim) - keys.columnOf(hit)) * 35f
        val dy = (keys.rowOf(aim) - keys.rowOf(hit)) * 56f
        Landing(dx / 2f * (1f - inside), dy / 2f * (1f - inside), width, 56f)
    }

    private fun centred(typed: String): List<Landing?> = landings(typed, typed, 0f)

    @Test
    fun severalLettersOfTheKeysBesideArePutRight() {
        assertEquals("Schularbeit", words.slipped("schilsrneut", keys, landings("schilsrneut", "schularbeit", 0.2f))?.word, "four of eleven")
        assertEquals("Schule", words.slipped("dxhile", keys, landings("dxhile", "schule", 0.2f))?.word, "three of six")
        assertEquals("eigentlich", words.slipped("eogemzlich", keys, landings("eogemzlich", "eigentlich", 0.3f))?.word)
        assertEquals("Zeitung", words.slipped("ueogung", keys, landings("ueogung", "zeitung", 0.2f))?.word)
        // What a single slip explains is the business of the corrections, which weigh more than this does.
        assertNull(words.slipped("schuke", keys, landings("schuke", "schule", 0.2f)), "one letter")
        assertEquals("Schule", words.correction("schuke", words.corrections("schuke", keys, 4, landings("schuke", "schule", 0.2f)))?.word)
    }

    @Test
    fun aWordTheListLacksStaysWhereItsLettersWereHit() {
        // The same letters, each hit in its key's middle: somebody's name, or a word of another language.
        for (typed in listOf("schilsrneut", "dxhile", "eogemzlich", "ueogung")) assertNull(words.slipped(typed, keys, centred(typed)), typed)
        // Hit beyond the middle of the keys beside, all of them: no thumb scatters so far three times in a word.
        assertNull(words.slipped("dxhile", keys, landings("dxhile", "schule", 1.2f)))
        // One far and two near are three slips still.
        val mixed = landings("dxhile", "schule", 0.1f).toMutableList().also { it[0] = landings("dxhile", "schule", 0.9f)[0] }
        assertEquals("Schule", words.slipped("dxhile", keys, mixed)?.word)
    }

    @Test
    fun nothingIsGuessedWhereItIsNotKnownWhereTheFingersLanded() {
        assertNull(words.slipped("schilsrneut", keys, emptyList()))
        assertNull(words.slipped("schilsrneut", keys, List(11) { null }))
        // A word taken up again: only the letters typed since have their places.
        val half = landings("schilsrneut", "schularbeit", 0.2f).mapIndexed { i, landing -> landing.takeIf { i >= 6 } }
        assertNull(words.slipped("schilsrneut", keys, half), "the i and the s were typed before")
    }

    @Test
    fun twoWordsAsNearLeaveItAsItWasTyped() {
        val typed = "angrnommrm"
        // The n hit at its edge to the k: it may have been either, and "angenommen" has one slip less.
        assertNull(words.slipped(typed, keys, landings(typed, "angekommen", 0.05f)), "\"angekommen\" was meant")
        // Hit in its middle, the n was meant.
        assertEquals("angenommen", words.slipped(typed, keys, landings(typed, "angenommen", 0.1f))?.word)
        val one = WordList(listOf("angekommen" to 120))
        assertEquals("angekommen", one.slipped("angrjommrm", keys, landings("angrjommrm", "angekommen", 0.2f))?.word)
    }

    @Test
    fun endingsAndCompoundsAreNoSlips() {
        // The list lacks many forms of a word: "verstehst" is none of these two with slips.
        assertNull(words.slipped("verstehst", keys, landings("verstehst", "verstehen", 0.2f)))
        // What reads as words put together is right as it stands.
        assertNull(words.slipped("winterjacke", keys, centred("winterjacke")))
        assertNull(words.slipped("schule", keys, centred("schule")), "a word of the list")
        assertNull(words.slipped("abemd", keys, landings("abemd", "abend", 0.1f)), "too short for several slips")
    }

    @Test
    fun aSpaceWritesTheWordThatWasMeant() {
        val model = KeyboardModel(SettingsStore.inMemory(), background = clock).also { it.wordLists = mapOf(KeyboardLanguage.German to words) }
        val field = FakeField()

        /** Types [typed], which was meant as [meant], and a space. */
        fun type(typed: String, meant: String, inside: Float) {
            val places = landings(typed, meant, inside)
            typed.forEachIndexed { i, c ->
                model.down(0, model.rows.flatten().first { it.id == "key-$c" }, 0f, 0, 0f, places[i])
                model.up(0)
            }
            clock.advance(50)
        }
        model.start(KeyboardField(capitals = Capitals.None), field)
        type("schilsrneut", "schularbeit", 0.2f)
        assertEquals("Schularbeit", model.suggestions.first { it.corrects }.word, "shown before the space")
        model.tap(model.rows.flatten().first { it.kind == KeyKind.Space }, 0)
        assertEquals("Schularbeit ", field.value)
        // Taken back with the backspace, as any correction: what was typed stands again.
        model.tap(model.rows.flatten().first { it.kind == KeyKind.Backspace }, 0)
        assertEquals("schilsrneut", field.value)

        val name = FakeField()
        model.start(KeyboardField(capitals = Capitals.None), name)
        type("dxhile", "dxhile", 0f)
        model.tap(model.rows.flatten().first { it.kind == KeyKind.Space }, 0)
        assertEquals("dxhile ", name.value, "typed with care")
    }

    /** Usual words typed by thumbs that scatter: more of the long ones come out right, and words the list lacks stay. */
    @Test
    fun theRealListPutsRightWhatAHurryMadeOfLongWords() {
        val file = File("../keyboard-android/src/main/assets/keyboard/de.txt")
        if (!file.exists()) return
        val list = WordList.parse(file.readText()).plus(EverydayWords.of(KeyboardLanguage.German))
        val letters = "qwertzuiopüasdfghjklöäyxcvbnm"
        val usual = file.readLines().sortedByDescending { it.substringAfter('\t').toInt() }.take(8000).map { it.substringBefore('\t').lowercase() }
            .filter { it.length >= 6 && it.all { c -> c in letters } }
        val lacked = listOf(
            "schweinsteiger", "böhmermann", "dschungelcamp", "blockchain", "masterarbeit", "energiewende", "crowdfunding", "liveticker",
            "bitcoin", "huawei", "nutella", "tumblr", "zschäpe", "gronkh", "kollegah", "carsharing", "möchtegern", "wikileaks", "erdogan",
            "leiwandes", "hawara", "oida", "minecraft", "fortnite", "bereal", "snapchat", "duolingo", "pikachu", "zendaya", "mbappé",
        ).filter { it.length >= 6 && it.all { c -> c in letters } && list.frequency(it) < 0 }

        /** [word] as a thumb types it that scatters by 11 px around a little right of and below each key's middle. */
        fun type(word: String, random: Random): Pair<String, List<Landing?>> {
            val typed = StringBuilder()
            val places = ArrayList<Landing?>()
            for (c in word) {
                val x = keys.columnOf(c) * 35f + 3f + random.nextGaussian().toFloat() * 11f
                val y = keys.rowOf(c) * 56f + 4f + random.nextGaussian().toFloat() * 11f
                val hit = letters.minBy { maxOf(abs(keys.columnOf(it) * 35f - x) - keys.widthOf(it) * 17.5f, abs(keys.rowOf(it) * 56f - y) - 28f) }
                typed.append(hit)
                places += Landing(x - keys.columnOf(hit) * 35f, y - keys.rowOf(hit) * 56f, keys.widthOf(hit) * 35f, 56f)
            }
            return typed.toString() to places
        }

        /** What a space writes, with [slipped] or without. */
        fun space(typed: String, places: List<Landing?>, several: Boolean): String {
            if (list.frequency(typed) >= 0) return typed
            return list.correction(typed, list.corrections(typed, keys, 4, places))?.word ?: (if (several) list.slipped(typed, keys, places)?.word else null) ?: typed
        }
        val random = Random(11)
        var before = 0
        var after = 0
        var other = 0
        var slips = 0
        repeat(4000) {
            val word = usual[random.nextInt(usual.size)]
            val (typed, places) = type(word, random)
            if (typed == word) return@repeat
            slips++
            if (space(typed, places, several = false).equals(word, ignoreCase = true)) before++
            val now = space(typed, places, several = true)
            if (now.equals(word, ignoreCase = true)) after++ else if (!now.equals(typed, ignoreCase = true) && space(typed, places, several = false).equals(typed, ignoreCase = true)) other++
        }
        // Of 2,739 words with a slip 2,310 came out right, and 2,606 do now; none became another word.
        assertTrue(after >= before + slips / 20, "of $slips words with a slip $before came out right and $after do now")
        assertTrue(other * 100 <= after - before, "$other became another word, for ${after - before} put right")

        var changed = 0
        var right = 0
        repeat(3000) {
            val word = lacked[random.nextInt(lacked.size)]
            val (typed, places) = type(word, random)
            if (typed != word) return@repeat
            right++
            if (list.slipped(typed, keys, places) != null) changed++
        }
        assertTrue(right > 300, "$right typed right")
        assertEquals(0, changed, "of $right words the list lacks, typed right")
    }
}
