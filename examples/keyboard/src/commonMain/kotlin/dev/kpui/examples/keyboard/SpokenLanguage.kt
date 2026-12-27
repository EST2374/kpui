package dev.kpui.examples.keyboard

/**
 * Which of two languages a text is written in, by its last words: above zero where they are more
 * usual in the [other] list than in the [own], below where they are not, and 0 where neither
 * knows them or nothing is written yet. The word before the caret counts most, each before it a
 * little less.
 */
internal fun leaning(text: String, own: WordList, other: WordList): Float {
    var sum = 0f
    var weight = 1f
    var end = text.length
    while (end > 0) {
        while (end > 0 && !text[end - 1].isOfWord()) end--
        var start = end
        while (start > 0 && text[start - 1].isOfWord()) start--
        // The first may be the end of a longer word that is not all known here.
        if (start == 0 && text.length >= SPOKEN_LOOKBACK || start == end) break
        val word = text.substring(start, end)
        end = start
        val here = own.frequency(word)
        val there = other.frequency(word)
        if (here < 0 && there < 0) continue
        sum += weight * (maxOf(there, UNKNOWN) - maxOf(here, UNKNOWN)).coerceIn(-SAYS_MOST, SAYS_MOST)
        weight *= FADES
    }
    return sum
}

private fun Char.isOfWord() = isLetter() || this == '\'' || this == '\u2019'

/** How many characters before the caret tell which language is written. */
internal const val SPOKEN_LOOKBACK = 100

/** How far the last words must lean to the other language before its words are the ones offered. */
internal const val LEANS = 30f

/**
 * How much less usual a word of the language that is not written now is taken to be than its own
 * list says: enough that it never stands before one of the language that is written and as near.
 */
internal const val STRANGE = 45

// What a word counts as that a list does not have, how much one word says at most, and how much
// less each word before the last counts.
private const val UNKNOWN = 40
private const val SAYS_MOST = 50
private const val FADES = 0.8f
