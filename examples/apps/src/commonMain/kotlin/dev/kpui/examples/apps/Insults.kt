package dev.kpui.examples.apps

/**
 * Finds insults, slurs, swear words and threats in what someone is about to send, in German and
 * English, so that the feedback form can ask for other words (docs/USER-FEEDBACK.md).
 *
 * It is made to stay out of the way of honest anger: "dumm", "blöd", "this is terrible" and
 * "Mist" are opinions about an app and pass, and so does "die App stirbt". It looks at whole
 * words, so that "Barsch", "Scunthorpe" or "Uhren" do not trip it, and it leaves out words that
 * mean something harmless in the other language or in software ("dick", "Ass", "Mongo",
 * "behindert"). The usual disguises are seen through, in single words and in whole phrases:
 * "Arschl0ch", "f*ck", "fuuuck", "f u c k", "id-iot", "k1ll yours3lf", "h4lt d1e fr3sse".
 *
 * A list never knows every word, and it runs on the sender's own device: it is a reminder, not a
 * protection of the service, which must keep its own limits.
 */
object Insults {
    /** The words and phrases in [text] that are insults or threats, as they were written, each once and in their order. */
    fun find(text: String): List<String> {
        // Characters nobody sees would split a word for the search and not for a reader.
        val seen = text.filterNot { it.category == CharCategory.FORMAT }
        val found = ArrayList<IntRange>()
        for (match in WORD.findAll(seen)) {
            // A sign at the end is part of the word ("sch***") or not ("idiot!"): either may be meant.
            val bare = match.value.trim('*', '!', '$', '@', '|', '€')
            if (isInsult(bare)) {
                val from = match.range.first + match.value.indexOf(bare)
                found += from until from + bare.length
            } else if (isInsult(match.value)) {
                found += match.range
            }
        }
        for (match in SPACED.findAll(seen)) if (isSpelledOut(plain(match.value.filterNot { it in " ._-" }))) found += match.range
        // Only the whole of it: "Wix-Erweiterung" has "wixer" in it.
        for (match in HYPHENED.findAll(seen)) if (isWhole(plain(match.value.filter { it.isLetterOrDigit() || it in SIGNS }))) found += match.range
        findPhrases(seen, found)
        // "shit" in "piece of shit" is said once.
        return found.filter { one -> found.none { it != one && it.first <= one.first && it.last >= one.last } }
            .distinct().sortedBy { it.first }.map { seen.substring(it) }.distinct()
    }

    // The words of [seen] as they would be written plainly, one space between them, and where each came from.
    private fun findPhrases(seen: String, found: MutableList<IntRange>) {
        val words = WORD.findAll(seen).toList()
        val line = StringBuilder()
        val from = ArrayList<Int>()
        for ((i, match) in words.withIndex()) {
            if (line.isNotEmpty()) {
                line.append(' ')
                from += -1
            }
            // "um 8" is a time and "k 1 l l" is none: a number is letters only among single ones.
            val number = match.value.none { it.isLetter() }
            val spelled = match.value.length == 1 && (words.getOrNull(i - 1)?.value?.length == 1 || words.getOrNull(i + 1)?.value?.length == 1)
            // "um!": the sentence's sign, and no letter.
            val word = if (match.value.length == 1) match.value else match.value.trimEnd('!', '*', '|')
            for ((at, c) in word.withIndex()) {
                val plain = if (number && !spelled) c.toString() else plain(c.toString())
                for (letter in plain) {
                    line.append(letter)
                    from += match.range.first + at
                }
            }
        }
        for (phrase in PHRASES) for (match in phrase.findAll(line)) found += from[match.range.first]..from[match.range.last]
    }

    private fun isInsult(word: String): Boolean {
        if (word.count { it.isLetter() } < 2) return word.lowercase() == "f***"
        val plain = plain(word)
        if ('*' in plain) return isWhole(plain)
        // "fuuuck": three of a letter in a row are nobody's spelling, two often are.
        return isListed(plain) || RUN.containsMatchIn(plain) && isListed(plain.replace(RUN, "$1"))
    }

    private fun isListed(word: String): Boolean =
        isWhole(word) || STARTS.any { it.length <= word.length && isLike(word, 0, it) } ||
            ANYWHERE.any { part -> (0..word.length - part.length).any { isLike(word, it, part) } }

    /** Whether [word] is one of the words from its first letter to its last. */
    private fun isWhole(word: String): Boolean {
        if (word in WORDS) return true
        fun fits(whole: String) = whole.length == word.length && isLike(word, 0, whole)
        return ('*' in word || ONE in word) && WORDS.any(::fits) || ANYWHERE.any(::fits) || STARTS.any(::fits)
    }

    // "s o i d i o t": nobody spells a word out by accident, so one of some length may stand at either end.
    private fun isSpelledOut(word: String): Boolean {
        if (word.count { it.isLetter() } < 2) return false
        return isListed(word) || WORDS.any { it.length >= 5 && it.length <= word.length && (isLike(word, 0, it) || isLike(word, word.length - it.length, it)) }
    }

    /** Whether [part] can be read in [word] from [at] on: a star is any letter, a one is an "i" or an "l". */
    private fun isLike(word: String, at: Int, part: String): Boolean =
        part.indices.all { i -> word[at + i].let { it == part[i] || it == '*' || it == ONE && (part[i] == 'i' || part[i] == 'l') } }

