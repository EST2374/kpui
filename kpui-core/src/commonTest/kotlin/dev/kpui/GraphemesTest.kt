package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Where one character ends, as a reader counts them: a case for every rule of [Graphemes]. The
 * whole of Unicode's own list (GraphemeBreakTest.txt) was run against it when the table was made.
 */
class GraphemesTest {
    /** [text] cut at every boundary. */
    private fun parts(text: String): List<String> {
        val parts = ArrayList<String>()
        var at = 0
        while (at < text.length) {
            val next = Graphemes.next(text, at)
            parts.add(text.substring(at, next))
            at = next
        }
        return parts
    }

    /** How many `Char`s each character of [text] takes. */
    private fun lengths(text: String) = parts(text).map { it.length }

    @Test
    fun plainLettersAreOneCharacterEach() {
        assertEquals(listOf(1, 1, 1, 1, 1), lengths("hello"))
        assertEquals(listOf(1, 1, 1, 1), lengths("häß€"))
        assertEquals(listOf(1, 1, 1), lengths("日本語"))
        assertEquals(listOf(1, 1, 1), lengths("שלם"))
        assertEquals(emptyList(), lengths(""))
        assertTrue(Graphemes.isBoundary("", 0))
        assertTrue(Graphemes.isBoundary("ab", 1))
    }

    @Test
    fun anAccentBelongsToItsLetter() {
        // "e" with a combining acute, then "x".
        assertEquals(listOf("e\u0301", "x"), parts("e\u0301x"))
        // Two marks on one letter, as Vietnamese writes them when decomposed.
        assertEquals(listOf(3, 1), lengths("a\u0302\u0301n"))
        // Hebrew with a vowel point, Arabic with a fatha.
        assertEquals(listOf(2, 1), lengths("\u05D1\u05B8\u05D0"))
        assertEquals(listOf(2, 1), lengths("\u0633\u064E\u0644"))
        // A mark at the start of a text has no letter and stands alone.
        assertEquals(listOf(1, 1), lengths("\u0301a"))
        assertFalse(Graphemes.isBoundary("e\u0301", 1))
    }

    @Test
    fun aLineBreakOfTwoCharactersIsOne() {
        assertEquals(listOf("a", "\r\n", "b"), parts("a\r\nb"))
        // The other way round they are two, and nothing joins on to a line break.
        assertEquals(listOf(1, 1), lengths("\n\r"))
        assertEquals(listOf(1, 1, 1), lengths("a\n\u0301"))
    }

    @Test
    fun anEmojiIsOneCharacterHoweverManyCodePoints() {
        assertEquals(listOf(1, 2, 1), lengths("a😀b"))
        // A thumb and its skin tone.
        assertEquals(listOf(4), lengths("👍🏽"))
        // A heart that a variation selector makes red.
        assertEquals(listOf(2), lengths("❤\uFE0F"))
        // Man, woman, girl and boy, joined by three zero-width joiners.
        assertEquals(listOf(11), lengths("👨\u200D👩\u200D👧\u200D👦"))
        // A woman with a skin tone and a laptop.
        assertEquals(listOf(7), lengths("👩🏻\u200D💻"))
        // A digit, a variation selector and the keycap around them.
        assertEquals(listOf(3, 1), lengths("1\uFE0F\u20E3x"))
        // Two emoji next to each other stay two.
        assertEquals(listOf(2, 2), lengths("😀😀"))
    }

    @Test
    fun aJoinerJoinsOnlyPictographs() {
        // Between letters it belongs to the first and joins nothing.
        assertEquals(listOf("a\u200D", "b"), parts("a\u200Db"))
        // After a letter, before an emoji: the same.
        assertEquals(listOf(2, 2), lengths("a\u200D😀"))
        // A joiner at the end of an emoji with nothing after it.
        assertEquals(listOf(3), lengths("😀\u200D"))
    }

    @Test
    fun flagsAreTwoRegionalLettersEach() {
        // Austria, Germany.
        assertEquals(listOf(4, 4), lengths("🇦🇹🇩🇪"))
        // A third letter without a partner stands alone, after the pair before it.
        assertEquals(listOf(4, 2), lengths("🇦🇹🇩"))
        assertEquals(listOf(1, 4, 2, 1), lengths("a🇦🇹🇩b"))
        // Scotland: a black flag, five tag letters and the tag that ends them.
        assertEquals(listOf(14), lengths("🏴\uDB40\uDC67\uDB40\uDC62\uDB40\uDC73\uDB40\uDC63\uDB40\uDC74\uDB40\uDC7F"))
    }

    @Test
    fun hangulSyllablesWrittenAsJamoAreOne() {
        // Leading consonant, vowel, trailing consonant.
        assertEquals(listOf(3), lengths("\u1100\u1161\u11A8"))
        // A syllable of consonant and vowel takes a trailing consonant, a full one takes no vowel.
        assertEquals(listOf(2), lengths("\uAC00\u11A8"))
        assertEquals(listOf(1, 1), lengths("\uAC01\u1161"))
        assertEquals(listOf(1, 1), lengths("한글"))
    }

