package dev.kpui.examples.keyboard

import java.io.File
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * W10 of APPS-ROADMAP.md: the whole word lists, kept as one run of letters, and what a space
 * leaves alone. A word that was typed right and comes out as another is worse than a slip that
 * stays, since nobody looks for it.
 */
class WordListTest {
    private fun WordList.completions(typed: String, limit: Int): List<String> = goingOn(typed, keys, 50).filter { it.cost == 0f }.take(limit).map { it.word }

    private val keys = KeyNeighbours.of(KeyboardLanguage.German)

    private fun real(): WordList? {
        val file = File("../keyboard-android/src/main/assets/keyboard/de.txt")
        return if (file.exists()) WordList.parse(file.readText()).plus(EverydayWords.of(KeyboardLanguage.German)) else null
    }

    /** Fingers in the middle of their keys, but [x] beside it on the letter at [index]. */
    private fun landings(length: Int, index: Int = 0, x: Float = 0f): List<Landing?> = List(length) { Landing(if (it == index) x else 0f, 0f, 35f, 56f) }

    /** What a space writes for [typed]. */
    private fun WordList.space(typed: String, landings: List<Landing?> = landings(typed.length)): String =
        correction(typed, corrections(typed, keys, 4, landings))?.word ?: typed

    @Test
    fun theWordsMayComeInAnyOrder() {
        val list = WordList.parse("und\t213\nUSB\t90\nHaus\t150\nfrage\t60\nabend\t70\nFrage\t120\nhausen\t80\n")
        assertEquals(7, list.size)
        assertEquals("USB", list.spelled("usb"))
        assertEquals("Haus", list.spelled("HAUS"))
        assertEquals(120, list.frequency("frage"), "the more usual of the two")
        assertEquals(-1, list.frequency("hau"))
        assertEquals(-1, list.frequency("zzz"))
        assertEquals(listOf("Haus", "hausen"), list.completions("ha", 3))
        assertEquals(listOf("hausen"), list.completions("Haus", 3), "longer than what is typed")
    }

    @Test
    fun wordsAddedStandBesideThoseOfTheListAndRaiseThem() {
        val list = WordList(listOf("abend" to 70, "und" to 213, "haus" to 40)).plus(listOf("Abend" to 120, "haus" to 120, "zack" to 120, "und" to 120))
        assertEquals(5, list.size, "haus and und were there")
        assertEquals("Abend", list.capitalFor("abend"), "hardly ever small")
        assertEquals(120, list.frequency("haus"))
        assertEquals(213, list.frequency("und"), "never made rarer")
        assertEquals(120, list.frequency("zack"))
        assertNull(WordList(listOf("frage" to 100, "Frage" to 120)).capitalFor("frage"), "both are usual")
    }

    /** The way through the list as through a tree finds what comparing every word finds. */
    @Test
    fun aCorrectionFindsWhatComparingEveryWordFinds() {
        val random = Random(3)
        val words = List(3000) { String(CharArray(2 + random.nextInt(5)) { "aesdrwäi'"[random.nextInt(9)] }) }.distinct()
        val list = WordList(words.map { it to 1 + random.nextInt(200) })
        repeat(300) {
            val typed = words[random.nextInt(words.size)].let { word -> if (word.length < 3) word else word.removeRange(1, 2) + "s" }
            val landings = if (it % 2 == 0) emptyList() else List(typed.length) { Landing(random.nextFloat() * 30f - 15f, random.nextFloat() * 40f - 20f, 35f, 56f) }
            val firsts = keys.near(typed[0]) + typed[0] + listOfNotNull(KeyNeighbours.dotted(typed[0]))
            val each = words.filter { word -> word[0] in firsts && word.length <= typed.length + 1 }
                .associateWith { word -> keys.distance(typed, word, WordList.MAX_COST, landings.takeIf { l -> l.isNotEmpty() }) }
                .filterValues { cost -> cost > 0f && cost <= WordList.MAX_COST }
            val found = list.corrections(typed, keys, 10_000, landings).associate { correction -> correction.word to correction.cost }
            assertEquals(each, found, typed)
        }
    }

