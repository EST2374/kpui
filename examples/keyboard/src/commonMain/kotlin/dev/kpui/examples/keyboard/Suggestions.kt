package dev.kpui.examples.keyboard

import dev.kpui.SettingsStore
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The words of a language with how often they are used (0 to 255, LatinIME's scale), for
 * suggestions and corrections. Parsed from `word<TAB>frequency` lines, most frequent first, as
 * `examples/keyboard-android/scripts/keyboard_words.py` writes them from AOSP LatinIME's lists.
 */
class WordList(entries: List<Pair<String, Int>>) {
    private val words = Array(entries.size) { entries[it].first }
    private val frequencies = IntArray(entries.size) { entries[it].second }
    private val lower = Array(entries.size) { words[it].lowercase() }

    // Indices sorted by the lowercase word, for the completions of a prefix.
    private val sorted: IntArray = (0 until words.size).sortedBy { lower[it] }.toIntArray()

    // Indices by first letter and length, for the corrections of a word.
    private val buckets = HashMap<Long, IntArray>().also { map ->
        val lists = HashMap<Long, MutableList<Int>>()
        for (i in words.indices) {
            val word = lower[i]
            if (word.isEmpty()) continue
            lists.getOrPut(bucket(word[0], word.length)) { ArrayList() }.add(i)
        }
        for ((key, list) in lists) map[key] = list.toIntArray()
    }

    /** How many words the list has. */
    val size: Int get() = words.size

    /**
     * This list with the words of [extra] it lacks as they are written there: "frage" is added
     * beside "Frage", so that the verb typed small is not taken for the noun ([capitalFor]).
     */
    fun plus(extra: List<Pair<String, Int>>): WordList {
        val added = extra.distinctBy { it.first.lowercase() }.filter { !has(it.first) }
        if (added.isEmpty()) return this
        return WordList(List(words.size) { words[it] to frequencies[it] } + added)
    }

    /** The frequency of [word] in any case, or -1 when the list does not have it. */
    fun frequency(word: String): Int {
        val index = find(word.lowercase())
        return if (index < 0) -1 else frequencies[index]
    }

    /** The word as the list writes it (a noun with its capital), or [word] when it has none. */
    fun spelled(word: String): String {
        val index = find(word.lowercase())
        return if (index < 0) word else words[index]
    }

    /**
     * The capital the list writes [typed] with, when [typed] was written small and the list has
     * the word only with its capital: a German noun ("haus" for "Haus"), a name ("berlin"), the
     * English "I". `null` where the list has it small too, and for abbreviations ("ag", "ok"):
     * those two letters may be a word the list lacks.
     */
    fun capitalFor(typed: String): String? {
        if (typed.isEmpty() || typed != typed.lowercase()) return null
        var at = firstAt(typed)
        var found: String? = null
        while (at < sorted.size && lower[sorted[at]] == typed) {
            val word = words[sorted[at++]]
            if (word == typed) return null
            val rest = word.substring(1)
            if (word[0].isUpperCase() && rest == rest.lowercase() && (word.length >= 3 || word == "I")) found = word
        }
        return found
    }

    /**
     * [typed] with the apostrophe it lacks, where the list has that word and uses it far more
     * than [typed] itself ("cant" for "can't", not "its" for "it's" or "well" for "we'll").
     */
    fun withApostrophe(typed: String): String? {
        if (typed.length < 3) return null
        val own = frequency(typed)
        var best: String? = null
        var most = own + APOSTROPHE_MARGIN - 1
        // Before the last letter or the last two: n't, 's, 'd, 'm and 'll, 're, 've.
        for (back in 1..2) {
            val index = find((typed.dropLast(back) + "'" + typed.takeLast(back)).lowercase())
            if (index >= 0 && frequencies[index] > most) {
                most = frequencies[index]
                best = words[index]
            }
        }
        return best
    }

    /** Whether the list has [word] written exactly so. */
    private fun has(word: String): Boolean {
        val small = word.lowercase()
        var at = firstAt(small)
        while (at < sorted.size && lower[sorted[at]] == small) if (words[sorted[at++]] == word) return true
        return false
    }

    // The first place in [sorted] whose word is not before [word] (in lowercase).
    private fun firstAt(word: String): Int {
        var low = 0
        var high = sorted.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (lower[sorted[mid]] < word) low = mid + 1 else high = mid
        }
        return low
    }

    private fun find(word: String): Int {
        var low = 0
        var high = sorted.size - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val c = lower[sorted[mid]].compareTo(word)
            when {
                c < 0 -> low = mid + 1
                c > 0 -> high = mid - 1
                else -> return sorted[mid]
            }
        }
        return -1
    }

    /** The [limit] most frequent words longer than [prefix] that start with it, in any case. */
    fun completions(prefix: String, limit: Int): List<String> {
        val start = prefix.lowercase()
        var low = 0
        var high = sorted.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (lower[sorted[mid]] < start) low = mid + 1 else high = mid
        }
        val found = ArrayList<Int>()
        var i = low
        while (i < sorted.size && lower[sorted[i]].startsWith(start)) {
            val index = sorted[i++]
            if (lower[index].length > start.length) found.add(index)
        }
        return found.sortedByDescending { frequencies[it] }.take(limit).map { words[it] }
    }

    /**
     * Words that [typed] may have been meant as, best first, by how far apart they are on
     * [keys] and how often they are used: a neighbour's letter, a missing or extra letter, two
     * letters swapped, an umlaut typed without its dots.
     */
    fun corrections(typed: String, keys: KeyNeighbours, limit: Int): List<Correction> {
        val word = typed.lowercase()
        if (word.isEmpty()) return emptyList()
        val found = ArrayList<Correction>()
        val firsts = keys.near(word[0]) + word[0]
        for (first in firsts.distinct()) {
            for (length in word.length - 1..word.length + 1) {
                val indices = buckets[bucket(first, length)] ?: continue
                for (index in indices) {
                    val cost = keys.distance(word, lower[index], MAX_COST)
                    if (cost <= MAX_COST && cost > 0f) found.add(Correction(words[index], cost, frequencies[index]))
                }
            }
        }
        return found.sortedBy { it.score }.take(limit)
    }

    companion object {
        /** How unlike a correction may be: one letter wrong, missing, extra, or two swapped. */
        const val MAX_COST = 1f

        // How much more usual the word with an apostrophe must be to replace a known word
        // without one: "can't" (160) for "cant" (70), not "I'll" (164) for "ill" (112).
        private const val APOSTROPHE_MARGIN = 60

        /**
         * How unlike a word of [length] letters a space may correct it to. A short word has few
         * letters to go wrong in, so two slips in four letters are more likely another word the
         * list lacks ("wifu" was meant as "wifi", not "with"): one slip up to four letters, two
         * neighbours' slips from five, anything up to [MAX_COST] from six.
         */
        fun mostCorrected(length: Int): Float = when {
            length <= 3 -> 0.5f
            length == 4 -> 0.6f
            length == 5 -> 0.9f
            else -> MAX_COST
        }

        private fun bucket(first: Char, length: Int): Long = (first.code.toLong() shl 32) or length.toLong()

        /** Reads `word<TAB>frequency` lines. */
        fun parse(text: String): WordList {
            val entries = ArrayList<Pair<String, Int>>(text.length / 12)
            for (line in text.lineSequence()) {
                val tab = line.indexOf('\t')
                if (tab <= 0) continue
                entries.add(line.substring(0, tab) to (line.substring(tab + 1).toIntOrNull() ?: 0))
            }
            return WordList(entries)
        }
    }
}

