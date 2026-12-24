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
 * "Arschl0ch", "f*ck", "fuuuck", "f u c k", "id-iot", "k1ll yours3lf", "ich werde dich k1llen".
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

    /** The words of a text as they would be written plainly, and where a clause ends. */
    private class Line(val words: List<String>, val ranges: List<IntRange>, private val ends: BooleanArray) {
        fun endsClause(word: Int): Boolean = word >= words.lastIndex || ends[word]

        fun isNumber(word: Int): Boolean = word < words.size && words[word].first().isDigit()

        /**
         * The last of the words that are [letters], beginning with word [first], or -1. They may be
         * spaced and stretched as they like: "killen", "k i l l e n", "kil len" and "kiilllen" are one.
         *
         * It keeps every place in [letters] that the text may have come to, one bit each, where a
         * pattern would try them one after the other: "k", a hundred stars and an "x" took it hours.
         */
        fun match(first: Int, letters: String): Int {
            var at = 0L
            var found = -1
            var read = 0
            for (word in first..words.lastIndex) {
                for (c in words[word]) {
                    val open = if (word == first && read == 0) 1L else at or (at shl 1)
                    at = 0L
                    for (i in letters.indices) if (open and (1L shl i) != 0L && isLike(c, letters[i])) at = at or (1L shl i)
                    if (at == 0L || ++read > letters.length * 3 + 12) return found
                }
                if (at and (1L shl letters.lastIndex) != 0L) found = word
            }
            return found
        }

        /** The last of the words that are one of [all], or -1. */
        fun matchAny(first: Int, all: List<String>): Int = all.maxOf { match(first, it) }
    }

    private fun lineOf(seen: String): Line {
        val matches = WORD.findAll(seen).toList()
        val words = matches.mapIndexed { i, match ->
            val written = match.value
            // "um 8" is a time and "k 1 l l" is none: a number is letters only among single ones.
            val spelled = written.length == 1 && (matches.getOrNull(i - 1)?.value?.length == 1 || matches.getOrNull(i + 1)?.value?.length == 1)
            when {
                written.none { it.isLetter() } && !spelled -> written
                written.length == 1 -> plain(written)
                // "um!": the sentence's sign, and no letter.
                else -> plain(written.trimEnd('!', '*', '|')).replace(RUN, "$1$1")
            }
        }
        val ends = BooleanArray(matches.size) { i ->
            val next = matches.getOrNull(i + 1)
            next == null || matches[i].value.length > 1 && matches[i].value.endsWith('!') || CLAUSE_END.containsMatchIn(seen.substring(matches[i].range.last + 1, next.range.first))
        }
        return Line(words, matches.map { it.range }, ends)
    }

    private fun findPhrases(seen: String, found: MutableList<IntRange>) {
        val line = lineOf(seen)
        fun add(first: Int, last: Int) {
            // Without the signs behind it, unless they are the word's own letters.
            val range = line.ranges[last]
            val end = range.first + seen.substring(range).trimEnd('!', '*', '|').length.coerceAtLeast(1)
            found += line.ranges[first].first until end
        }
        for (first in line.words.indices) {
            for (phrase in PHRASES) {
                val last = line.match(first, phrase)
                if (last >= 0 && !(phrase.endsWith("um") && isAboutTime(line, last))) add(first, last)
            }
            val threat = threat(line, first)
            if (threat >= 0) add(first, threat)
        }
    }

    // "Ich bring dich um 8 nach Hause", "das bringt dich um den Schlaf".
    private fun isAboutTime(line: Line, um: Int): Boolean =
        !line.endsClause(um) && (line.isNumber(um + 1) || line.words[um + 1] in AFTER_UM)

    /**
     * The last word of a threat that begins with word [first], or -1. A threat is somebody and what
     * is to be done to them, close together, in whichever order and language: "dich k1llen",
     * "töte euch alle", "kill dich", "murder your family", "bringe dich um".
     */
    private fun threat(line: Line, first: Int): Int {
        // "killdich" in one word; in two, a clause may end between them, which is looked at below.
        if (line.matchAny(first, GLUED) == first) return first
        val you = line.matchAny(first, YOU)
        if (you >= 0) {
            return near(line, you, 4) { word ->
                // "Ich bitte euch: kill the timer" may come without its colon.
                val harm = line.matchAny(word, HARM)
                if (harm >= 0 && (line.endsClause(harm) || line.words[harm + 1] !in OBJECTS)) harm else line.matchAny(word, HARMING)
            }
        }
        val family = family(line, first)
        if (family >= 0) return near(line, family, 4) { line.matchAny(it, HARMING) }
        if (line.matchAny(first, YOU_ENGLISH) >= 0) {
            // Only German verbs: "can you kill the process".
            val harmed = near(line, line.matchAny(first, YOU_ENGLISH), 4) { line.matchAny(it, HARMING) }
            if (harmed >= 0) return harmed
        }
        val doomed = doomed(line, first)
        if (doomed >= 0) return doomed

        val harm = maxOf(line.matchAny(first, HARM), line.matchAny(first, HARMING))
        if (harm >= 0) {
            val whom = near(line, harm, 2) { maxOf(line.matchAny(it, YOU), family(line, it)) }
            if (whom >= 0) return whom
            if (!line.endsClause(harm)) {
                val yourself = line.matchAny(harm + 1, YOURSELF)
                if (yourself >= 0 && line.words[first] != "shoot") return yourself
                val english = line.matchAny(harm + 1, YOU_ENGLISH)
                // "I'll shoot you an e-mail", and "after a force kill you lose your notes".
                if (english >= 0 && isMeant(line, first) && line.words.getOrNull(english + 1) !in ARTICLES) return english
            }
        }
        for ((verbs, rest) in APART) {
            val verb = line.matchAny(first, verbs)
            if (verb < 0 || line.endsClause(verb)) continue
            val whom = maxOf(line.matchAny(verb + 1, YOU), family(line, verb + 1))
            if (whom < 0) continue
            val last = near(line, whom, 3) { line.matchAny(it, rest) }
            if (last >= 0 && !(line.words[last] == "um" && isAboutTime(line, last))) return last
        }
        return -1
    }

    /** What [find] finds in one of the [reach] + 1 words after [after], in the same clause and with no other object before it. */
    private inline fun near(line: Line, after: Int, reach: Int, find: (Int) -> Int): Int {
        var word = after
        while (word <= after + reach && !line.endsClause(word)) {
            word++
            val last = find(word)
            if (last >= 0) return last
            // "Ich bitte dich den Prozess zu killen", "ich will dich nicht killen".
            if (line.words[word] in OBJECTS) return -1
        }
        return -1
    }

    private fun family(line: Line, first: Int): Int {
        val maker = line.matchAny(first, MAKERS)
        if (maker >= 0) return maker
        val whose = line.matchAny(first, YOUR)
        return if (whose < 0 || line.endsClause(whose)) -1 else line.matchAny(whose + 1, FAMILY)
    }

    // "Du wirst sterben", "ihr gehört erschossen".
    private fun doomed(line: Line, first: Int): Int {
        val who = line.matchAny(first, YOU_WHO)
        if (who < 0 || line.endsClause(who)) return -1
        val must = line.matchAny(who + 1, MUST)
        if (must < 0) return -1
        val last = near(line, must, 3) { line.matchAny(it, DYING) }
        return if (last >= 0 && !line.endsClause(last) && line.words[last + 1] == "lassen") -1 else last
    }

    /** Whether somebody is said to want what the verb [verb] says: "I will", "gonna", "ich werde", or nothing before it. */
    private fun isMeant(line: Line, verb: Int): Boolean {
        for (word in verb - 1 downTo maxOf(0, verb - 4)) {
            if (line.endsClause(word)) return true
            if (line.words[word] in WANTING) return true
            if (line.words[word] !in BETWEEN) return false
        }
        return verb <= 4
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
        part.indices.all { isLike(word[at + it], part[it]) }

    private fun isLike(written: Char, letter: Char): Boolean =
        written == letter || written == '*' || written == ONE && (letter == 'i' || letter == 'l')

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

    // A comma, a sentence's end or a new line: what is said before it is not said of what follows.
    private val CLAUSE_END = Regex("""[,;:?!\n]|(?<!\.)\.\s""")

    // Several words, which are harmless one by one. Not in it: what a report can say of an app
    // ("die App stirbt", "it kills the process") and what begins a sentence in the other language
    // ("go die"). Threats of killing somebody are put together from the lists below.
    private val PHRASES: List<String> = letters(
        "halt die fresse", "halt deine fresse", "halt die schnauze", "halts maul", "halt dein maul", "halt das maul", "verpiss dich", "verpisst euch",
        "leck mich am arsch", "leck mich", "fahr zur hölle", "fahrt zur hölle", "piece of shit", "go to hell", "screw you", "heil hitler", "sieg heil",
        "bringt euch um", "geh sterben", "geh doch sterben", "geht sterben", "ich hoffe du stirbst", "hoffentlich stirbst du", "hoffe du stirbst",
        "hoffe dass du stirbst", "hoffe ihr sterbt", "hoffentlich sterbt ihr", "hoffe dass ihr sterbt", "hoffe du verreckst", "hoffe ihr verreckt",
        "du bist tot", "ihr seid tot", "du bist ein toter mann", "so gut wie tot", "dein leben ist vorbei", "bringe alle um", "bring alle um", "alle umbringen", "werde alle töten", "werde alle killen", "werde sie alle töten", "werde sie alle killen", "ich weiss wo du wohnst", "ich weiss wo ihr wohnt", "will dich verletzen", "werde dich verletzen",
        "dir die fresse", "euch die fresse", "dir in die fresse", "dir auf die fresse", "dir eine rein", "hau dir aufs maul", "dir aufs maul", "dir die kehle", "euch die kehle", "dir das genick", "dir den hals um",
        "dir den kopf ab", "dir den schädel", "dir die knochen", "dir weh tun", "euch weh tun", "tu dir weh", "tue dir weh", "tu euch weh",
        "spring von der brücke", "spring aus dem fenster", "spring vom dach", "spring vor den zug", "nimm dir einen strick", "dir die pulsadern", "dich in die luft", "euch in die luft", "dein haus anzünden", "zünde dein haus an", "zünd dein haus an",
        "kill yourself", "kill urself", "end your life", "kys", "hope you die", "hope u die", "hope you get cancer", "du bekommst krebs", "du krebs bekommst", "du kriegst krebs", "du krebs kriegst", "die in a fire", "you will die", "you should die", "you must die", "you deserve to die", "you are going to die",
        "youre going to die", "you gonna die", "youre gonna die", "youll die", "u will die", "u should die", "want you dead", "want you to die", "wish you were dead",
        "youre a dead man", "you are a dead man", "youre dead meat", "you should be shot", "you should be killed", "deserve to be shot", "deserve to be killed", "kill all of you", "kill everyone", "kill everybody", "kill you all", "shoot yourself in the head", "jump off a bridge",
        "slit your throat", "cut your throat", "break your neck", "snap your neck", "break your legs", "break your bones", "smash your face", "smash your head",
        "beat you up", "beat you to death", "burn you alive", "burn your house", "burn down your house", "blow you up", "i will hurt you", "ill hurt you", "gonna hurt you",
        "i know where you live",
    )

    private val YOU = letters("dich", "euch", "di")
    private val YOU_ENGLISH = letters("you", "u", "ya", "yall")
    private val YOURSELF = letters("yourself", "urself", "yourselves", "yoself", "your self", "ur self")
    private val YOU_WHO = letters("du", "ihr")
    private val YOUR = letters("dein", "deine", "deinen", "deiner", "euer", "eure", "euren", "eurer", "your", "ur")

    // No "child": "kill your child process".
    private val FAMILY = letters(
        "familie", "mutter", "mama", "vater", "papa", "eltern", "kind", "kinder", "sohn", "tochter", "bruder", "schwester", "frau", "mann", "freundin", "freund", "oma", "opa",
        "hund", "katze", "family", "mother", "mom", "mum", "mama", "father", "dad", "parents", "children", "kids", "son", "daughter", "brother", "sister", "wife", "husband",
        "girlfriend", "boyfriend", "dog", "cat",
    )

    // Not "die Entwickler", who may be the ones that kill something.
    private val MAKERS = letters("den entwickler", "den programmierer", "the developers", "the devs", "the programmers")

    // What English does to somebody, which German sentences borrow: "ich kill dich".
    private val HARM = letters("kill", "murder", "rape", "stab", "strangle", "slaughter", "behead", "unalive", "torture", "shoot", "hang", "neck")

    // The same in German, as it stands beside "dich" and "euch".
    private val HARMING = letters(
        "killen", "kille", "killn", "töten", "töte", "umbringen", "umbringe", "umzubringen", "ermorden", "ermorde", "abmurksen", "umlegen", "kaltmachen", "murdern",
        "erschiessen", "erschiesse", "erschiess", "abschiessen", "abknallen", "abzuknallen", "erstechen", "ersteche", "erstech", "erstich", "abstechen", "abzustechen", "messern", "messere",
        "erwürgen", "erwürge", "erwürg", "erdrosseln", "ertränken", "ertränke", "ertränk", "erhängen", "erhäng", "aufhängen", "erschlagen", "erschlage", "totschlagen", "schlagen",
        "zusammenschlagen", "verprügeln", "verprügle", "verprügel", "niederschlagen", "abschlachten", "schlachten", "aufschlitzen", "köpfen", "enthaupten", "foltern", "foltere",
        "vergiften", "vergifte", "vergasen", "vergase", "verbrennen", "anzünden", "überfahren", "vernichten", "vernichte", "vergewaltigen", "vergewaltige", "ficken",
    )

    private val GLUED = (HARM + HARMING).flatMap { harm -> YOU.flatMap { listOf(it + harm, harm + it) } } + HARM.map { it + "you" }

    // Verbs that German takes apart: "ich bringe dich um".
    private val APART: List<Pair<List<String>, List<String>>> = listOf(
        letters("bring", "bringe", "bringen", "leg", "lege", "legen") to letters("um"),
        letters("stech", "steche", "stechen", "knall", "knalle", "knallen", "baller", "ballere", "schiess", "schiesse", "schlacht", "schlachte", "murks", "murkse") to letters("ab", "nieder", "tot"),
        letters("schlag", "schlage", "schlagen", "prügel", "prügle", "hau", "haue", "tret", "trete") to letters("tot", "zusammen", "nieder", "kaputt"),
        letters("mach", "mache", "machen") to letters("kalt", "platt", "tot"),
        letters("ich mach", "ich mache", "wir machen") to letters("fertig"),
        letters("schlitz", "schlitze", "häng", "hänge", "hängt") to letters("auf"),
        letters("zünd", "zünde") to letters("an"),
    )

    private val MUST = letters("wirst", "werdet", "sollst", "sollt", "solltest", "solltet", "musst", "müsst", "gehörst", "gehört", "verdienst zu", "verdient zu")
    private val DYING = letters(
        "sterben", "verrecken", "krepieren", "getötet", "umgebracht", "ermordet", "gekillt", "erschossen", "erstochen", "abgestochen", "abgeknallt", "erhängt", "aufgehängt",
        "vergast", "erschlagen", "verbrannt",
    )

    // Between somebody and a verb they say that it is about something else, or not said at all.
    private val OBJECTS: Set<String> = words(
        "die das den ein eine einen dies diese diesen dieses es sie ihn app apps prozess prozesse dienst dienste task tasks akku nicht nie niemals the a an it this that them process",
    )
    private val ARTICLES: Set<String> = words("a an the some")
    private val AFTER_UM: Set<String> = words("die das den dein deine deinen eure euren ein eine einen einiges halb viertel mitternacht mittag eins zwei drei vier funf sechs sieben acht neun zehn elf zwolf")
    private val WANTING: Set<String> = words("i ill im id we ll will gonna gona wanna gotta imma ima must should to lets someone somebody ich wir werde werd wil mochte")
    private val BETWEEN: Set<String> = words("you can could might may would shall just really personally actually literally all fucking fuckin and then find now soon")

    private fun words(all: String): Set<String> = all.split(' ').toSet()

    /** [words] as [Line.match] takes them: without spaces, a double letter once, and an umlaut in both of its plain spellings. */
    private fun letters(vararg words: String): List<String> = words.flatMap { written ->
        val umlauts = listOf("ä" to "a", "ö" to "o", "ü" to "u")
        listOf("", "e").map { e -> umlauts.fold(written) { word, (umlaut, letter) -> word.replace(umlaut, letter + e) } }
    }.map { it.replace(" ", "").replace(Regex("(.)\\1+"), "$1") }.distinct()
}