    @Test
    fun aWordWithAnotherEndingIsNoSlip() {
        assertTrue(WordList.onlyEnding("tierischem", "tierischen"))
        assertTrue(WordList.onlyEnding("Meisterwerk", "Meisterwerke"))
        assertTrue(WordList.onlyEnding("plädiere", "plädierte"))
        assertTrue(!WordList.onlyEnding("tierischr", "tierische"), "no ending of any word")
        assertTrue(!WordList.onlyEnding("kommenn", "kommen"), "a finger that bounced")
        assertTrue(!WordList.onlyEnding("das", "dass"), "too short to tell")

        val list = WordList(listOf("tierischen" to 90, "Meisterwerke" to 80))
        assertEquals("tierischem", list.space("tierischem"))
        assertEquals("tierischen", list.space("tierischem", landings(10, 9, -17f)), "the finger was between m and n")
        assertEquals("tierischen", list.space("tierischwn"), "a slip before the ending is put right")
    }

    @Test
    fun aWordMadeOfTwoIsLeftAlone() {
        val words = listOf("Kinder" to 150, "Geld" to 140, "Schwester" to 110, "Liebling" to 95, "Platz" to 130)
        val list = WordList(words + listOf("Lieblingssatz" to 95, "Kinderheld" to 95))
        assertEquals("Lieblingsplatz", list.space("Lieblingsplatz"))
        assertEquals("kindergeld", list.space("kindergeld"))
        assertEquals("Kinderheld", WordList(listOf("Kinder" to 150, "Kinderheld" to 95)).space("kindergeld"), "Geld is not known here")
    }

    @Test
    fun aWordTheListHardlyKnowsGivesWayOnlyToAFarMoreUsualOne() {
        val list = WordList(listOf("und" to 213, "ind" to 50, "Job" to 66, "hob" to 113, "SAS" to 96, "das" to 195, "mir" to 125, "mit" to 198))
        assertEquals("und", list.space("ind", landings(3, 0, -8f)))
        assertEquals("job", list.space("job"))
        assertEquals("das", list.space("sas"), "typed small it is no abbreviation")
        assertEquals("SAS", list.space("SAS"))
        assertEquals("mir", list.space("mir", landings(3, 2, 17f)), "a common word is never changed")
    }

    @Test
    fun dotsAreLeftOutAndNeverTypedByAccident() {
        val list = WordList(listOf("müssen" to 150, "erkaltet" to 90))
        assertEquals("müssen", list.space("mussen"))
        assertEquals("erkältet", list.space("erkältet"))
    }

    /** Words LatinIME's list has beyond its 50,000 most usual, and forms and names it lacks. */
    @Test
    fun theRealListLeavesWhatWasTypedRight() {
        val list = real() ?: return
        assertTrue(list.size > 200_000, "${list.size} words")
        for (word in listOf("Minute", "Butter", "Waschmaschine", "wunderschön", "Flohmarkt", "überhaupt", "überwiesen")) {
            assertTrue(list.frequency(word) >= 0, word)
        }
        for (word in listOf("tierischem", "Schneeregen", "Zahnarzttermin", "Handyakku", "gegliederter", "Klassenfahrt", "Paketbote")) {
            assertEquals(word, list.space(word))
        }
        for ((typed, meant) in listOf("nivht" to "nicht", "hrute" to "heute", "strase" to "Straße", "vielleivht" to "vielleicht")) {
            assertEquals(meant, list.space(typed))
        }
    }

    @Test
    fun aWordIsFoundByItsBeginningThoughASlipIsInIt() {
        val list = WordList(listOf("travel" to 130, "treat" to 110, "train" to 125, "gravel" to 60, "wort" to 100))
        assertEquals("travel", list.goingOn("tra", keys, 3).first().word)
        assertEquals(listOf("travel"), list.goingOn("trsv", keys, 3).map { it.word }.take(1), "s for a")
        assertEquals("travel", list.goingOn("rtav", keys, 3).first().word, "two letters swapped")
        assertEquals("travel", list.goingOn("trve", keys, 3).first().word, "a letter left out")
        assertEquals("travel", list.goingOn("trsv", keys, 3, landings(4)).first().word, "though the finger was in the middle of its key")
        assertTrue(list.goingOn("wort", keys, 3).isEmpty(), "nothing goes on from it")
        assertTrue(list.goingOn("xyq", keys, 3).isEmpty())
        assertTrue(list.goingOn("", keys, 3).isEmpty())
    }

    @Test
    fun aWordOnlyKnownIsNeitherOfferedNorChanged() {
        val list = WordList(listOf("ficken" to 0, "flicken" to 90, "ecken" to 120, "after" to 0, "After" to 80, "fick" to 60))
        assertEquals("ficken", list.space("ficken"))
        assertEquals("flicken", list.space("flivken"))
        assertTrue("ficken" !in list.completions("fick", 5))
        assertTrue(list.corrections("fixken", keys, 5).none { it.word == "ficken" })
    }

