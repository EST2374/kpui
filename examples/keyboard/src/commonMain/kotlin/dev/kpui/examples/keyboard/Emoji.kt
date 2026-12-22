package dev.kpui.examples.keyboard

/**
 * The parts the emoji are shown in, in the order of their tabs: what was used last, then
 * Unicode's groups. [sign] is the emoji that stands for the part on its tab.
 */
enum class EmojiGroup(val label: String, val sign: String) {
    Recent("Recently used", "\uD83D\uDD58"),
    Smileys("Smileys", "\uD83D\uDE00"),
    People("People", "\uD83D\uDC4B"),
    Animals("Animals and nature", "\uD83D\uDC3B"),
    Food("Food and drink", "\uD83C\uDF54"),
    Travel("Travel and places", "\uD83D\uDE97"),
    Activities("Activities", "\u26BD"),
    Objects("Objects", "\uD83D\uDCA1"),
    Symbols("Symbols", "\uD83D\uDD23"),
    Flags("Flags", "\uD83C\uDFC1"),
}

/**
 * One emoji of the keyboard's list: [text] is what is written, [tones] whether it comes in the
 * five skin tones ([toned]). Its names are Unicode CLDR's, in English and in German.
 */
class Emoji internal constructor(
    val text: String,
    val group: EmojiGroup,
    val tones: Boolean,
    private val english: String,
    private val german: String,
) {
    // The names in small letters, each word after a space, and the same with the search words:
    // a word that starts with what was typed is found as " typed". A line break parts the
    // languages, so that a name that starts with it is found as "\n typed".
    internal val names: String = "\n " + words(english.substringBefore('|')) + "\n " + words(german.substringBefore('|'))
    internal val words: String = " " + words(english) + " " + words(german)

    /** What the emoji is called in [language], for screen readers. */
    fun name(language: KeyboardLanguage): String =
        (if (language == KeyboardLanguage.German) german else english).substringBefore('|')

    /** The emoji in skin tone [tone], 1 (light) to 5 (dark); itself for 0 or where it has none. */
    fun toned(tone: Int): String {
        if (!tones || tone !in 1..5) return text
        // The modifier follows the first code point, in the place of the sign that asks for
        // the coloured form of an old symbol (U+FE0F).
        val first = if (text[0].isHighSurrogate() && text.length > 1) 2 else 1
        val rest = text.substring(first).removePrefix("\uFE0F")
        return text.substring(0, first) + "\uD83C" + (0xDFFA + tone).toChar() + rest
    }

    override fun toString(): String = text

    private companion object {
        fun words(text: String): String = text.lowercase().replace('|', ' ').replace('-', ' ').replace(":", "")
    }
}

/**
 * The emoji the keyboard offers, in Unicode's order, by [EmojiGroup] and found by name.
 * Parsed from the lines `examples/keyboard-android/scripts/keyboard_emoji.py` writes from
 * emojibase-data: `group<TAB>tones<TAB>emoji<TAB>English name|words<TAB>German name|words`.
 */
class EmojiList(val all: List<Emoji>) {
    private val byGroup: Map<EmojiGroup, List<Emoji>> = all.groupBy { it.group }
    private val byText: Map<String, Emoji> = all.associateBy { it.text }

    /** The emoji of [group], in Unicode's order; none for [EmojiGroup.Recent], which the keyboard keeps. */
    fun of(group: EmojiGroup): List<Emoji> = byGroup[group].orEmpty()

    /** The emoji written as [text] (without a skin tone), or `null`. */
    fun find(text: String): Emoji? = byText[text]

    /** This list with only the emoji [shown] says the device can draw (a phone's font may be older). */
    fun only(shown: (String) -> Boolean): EmojiList = EmojiList(all.filter { shown(it.text) })

    /**
     * Up to [limit] emoji whose names or search words have a word that starts with each word
     * of [query], in English or German: those whose name starts so first ("Herz mit Pfeil"
     * for "herz"), then those with it in their name ("rotes Herz"), then those with each word
     * somewhere in the name, then the rest.
     */
    fun search(query: String, limit: Int): List<Emoji> {
        val typed = query.trim().lowercase()
        if (typed.isEmpty()) return emptyList()
        val tokens = typed.split(' ').filter { it.isNotEmpty() }.map { " $it" }
        val whole = " $typed"
        val first = "\n$whole"
        val starts = ArrayList<Emoji>()
        val called = ArrayList<Emoji>()
        val named = ArrayList<Emoji>()
        val other = ArrayList<Emoji>()
        for (emoji in all) {
            if (!tokens.all { emoji.words.contains(it) }) continue
            when {
                emoji.names.contains(first) -> starts
                emoji.names.contains(whole) -> called
                tokens.all { emoji.names.contains(it) } -> named
                else -> other
            }.add(emoji)
        }
        return (starts + called + named + other).take(limit)
    }

    companion object {
        private val GROUPS = mapOf(
            0 to EmojiGroup.Smileys, 1 to EmojiGroup.People, 3 to EmojiGroup.Animals, 4 to EmojiGroup.Food,
            5 to EmojiGroup.Travel, 6 to EmojiGroup.Activities, 7 to EmojiGroup.Objects, 8 to EmojiGroup.Symbols,
            9 to EmojiGroup.Flags,
        )

        /** Reads the lines of `emoji.txt`; a line it cannot read is left out. */
        fun parse(text: String): EmojiList {
            val all = ArrayList<Emoji>(2000)
            for (line in text.lineSequence()) {
                val parts = line.split('\t')
                if (parts.size < 5) continue
                val group = GROUPS[parts[0].toIntOrNull()] ?: continue
                all.add(Emoji(parts[2], group, parts[1] == "1", parts[3], parts[4]))
            }
            return EmojiList(all)
        }
    }
}