    /** [word] in small letters without accents, with the digits, signs and foreign letters that stand for letters turned back. */
    private fun plain(word: String): String = buildString {
        for (c in word.lowercase()) {
            when (c) {
                'ß' -> append("ss")
                '1', '!', '|' -> append(ONE)
                else -> {
                    val at = LOOKS.indexOf(c)
                    append(if (at >= 0) MEANS[at] else c)
                }
            }
        }
    }

    /** What a one or an exclamation mark becomes: it stands for an "i" ("k1ll") and for an "l" ("ki11"). */
    private const val ONE = '1'
    private const val SIGNS = "$@€!|"

    // One below the other: how a letter is written, and which it is. The last ones are Cyrillic.
    private const val LOOKS = "äáàâãå4@öóòôõø0üúùûéèêë3€íìîïçñ5$7869асеорхуікмтѕ"
    private const val MEANS = "aaaaaaaaooooooouuuueeeeeeiiiicnsstbggaceopxyikmts"

    // A word with what may stand for a letter in it.
    private val WORD = Regex("""[\p{L}\d$@€][\p{L}\d*!$@€|]*""")

    // Four or more single letters with the same kind of gap between them. How often is counted
    // here and below, since a pattern without an end overflows the stack on a long text.
    private val SPACED = Regex("""(?<![\p{L}\d])[\p{L}\d$@€](?:([ ._-])[\p{L}\d$@€!|*])(?:\1[\p{L}\d$@€!|*]){2,80}(?![\p{L}\d])""")
    private val HYPHENED = Regex("""(?<![\p{L}\d])[\p{L}\d$@€!|]+(?:[._~/-]+[\p{L}\d$@€!|]+){1,20}(?![\p{L}\d])""")
    private val RUN = Regex("""([\p{L}1])\1{2,}""")

    // Whole words only: inside others they can be harmless, as "arsch" in "Barsch", "cunt" in
    // "Scunthorpe" and "shit" in "shitake".
    private val WORDS: Set<String> = """
        depp deppen idiot idioten idiotin idiots trottel vollpfosten penner spast spasten spasti
        hure huren nutte nutten schlampe schlampen bastard bastarde bastards schwuchtel schwuchteln
        kanake kanaken kanacke neger negern nigger niggers nigga niggas zigeunerpack untermensch
        fick ficken fickt ficker fickst gefickt verfickt verfickte verfickter verficktes verfickten
        arsch arsche scheis scheise kacke kackapp dreckskerl drecksack dreckskerle drecksau saftsack mistkerl mistkerle
        blodmann bloedmann schwachkopf schwachkopfe hohlkopf missgeburt missgeburten miststuck
        shit shits shitty bullshit shithead shitheads shitshow bitch bitches cunt cunts whore whores
        slut sluts twat twats wanker wankers moron morons retarded dumbass dumbasses jackass
        faggot faggots stfu kys fck fcking fuk fuking fvck
        stirb verrecke krepier
    """.trim().split(Regex("""\s+""")).toSet()

    // What begins with these is one: the German compounds are endless ("Arschgeige", "Drecksapp").
    private val STARTS = listOf("arschloch", "arschgeige", "arschkriech", "arschgesicht", "arschlecker", "drecksapp", "scheiss")

    // These are in no harmless word.
    private val ANYWHERE = listOf("fuck", "hurensohn", "arschloch", "arschlocher", "wichser", "wixxer", "wixer", "fotze", "asshole", "phuck", "scheisse", "beschissen", "vollidiot", "motherfuck")

    // Several words, which are harmless one by one. Not in it: what a report can say of an app
    // ("die App stirbt", "it kills the process") and what begins a sentence in the other language
    // ("go die").
    private val PHRASES: List<Regex> = listOf(
        "halt die fresse", "halt deine fresse", "halt die schnauze", "halts maul", "halt dein maul", "halt das maul", "verpiss dich", "verpisst euch",
        "leck mich am arsch", "leck mich", "fahr zur holle", "fahr zur hoelle", "piece of shit", "go to hell", "screw you",
        "bring dich um", "bring dich doch um", "bringt euch um", "bring euch um", "hang dich auf", "haeng dich auf", "erhang dich", "geh sterben", "geh doch sterben",
        "du sollst sterben", "hoffentlich stirbst du", "hoffe du stirbst", "ich tote dich", "ich toete dich", "ich stech dich ab", "ich schlag dich tot",
        "schlag dir die fresse ein", "hau dir aufs maul", "spring von der brucke", "spring von der bruecke",
        "kill yourself", "kill urself", "kill your self", "hang yourself", "neck yourself", "unalive yourself", "end your life", "hope you die", "hope u die", "die in a fire",
        "i will kill you", "i will kill u", "ill kill you", "ill kill u", "going to kill you", "gonna kill you", "gonna kill u",
    ).map(::phrase)

    /**
     * What finds [words] however they are spaced and stretched: "kill yourself", "k i l l yourself",
     * "killyourself", "kiiill yourself". They begin and end where a word does ("skill yourself" is
     * none), and no number follows ("ich bring dich um 8 nach Hause").
     */
    private fun phrase(words: String): Regex {
        val letters = words.filter { it != ' ' }
        val pattern = StringBuilder("(?<![^ ])")
        for ((i, letter) in letters.withIndex()) {
            // A double letter may be written once, so it counts as one that is stretched.
            if (i > 0 && letters[i - 1] == letter) continue
            if (i > 0) pattern.append(" ?")
            val sign = if (letter == 'i' || letter == 'l') "[$letter$ONE*]" else "[$letter*]"
            pattern.append(sign).append("(?: ?").append(sign).append("){0,20}")
        }
        return Regex(pattern.append("(?![^ ])(?! \\d)").toString())
    }
}