    /** LatinIME marks some of the most usual words, for one of their meanings. */
    @Test
    fun theRealListHasItsUsualWords() {
        val list = real() ?: return
        for (word in listOf("kommen", "gekommen", "extrem", "böse", "reif", "weißer", "eindringen")) assertTrue(list.isOffered(word), word)
        assertEquals("kommen", list.space("kommwn"))
        assertEquals("gekommen", list.space("gelommen"))
        assertTrue("kommen" in list.completions("komm", 3), "${list.completions("komm", 3)}")
        val marked = "vergewaltigt"
        assertEquals(marked, list.space(marked))
        assertTrue(marked !in list.completions("vergewalt", 5))
    }

    /** "the" and "und" are in every other sentence, so what is near them was hardly meant as itself. */
    @Test
    fun aSlipOfAVeryCommonWordIsPutRightWhereverTheFingerWas() {
        val list = real() ?: return
        assertEquals("und", list.space("umd"))
        assertEquals("und", list.space("ind", landings(3, 0, -10f)))
        val english = english() ?: return
        val keys = KeyNeighbours.of(KeyboardLanguage.English)
        fun space(typed: String) = english.correction(typed, english.corrections(typed, keys, 4, landings(typed.length)))?.word ?: typed
        assertEquals("the", space("thr"))
        for ((typed, meant) in listOf("amd" to "and", "im" to "I'm")) {
            assertEquals(meant, space(typed), "LatinIME lists it as a slip, which is no word")
        }
        assertTrue(english.isOffered("config") && english.isOffered("hmm"))
    }

    /** A usual word gives way to one of the commonest alone, and only where the finger was beside its key. */
    @Test
    fun aUsualWordMayBeASlipOfAFarMoreCommonOne() {
        val list = real() ?: return
        // The r is to the left of the t.
        assertEquals("der", list.space("det", landings(3, 2, -14f)))
        assertEquals("det", list.space("det"), "in the middle of the t")
        assertEquals("det", list.correction("det", list.corrections("det", keys, 4))?.word ?: "det", "not known where")
        assertEquals("schon", list.space("schon", landings(5, 3, 14f)), "nor for dots left out")
        val message = "ich du wir mir dir mich dich uns nein dein deine tu hab wein fein feine such drin ohren komme sehe gehe halt " +
            "fast dank bier hunger müde wo wer schau ruf film auto haus kino foto"
        for (word in message.split(' ')) for (i in word.indices) for (x in listOf(-16f, 16f)) {
            assertEquals(word, list.space(word, landings(word.length, i, x)).lowercase(), "letter $i hit $x beside its middle")
        }
    }

    /**
     * LatinIME's German list is an encyclopedia's: the "di" of Italian names and the "do" of English titles
     * were among its commonest words, so "du" and "so" with one key missed stayed as they stood.
     */
    @Test
    fun theShortWordsOfNamesAndTitlesAreSlipsWhereTheFingerWasBesideTheKey() {
        val list = real() ?: return
        // The u is to the left of the i, the s of the d.
        assertEquals("du", list.space("di", landings(2, 1, -14f)))
        assertEquals("so", list.space("do", landings(2, 0, -14f)))
        assertEquals("den", list.space("sen", landings(3, 0, 14f)))
        for (word in listOf("di", "do", "de", "la", "and", "for", "one", "sen", "van", "Dr", "St", "new")) {
            assertEquals(word, list.space(word), "typed with care")
            assertEquals(word, list.correction(word, list.corrections(word, keys, 4))?.word ?: word, "not known where")
        }
        assertEquals("di", list.space("di", landings(2, 1, 14f)), "towards the o")
        // What is said is as usual as it was.
        for (word in listOf("na", "ne", "ha")) assertEquals(word, list.space(word, landings(2, 0, -14f)), word)
        assertEquals("och", list.space("och"))
        assertEquals("gender", list.space("gender"), "a word of today, which only read as \"gen\" and \"der\"")
        val english = english() ?: return
        val keys = KeyNeighbours.of(KeyboardLanguage.English)
        fun space(typed: String, x: Float) = english.correction(typed, english.corrections(typed, keys, 4, landings(typed.length, 1, x)))?.word ?: typed
        assertEquals("me", space("mr", -14f), "the e is to the left of the r")
        assertEquals("Mr", space("Mr", 0f))
        assertEquals("mr", space("mr", 0f))
    }

