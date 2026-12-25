package dev.kpui.examples.apps

/**
 * Finds insults, slurs and swear words in what someone is about to send, in German and English,
 * so that the feedback form can ask for other words (docs/USER-FEEDBACK.md).
 *
 * It is made to stay out of the way of honest anger: "dumm", "blöd", "this is terrible" and
 * "Mist" are opinions about an app and pass. It looks at whole words, so that "Barsch",
 * "Scunthorpe" or "Uhren" do not trip it, and it leaves out words that mean something harmless in
 * the other language or in software ("dick", "Ass", "Mongo", "behindert"). The usual disguises
 * are seen through: "Arschl0ch", "f*ck", "fuuuck", "f u c k".
 *
 * A list never knows every word, and it runs on the sender's own device: it is a reminder, not a
 * protection of the service, which must keep its own limits.
 */
object Insults {
    /** The words in [text] that are insults, as they were written, each once and in their order. */
    fun find(text: String): List<String> {
        val found = LinkedHashSet<String>()
        // Characters nobody sees would split a word for the search and not for a reader.
        val seen = text.filterNot { it.category == CharCategory.FORMAT }
        for (match in WORD.findAll(seen)) {
            // A sign at the end is part of the word ("sch***") or not ("idiot!"): either may be meant.
            val bare = match.value.trim('*', '!', '$', '@')
            if (isInsult(bare)) found += bare else if (isInsult(match.value)) found += match.value
        }
        for (match in SPACED.findAll(seen)) {
            val word = match.value.filter { it.isLetterOrDigit() }
            if (isInsult(word)) found += match.value
        }
        val plain = seen.lowercase().replace(BETWEEN_WORDS, " ")
        for (phrase in PHRASES) if (" $phrase " in " $plain ") found += phrase
        return found.toList()
    }

    private fun isInsult(word: String): Boolean {
        if (word.count { it.isLetter() } < 2) return word.lowercase() == "f***"
        val plain = plain(word)
        if ('*' in plain) return isMasked(plain)
        if (isListed(plain)) return true
        // "fuuuck": three of a letter in a row are nobody's spelling, two often are.
        return RUN.containsMatchIn(plain) && isListed(plain.replace(RUN, "$1"))
    }

    private fun isListed(word: String): Boolean =
        word in WORDS || STARTS.any { word.startsWith(it) } || ANYWHERE.any { it in word }

    /** Whether [word], in which stars stand for letters, is one of the words: "f*ck", "sch***e". */
    private fun isMasked(word: String): Boolean {
        fun fits(whole: String) = whole.length == word.length && whole.indices.all { word[it] == '*' || word[it] == whole[it] }
        return WORDS.any(::fits) || ANYWHERE.any(::fits) || STARTS.any(::fits)
    }

    /** [word] in small letters without umlauts, with the digits and signs that stand for letters turned back. */
    private fun plain(word: String): String = buildString {
        for (c in word.lowercase()) {
            when (c) {
                'ä' -> append('a')
                'ö' -> append('o')
                'ü' -> append('u')
                'ß' -> append("ss")
                '0' -> append('o')
                '1', '!' -> append('i')
                '3' -> append('e')
                '4', '@' -> append('a')
                '5', '$' -> append('s')
                '7' -> append('t')
                else -> append(c)
            }
        }
    }

    // A word with what may stand for a letter in it.
    private val WORD = Regex("""[\p{L}\d$@][\p{L}\d*!$@]*""")

    // Four or more single letters with the same kind of gap between them.
    private val SPACED = Regex("""(?<![\p{L}\d])\p{L}(?:([ ._-])\p{L})(?:\1\p{L}){2,}(?![\p{L}\d])""")
    private val BETWEEN_WORDS = Regex("""[^\p{L}\d]+""")
    private val RUN = Regex("""(\p{L})\1{2,}""")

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
        faggot faggots stfu kys fck fcking fuk fuking
    """.trim().split(Regex("""\s+""")).toSet()

    // What begins with these is one: the German compounds are endless ("Arschgeige", "Drecksapp").
    private val STARTS = listOf("arschloch", "arschgeige", "arschkriech", "arschgesicht", "arschlecker", "drecksapp", "scheiss")

    // These are in no harmless word.
    private val ANYWHERE = listOf("fuck", "hurensohn", "arschloch", "arschlocher", "wichser", "wixxer", "wixer", "fotze", "asshole", "scheisse", "beschissen", "vollidiot", "motherfuck")

    private val PHRASES = listOf(
        "halt die fresse", "halt deine fresse", "halts maul", "halt s maul", "halt dein maul", "verpiss dich",
        "leck mich am arsch", "leck mich", "bring dich um", "kill yourself", "piece of shit",
    )
}