/** A word a typed one may have been meant as, [cost] apart on the keys. */
data class Correction(val word: String, val cost: Float, val frequency: Int) {
    /**
     * Lower is better: a close word beats a frequent one, a frequent one a rare one. A word
     * that only lacks its dots or its apostrophe ("mussen", "im" in English) was almost surely
     * meant, whatever frequent word a neighbouring key would make of it ("in").
     */
    val score: Float get() = cost * 120f - frequency - if (cost <= KeyNeighbours.MARK_ONLY) 100f else 0f
}

/** How near the letters of a layout are to each other, for corrections. */
class KeyNeighbours(rows: List<String>, offsets: List<Float>) {
    private val places = HashMap<Char, Pair<Float, Float>>()

    init {
        rows.forEachIndexed { r, row -> row.forEachIndexed { c, char -> places[char] = (c + offsets[r]) to r.toFloat() } }
    }

    /** The letters next to [char]. */
    fun near(char: Char): List<Char> {
        val at = places[char] ?: return emptyList()
        return places.filter { (other, place) -> other != char && span(at, place) < 1.3f }.keys.toList()
    }

    private fun span(a: Pair<Float, Float>, b: Pair<Float, Float>): Float {
        val dx = a.first - b.first
        val dy = a.second - b.second
        return sqrt(dx * dx + dy * dy)
    }