    @Test
    fun aWordThatMayBeAnothersSlipIsOfferedThatOne() {
        val list = WordList(listOf("schon" to 160, "schön" to 100, "det" to 95, "der" to 216, "den" to 90))
        assertEquals("schön", list.nearest("schon", list.corrections("schon", keys, 4))?.word)
        assertEquals("der", list.nearest("det", list.corrections("det", keys, 4, landings(3, 2, -10f)))?.word)
        assertNull(list.nearest("der", list.corrections("der", keys, 4, landings(3, 2, 16f))), "the more usual of the two")
    }

    private fun english(): WordList? {
        val file = File("../keyboard-android/src/main/assets/keyboard/en.txt")
        return if (file.exists()) WordList.parse(file.readText()).plus(EverydayWords.of(KeyboardLanguage.English)) else null
    }

    private fun WordList.isOffered(word: String) = frequency(word) > 0

    /** A key's handler may wait for the corrections (a space right after a letter): no frame's worth. */
    @Test
    fun theWholeListIsSearchedQuickly() {
        val list = real() ?: return
        val typed = listOf("straßenbahm", "s", "vielleivht", "geschwindigkeitd", "haud", "sch", "untersxhreiben", "einfsch")
        repeat(200) { list.corrections(typed[it % typed.size], keys, 4) }
        val times = List(400) {
            val started = System.nanoTime()
            assertNotNull(list.corrections(typed[it % typed.size], keys, 4))
            (System.nanoTime() - started) / 1e6
        }.sorted()
        assertTrue(times[times.size / 2] < 4.0, "half of them within ${times[times.size / 2]} ms")
    }

    @Test
    fun aListIsReadFromItsFile() {
        val list = WordList.parse("aber\t200\nÄpfel\t90\nHaus\t150\nhaus\t20\nUSB\t80\nWhatsApp\t70\n\nno frequency\nüber\t300")
        assertEquals(7, list.size, "a line without a tab is none")
        assertEquals(200, list.frequency("aber"))
        assertEquals("Äpfel", list.spelled("äpfel"))
        assertEquals("Haus", list.capitalFor("haus"), "the far more usual of the two")
        assertEquals("USB", list.spelled("usb"))
        assertEquals("WhatsApp", list.spelled("whatsapp"))
        assertEquals(255, list.frequency("über"), "no more than the scale has")
        assertEquals(0, WordList.parse("").size)
    }

    @Test
    fun wordsOfNowAndOfAustriaAreKnownBehindTheUsualOnes() {
        val file = File("../keyboard-android/src/main/assets/keyboard/de.txt")
        if (!file.exists()) return
        val list = WordList.parse(file.readText()).plus(EverydayWords.of(KeyboardLanguage.German))
        val keys = KeyNeighbours.of(KeyboardLanguage.German)
        fun put(typed: String) = list.capitalFor(typed) ?: list.correction(typed, list.corrections(typed, keys, 4))?.word ?: typed
        for (word in listOf("gecheckt", "mergen", "gehostet", "chillig", "gamen", "Billa", "Schulübung", "Eierschwammerl")) assertEquals(word, put(word.lowercase()))
        assertEquals("hatten", put("haten"), "still a slip, though some say it")
        assertEquals("Morgen", list.completions("morg", 3).first().replaceFirstChar { it.uppercaseChar() })
        assertTrue(list.frequency("checken") < list.frequency("schauen"))
    }

    /** LatinIME's German list is an encyclopedia's: what is only said was made into what it has. */
    @Test
    fun aSpokenWordTypedRightStays() {
        val list = real() ?: return
        for (word in listOf("geschmeckt", "leckeren", "geguckt", "konntest", "wurdest", "musstest", "solltet", "deins", "nennst", "eklig", "kapiert", "tippe", "boah", "draus", "angepisst", "scheisse")) {
            assertEquals(word, list.space(word, List(word.length) { Landing(0f, 0f, 35f, 56f) }), word)
        }
        assertEquals("Mikro", list.capitalFor("mikro"))
        assertEquals(0, list.frequency("beschissen"), "known, and never offered")
        assertEquals("Jacke", list.space("kacke"), "mostly a slip, and one nobody wants to have sent")
        assertEquals("nein", list.space("bein", landings(4, 0, 17f)), "the finger was between b and n")
    }
}