    @Test
    fun scriptsThatWriteVowelsAsSignsKeepThemOnTheirConsonant() {
        // Devanagari "ki": the vowel sign is drawn before the consonant it follows in the text.
        assertEquals(listOf(2), lengths("\u0915\u093F"))
        // "kshi": two consonants joined by a virama, and a vowel sign.
        assertEquals(listOf(4), lengths("\u0915\u094D\u0937\u093F"))
        // Without a consonant before it, a virama joins nothing.
        assertEquals(listOf(2, 1), lengths("a\u094D\u0937"))
        // A zero-width non-joiner after the virama is typed to keep the two apart.
        assertEquals(listOf(3, 1), lengths("\u0915\u094D\u200C\u0937"))
        // Tamil "ni" (a spacing vowel sign), Thai "kam" and a consonant with vowel and tone mark.
        assertEquals(listOf(2), lengths("\u0BA8\u0BBF"))
        assertEquals(listOf(2), lengths("\u0E01\u0E33"))
        assertEquals(listOf(3), lengths("\u0E19\u0E35\u0E49"))
        // Myanmar: a consonant stacked under another by its invisible virama.
        assertEquals(listOf(3), lengths("\u1000\u1039\u1000"))
        // An Arabic number sign belongs to the digits after it.
        assertEquals(listOf(2, 1), lengths("\u0600\u0661\u0662"))
    }

    @Test
    fun marksBeyondTheFirstPlaneBelongToTheirLetters() {
        // A Brahmi consonant and its vowel sign, two code points of two `Char`s each.
        assertEquals(listOf(4), lengths("\uD804\uDC13\uD804\uDC38"))
        // A letter of mathematical script is one character of two `Char`s, and no pictograph.
        assertEquals(listOf(2, 1), lengths("\uD835\uDCB3x"))
    }

    @Test
    fun halvesOfBrokenPairsStandAlone() {
        assertEquals(listOf(1, 1, 1), lengths("a\uD83Db"))
        assertEquals(listOf(1, 1, 1), lengths("a\uDE00b"))
        assertEquals(listOf(1, 1), lengths("\uDE00\uD83D"))
    }

    @Test
    fun stepsGoFromOneCharacterToTheNext() {
        val text = "e\u0301👨\u200D👩\u200D👧x"
        assertEquals(2, Graphemes.next(text, 0))
        assertEquals(10, Graphemes.next(text, 2))
        assertEquals(11, Graphemes.next(text, 10))
        assertEquals(11, Graphemes.next(text, 11))
        assertEquals(10, Graphemes.previous(text, 11))
        assertEquals(2, Graphemes.previous(text, 10))
        assertEquals(0, Graphemes.previous(text, 2))
        assertEquals(0, Graphemes.previous(text, 0))
        // From inside a character: to its ends.
        assertEquals(10, Graphemes.next(text, 5))
        assertEquals(2, Graphemes.previous(text, 5))
        assertEquals(2, Graphemes.floor(text, 5))
        assertEquals(10, Graphemes.floor(text, 10))
        assertEquals(11, Graphemes.floor(text, 99))
        assertEquals(0, Graphemes.floor(text, -3))
        assertEquals(3, Graphemes.count(text))
        assertEquals(2, Graphemes.count(text, 2))
        assertEquals(1, Graphemes.count(text, 0, 2))
        assertEquals(0, Graphemes.count(text, 4, 4))
    }

    @Test
    fun backspaceTakesAWholeEmojiButOnlyTheLastMark() {
        // The accent goes, the letter stays, so that another accent can be typed.
        assertEquals(1, Graphemes.backspace("e\u0301", 2))
        assertEquals(2, Graphemes.backspace("a\u0302\u0301", 3))
        // A vowel sign and the last consonant of a conjunct go one at a time.
        assertEquals(3, Graphemes.backspace("\u0915\u094D\u0937\u093F", 4))
        assertEquals(2, Graphemes.backspace("\u0915\u094D\u0937", 3))
        // The last jamo of a syllable that is still being typed.
        assertEquals(2, Graphemes.backspace("\u1100\u1161\u11A8", 3))
        // Emoji go as a whole: a face, a skin tone, a family, a flag, a keycap.
        assertEquals(1, Graphemes.backspace("a😀", 3))
        assertEquals(0, Graphemes.backspace("👍🏽", 4))
        assertEquals(0, Graphemes.backspace("👨\u200D👩\u200D👧\u200D👦", 11))
        assertEquals(4, Graphemes.backspace("🇦🇹🇩🇪", 8))
        assertEquals(0, Graphemes.backspace("1\uFE0F\u20E3", 3))
        assertEquals(0, Graphemes.backspace("❤\uFE0F", 2))
        // A line break of two characters, and a letter of two `Char`s.
        assertEquals(1, Graphemes.backspace("a\r\n", 3))
        assertEquals(0, Graphemes.backspace("\uD835\uDCB3", 2))
        assertEquals(0, Graphemes.backspace("a", 1))
        assertEquals(0, Graphemes.backspace("a", 0))
    }
}