    /** What putting [b] for [a] costs: little for an umlaut's base or a neighbour, 1 for any other. */
    private fun substitution(a: Char, b: Char): Float {
        if (a == b) return 0f
        if (UMLAUTS[a] == b || UMLAUTS[b] == a) return 0.2f
        val pa = places[a] ?: return 1f
        val pb = places[b] ?: return 1f
        return if (span(pa, pb) < 1.3f) 0.45f else 1f
    }

    /**
     * A weighted edit distance between [a] and [b]: substitutions by [substitution], a letter
     * more or less 0.8 (0.5 for a doubled one, 0.2 for an apostrophe), two swapped 0.6. Stops early once it is above
     * [limit], and answers something above it then.
     */
    fun distance(a: String, b: String, limit: Float): Float {
        if (abs(a.length - b.length) > 1) return limit + 1f
        val width = b.length + 1
        var previous2 = FloatArray(width)
        var previous = FloatArray(width) { it * INSERT }
        var current = FloatArray(width)
        for (i in 1..a.length) {
            current[0] = i * INSERT
            var best = current[0]
            for (j in 1..b.length) {
                val ca = a[i - 1]
                val cb = b[j - 1]
                val delete = previous[j] + if (ca == '\'') APOSTROPHE else if (i >= 2 && a[i - 2] == ca) DOUBLED else INSERT
                val insert = current[j - 1] + if (cb == '\'') APOSTROPHE else if (j >= 2 && b[j - 2] == cb) DOUBLED else INSERT
                var value = min(min(delete, insert), previous[j - 1] + substitution(ca, cb))
                if (i >= 2 && j >= 2 && ca == b[j - 2] && a[i - 2] == cb && ca != cb) value = min(value, previous2[j - 2] + SWAP)
                current[j] = value
                if (value < best) best = value
            }
            if (best > limit) return limit + 1f
            val spare = previous2
            previous2 = previous
            previous = current
            current = spare
        }
        return previous[b.length]
    }

    companion object {
        /** The most two words are apart that differ only in an umlaut's dots or an apostrophe. */
        const val MARK_ONLY = 0.25f
        private const val INSERT = 0.8f
        private const val DOUBLED = 0.5f
        private const val APOSTROPHE = 0.2f
        private const val SWAP = 0.6f
        private val UMLAUTS = mapOf('ä' to 'a', 'ö' to 'o', 'ü' to 'u', 'ß' to 's')

        /** The letters of [language]'s layout, in rows as the keys are staggered. */
        fun of(language: KeyboardLanguage): KeyNeighbours = when (language) {
            KeyboardLanguage.German -> KeyNeighbours(listOf("qwertzuiopü", "asdfghjklöä", "yxcvbnm"), listOf(0f, 0.25f, 0.75f))
            KeyboardLanguage.English -> KeyNeighbours(listOf("qwertyuiop", "asdfghjkl", "zxcvbnm"), listOf(0f, 0.25f, 0.75f))
        }
    }
}

/**
 * Words the user typed that the word list does not have (names, slang), kept on the phone only,
 * in the keyboard's settings, and never from a field that asked not to learn. A word is offered
 * once it was typed twice.
 */
class LearnedWords(private val settings: SettingsStore) {
    private val counts = LinkedHashMap<String, Int>()

    init {
        for (line in settings.lines(KEY)) {
            val tab = line.indexOf('\t')
            if (tab > 0) counts[line.substring(0, tab)] = line.substring(tab + 1).toIntOrNull() ?: 1
        }
    }

    /** Whether [word] was typed often enough to be offered. */
    fun knows(word: String): Boolean = (counts[word] ?: 0) >= OFFERED

    /** Learned words that start with [prefix], most used first. */
    fun completions(prefix: String, limit: Int): List<String> =
        counts.filter { (word, count) -> count >= OFFERED && word.length > prefix.length && word.startsWith(prefix, ignoreCase = true) }
            .entries.sortedByDescending { it.value }.take(limit).map { it.key }

    /** [word] was typed (or kept against a correction, [times] 2). */
    fun record(word: String, times: Int = 1) {
        if (word.length < 2 || word.length > 40) return
        counts[word] = (counts[word] ?: 0) + times
        if (counts.size > LIMIT) {
            val least = counts.minByOrNull { it.value }?.key
            if (least != null) counts.remove(least)
        }
        settings.setLines(KEY, counts.entries.map { "${it.key}\t${it.value}" })
    }

