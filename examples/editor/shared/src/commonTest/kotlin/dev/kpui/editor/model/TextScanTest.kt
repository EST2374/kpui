package dev.kpui.editor.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** Finding a text without a regular expression, against what the regular expression finds. */
class TextScanTest {
    private fun byPattern(text: String, query: SearchQuery) = query.pattern!!.findAll(text).map { it.range }.filterNot { it.isEmpty() }.toList()

    @Test
    fun findsWhatARegularExpressionFinds() {
        val random = Random(7)
        // Few characters, so that much matches; one of them shares its last bits with the a.
        val letters = "aAbBkKsSäÄß_ 1²Ⅷ.\n(\u0161a"
        repeat(3000) {
            val text = CharArray(random.nextInt(40)) { letters[random.nextInt(letters.length)] }.concatToString()
            val wanted = CharArray(1 + random.nextInt(3)) { letters[random.nextInt(letters.length)] }.concatToString()
            for (matchCase in listOf(true, false)) for (wholeWord in listOf(true, false)) {
                val query = SearchQuery(wanted, matchCase, wholeWord)
                assertEquals(byPattern(text, query), query.findAll(text, 100), "'$wanted' in '$text', case $matchCase, word $wholeWord")
            }
        }
    }

    @Test
    fun lettersWithTheSameLowerCaseOneAreTheSame() {
        // As in Java's regular expressions; Kotlin/Native's tell them apart.
        assertEquals(listOf(0..0, 2..2, 4..4), SearchQuery("s").findAll("ſ S s", 10))
        assertEquals(listOf(0..0, 2..2, 4..4), SearchQuery("σ").findAll("ς Σ σ", 10))
        assertEquals(listOf(0..0), SearchQuery("K").findAll("\u212A", 10))
        assertEquals(listOf(0..0, 2..2, 4..4), SearchQuery("i").findAll("İ ı I", 10))
        assertEquals(listOf(0..7), SearchQuery("ISTANBUL").findAll("İstanbul", 10))
    }

    @Test
    fun wholeWordsOfAPatternAreTheSameToo() {
        val random = Random(8)
        for (source in listOf("a+", "a|ab", "b*", "^a", "a$", "\\w", "(a)(b)?", "(?<=a)b")) repeat(300) {
            val text = CharArray(random.nextInt(24)) { "aab_ \n"[random.nextInt(6)] }.concatToString()
            for (wholeWord in listOf(true, false)) {
                val query = SearchQuery(source, matchCase = true, wholeWord = wholeWord, regex = true)
                assertEquals(byPattern(text, query), query.findAll(text, 100), "$source in '$text', word $wholeWord")
            }
        }
    }

    @Test
    fun wholeWordsOfALongTextAreFoundAtOnce() {
        // Looking behind each character took Kotlin/Native minutes for this.
        val text = "word count counter\n".repeat(100_000)
        assertEquals(100_000, SearchQuery("count", wholeWord = true).findAll(text, Int.MAX_VALUE).size)
        assertEquals(100_000, SearchQuery("cou\\w+", wholeWord = true, regex = true).findAll(text, 100_000).size)
    }

    @Test
    fun aLongTextReadInPiecesHasTheSameMatches() {
        val border = 1 shl 18
        // One match ends at the border of the first two pieces, one lies over it, one starts at it; and words that only look whole there.
        for (shift in -4..1) {
            val text = "x".repeat(border + shift - 1) + " word words word" + "-".repeat(border) + "wordword aword word"
            val rope = Rope.of(text)
            for (whole in listOf(false, true)) for (wanted in listOf("word", "WORD", "s w", "dw")) {
                val query = SearchQuery(wanted, wholeWord = whole)
                assertEquals(query.findAll(text, 100), query.findAll(rope, 100), "$wanted at $shift, whole words: $whole")
                assertEquals(query.findAll(text, 2), query.findAll(rope, 2))
            }
        }
    }
}