    /** Every word kept, the most typed first. */
    fun all(): List<String> = counts.entries.sortedByDescending { it.value }.map { it.key }

    /** Forgets [word]. */
    fun forget(word: String) {
        if (counts.remove(word) != null) settings.setLines(KEY, counts.entries.map { "${it.key}\t${it.value}" })
    }

    /** Forgets every learned word. */
    fun clear() {
        counts.clear()
        settings.remove(KEY)
    }

    private companion object {
        const val KEY = "keyboard.learned"
        const val OFFERED = 2
        const val LIMIT = 500
    }
}

/**
 * Which word the user typed after which, kept on the phone only, in the keyboard's settings,
 * and never from a field that asked not to learn: the words offered after a space. The word
 * lists of LatinIME carry no pairs, so these come from the user's own typing alone.
 */
class NextWords(private val settings: SettingsStore) {
    // Keyed by the first word in lowercase; the next word as it was written.
    private val pairs = LinkedHashMap<String, LinkedHashMap<String, Int>>()

    init {
        for (line in settings.lines(KEY)) {
            val parts = line.split('\t')
            if (parts.size == 3) pairs.getOrPut(parts[0]) { LinkedHashMap() }[parts[1]] = parts[2].toIntOrNull() ?: 1
        }
    }

    /** How many pairs are kept. */
    val size: Int get() = pairs.values.sumOf { it.size }

    /** [next] was typed right after [previous]. */
    fun record(previous: String, next: String) {
        if (previous.length > 40 || next.length > 40 || next.isEmpty()) return
        val after = pairs.getOrPut(previous.lowercase()) { LinkedHashMap() }
        after[next] = (after[next] ?: 0) + 1
        if (size > LIMIT) evict()
        save()
    }

    /** The words typed after [previous], most often first. */
    fun after(previous: String, limit: Int): List<String> =
        pairs[previous.lowercase()]?.entries?.sortedByDescending { it.value }?.take(limit)?.map { it.key } ?: emptyList()

    /** Forgets every pair [word] is in. */
    fun forget(word: String) {
        val lower = word.lowercase()
        var changed = pairs.remove(lower) != null
        for (after in pairs.values) changed = after.keys.removeAll { it.lowercase() == lower } || changed
        pairs.values.removeAll { it.isEmpty() }
        if (changed) save()
    }

    /** Forgets every pair. */
    fun clear() {
        pairs.clear()
        settings.remove(KEY)
    }

    private fun evict() {
        var least: Pair<String, String>? = null
        var count = Int.MAX_VALUE
        for ((previous, after) in pairs) for ((next, n) in after) if (n < count) { count = n; least = previous to next }
        val (previous, next) = least ?: return
        pairs[previous]?.remove(next)
        if (pairs[previous]?.isEmpty() == true) pairs.remove(previous)
    }

    private fun save() {
        settings.setLines(KEY, pairs.flatMap { (previous, after) -> after.map { (next, n) -> "$previous\t$next\t$n" } })
    }

    private companion object {
        const val KEY = "keyboard.next"
        const val LIMIT = 1000
    }
}

/**
 * The word right before the caret when a single space follows it, the context for the next
 * word; `null` after a sentence's end, two spaces, or anything but letters.
 */
internal fun wordBeforeSpace(before: String): String? {
    if (!before.endsWith(" ") || before.endsWith("  ")) return null
    val text = before.dropLast(1)
    var start = text.length
    while (start > 0 && !text[start - 1].isWhitespace()) start--
    val word = text.substring(start)
    return word.takeIf { it.isNotEmpty() && it[0].isLetter() && it.all { c -> c.isLetter() || c == '\'' || c == '\u2019' } }
}

/**
 * Everyday words LatinIME's lists of 2014 lack or rank below their 50,000 most frequent
 * (`app`, `wifi`, `WhatsApp`, and in German most of what a message is made of), so that they
 * are neither corrected away nor missing among the completions. Added to the list of each
 * language when it loads.
 */
object EverydayWords {
    private const val FREQUENCY = 120

    // Names and abbreviations, written the same in both languages.
    private val names = listOf("WhatsApp", "Signal", "WiFi", "USB", "PDF", "QR", "Bluetooth")

    // German nouns take their capital.
    private val german = names + listOf(
        "ok", "okay", "online", "offline", "App", "Apps", "WLAN", "Emoji", "Emojis", "Smartphone", "Laptop", "Tablet",
        "Login", "Download", "Update", "Updates", "Chat", "Chats", "Podcast", "Selfie", "Hashtag", "Browser", "Link",
        "Links", "Mail", "Mails", "Akku", "Handy", "Screenshot", "Feedback", "Account", "Backup", "Cloud", "Server",
        "Website", "Passwort",
    )
    private val english = names + listOf(
        "ok", "okay", "online", "offline", "app", "apps", "wifi", "email", "emails", "emoji", "emojis", "smartphone",
        "laptop", "tablet", "login", "download", "upload", "update", "updates", "chat", "chats", "podcast", "selfie",
        "hashtag", "browser", "link", "links", "screenshot", "feedback", "account", "backup", "cloud", "server", "website",
    )

    // What people write to each other. LatinIME's German list reads like an encyclopedia: it
    // has "Jahrhundert" and "Gemeinde" and lacks "hallo", "danke", "Abend", "Mama" and nearly
    // every verb as "ich" and "du" say it ("komme", "kommst", "komm"), so a message's most
    // usual words were corrected into others. Written for the keyboard, not taken from a list.
    private val germanTalk = (
        // Greetings, thanks and the sounds of a chat.
        "hallo hi hey servus moin tschüss tschau ciao baba danke dankeschön bitteschön sorry okay lol haha hahaha hihi " +
            "hm hmm mhm aha achso oje ups wow yeah nice mega geil krass nee nö jo joa naja gell juhu hurra tja puh uff jep " +
            "MfG evtl hoffentlich übrigens irgendwas irgendwer nix bissl bisschen übermorgen vorgestern heuer leiwand " +
            // People, times, food and things, with their capitals.
            "Mama Papa Mami Papi Oma Opa Schatzi Bussi Abend Abends Vormittag Mittag Feierabend Glückwunsch Glückwünsche " +
            "Grüße Kuss Küsschen Umarmung Pizza Pasta Burger Döner Kebab Nudeln Pommes Schnitzel Salat Kuchen Semmel " +
            "Brötchen Jause Sackerl Bus Uni Handynummer Geburtstagsfeier Arzttermin Einkauf Einkaufsliste Supermarkt " +
            // Verbs as "ich" and "du" say them, and as they ask for something.
            "bin bist hab habe hast komme kommst komm gehe gehst geh fahre fährst fahr mache machst mach sage sagst sag " +
            "schaue schaust schau gucke guckst guck warte wartest wart freue freust freu melde meldest meld rufe rufst ruf " +
            "schicke schickst schick schreibe schreibst schreib denke denkst denk glaube glaubst glaub finde findest find " +
            "brauche brauchst brauch weiß weißt kann kannst könnte könntest will willst wollte wolltest muss musst müsste " +
            "müsstest soll sollst sollte solltest darf darfst mag magst möchte möchtest werde wirst würde würdest war warst " +
            "wäre wärst hatte hattest hätte hättest sehe siehst sieh gebe gibst gib nehme nimmst nimm esse isst iss trinke " +
            "trinkst schlafe schläfst schlaf arbeite arbeitest spiele spielst lerne lernst kaufe kaufst kauf hole holst hol " +
            "bringe bringst bring treffe triffst höre hörst hör lese liest lies frage fragst frag helfe hilfst hilf liebe " +
            "liebst vermisse vermisst hoffe hoffst meine meinst verstehe verstehst bleibe bleibst bleib laufe läufst lauf " +
            "stehe stehst steh liege liegst sitze sitzt lasse lässt lass tue tust tu passe passt schaffe schaffst koche " +
            "kochst probiere probierst versuche versuchst fühle fühlst wünsche wünschst gratuliere entschuldige fehlst " +
            "kenne kennst heiße heißt wohne wohnst suche suchst zeige zeigst zeig erzähle erzählst erzähl rede redest " +
            "spreche sprichst sprich schmeckt dauert klappt stimmt funktioniert interessiert " +
            // Two words drawn into one.
            "geht's gibt's war's hab's mach's wär's wie's wenn's hat's ist's"
        ).split(' ')

    private val englishTalk =
        "lol haha yep nope gonna wanna gotta kinda hmm grandma grandpa omg idk tbh thx pls brb btw yay ugh oops".split(' ')

    /** The words added to [language]'s list. */
    fun of(language: KeyboardLanguage): List<Pair<String, Int>> =
        (if (language == KeyboardLanguage.German) german + germanTalk else english + englishTalk).map { it to FREQUENCY }
}
