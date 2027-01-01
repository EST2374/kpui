package dev.kpui.examples.keyboard

import dev.kpui.SettingsStore
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * The words of a language with how often they are used (0 to 255, LatinIME's scale), for
 * suggestions and corrections. One with 0 is known, so it is left as it is typed, and never
 * offered. Parsed from `word<TAB>frequency` lines, sorted by the lowercase word, as
 * `examples/keyboard-android/scripts/keyboard_words.py` writes them from AOSP LatinIME's lists.
 *
 * The lists are long (200,000 words in German, where every noun has its compounds and every
 * adjective its endings), so the words are no strings here but one run of letters in
 * alphabetical order, and a correction goes through them as through a tree, leaving out all
 * that begin too far from what was typed.
 */
class WordList private constructor(
    words: Packed,
    // Of a list raised for its user ([raised]): the list as it was, and the words raised.
    private val everyone: WordList? = null,
    private val own: WordList? = null,
) {
    constructor(entries: List<Pair<String, Int>>) : this(Packer().also { for ((word, frequency) in entries) it.add(word, frequency) }.packed())

    // The words in lowercase, one behind the other, and where each begins (and the last ends).
    private val letters = words.letters
    private val starts = words.starts
    private val frequencies = words.frequencies

    // How each is written: small, with a capital first, or as in [odd] ("USB", "WhatsApp").
    private val spelling = words.spelling
    private val odd = words.odd

    /** How many words the list has. */
    val size: Int get() = frequencies.size

    /**
     * This list with the words of [extra] as they are written there, as frequent as they are
     * there where the list lacks them or uses them less: "frage" is added beside "Frage", so
     * that the verb typed small is not taken for the noun ([capitalFor]).
     */
    fun plus(extra: List<Pair<String, Int>>): WordList {
        val rarer = HashSet<Int>()
        val added = extra.distinctBy { it.first.lowercase() }.filter { (word, frequency) ->
            val at = written(word)
            if (at >= 0 && frequencyAt(at) < frequency) rarer.add(at)
            at < 0 || at in rarer
        }.sortedBy { it.first.lowercase() }
        if (added.isEmpty()) return this
        val all = Packer(letters.size + added.sumOf { it.first.length }, size + added.size)
        var at = 0
        for ((word, frequency) in added) {
            val small = word.lowercase()
            // Words of the same letters stand by how often they are used.
            val before = firstAt(small).let { first -> (first until size).firstOrNull { !isWord(it, small) || frequencyAt(it) < frequency } ?: size }
            while (at < before) if (at++ !in rarer) all.add(this, at - 1)
            all.add(word, frequency)
        }
        while (at < size) if (at++ !in rarer) all.add(this, at - 1)
        return WordList(all.packed())
    }

    // How often all the words of the list are used, in the measure of [use].
    private val used: Double by lazy {
        var sum = 0.0
        for (index in 0 until size) sum += USES[frequencyAt(index)]
        sum
    }

    /**
     * This list for someone who wrote its words as often as [counts] says (in lowercase): those
     * written more often than others write them are as frequent here as that makes them. The
     * list is an average of everyone and counts as [EVERYONE] words written, so what someone wrote
     * counts little at first and more with every word. No word becomes rarer, and one that is
     * known but never offered stays so.
     */
    internal fun raised(counts: Map<String, Int>): WordList {
        val written = counts.values.sum()
        val raised = frequencies.copyOf()
        val more = ArrayList<Pair<Int, Int>>()
        for ((word, count) in counts) {
            if (count < OwnFrequencies.LEAST) continue
            val first = firstAt(word)
            var at = first
            var most = 0
            while (at < size && isWord(at, word)) most = maxOf(most, frequencyAt(at++))
            if (most == 0) continue
            val average = USES[most] / used
            val steps = ln((count + EVERYONE * average) / ((written + EVERYONE) * average)) / ln(STEP)
            val up = min(steps.toInt(), RAISED_MOST)
            if (up <= 0) continue
            // "frage" and "Frage" alike: which of them is meant is not told by how often.
            for (index in first until at) if (frequencyAt(index) > 0) {
                raised[index] = min(frequencyAt(index) + up, 255).toByte()
                more += index to frequencyAt(index) + up
            }
        }
        if (more.isEmpty()) return this
        val words = Packer(wordCount = more.size + 1)
        for ((index, frequency) in more.sortedBy { it.first }) words.add(this, index, min(frequency, 255))
        return WordList(Packed(letters, starts, raised, spelling, odd), this, WordList(words.packed()))
    }

    /** The frequency of [word] in any case, or -1 when the list does not have it. */
    fun frequency(word: String): Int {
        val index = find(word.lowercase())
        return if (index < 0) -1 else frequencyAt(index)
    }

    /**
     * How usual [typed] is as it was typed, or -1: an abbreviation typed small is hardly it ("sas"
     * was meant as "das").
     */
    internal fun usualAs(typed: String): Int {
        val index = find(typed.lowercase())
        return if (index < 0) -1 else if (isAbbreviation(index) && typed == typed.lowercase()) min(frequencyAt(index), USUAL - 1) else frequencyAt(index)
    }

    /** Whether [word] is one of the few hundred words that make up half of all that is written. */
    fun isEverywhere(word: String): Boolean = frequency(word) >= EVERYWHERE

    /** Whether [word] is one of the most usual, which are never taken for a slip. */
    fun isUsual(word: String): Boolean {
        val index = find(word.lowercase())
        return index >= 0 && frequencyAt(index) >= USUAL && !(isAbbreviation(index) && word == word.lowercase())
    }

    /** The word as the list writes it (a noun with its capital), or [word] when it has none. */
    fun spelled(word: String): String {
        val index = find(word.lowercase())
        return if (index < 0) word else wordAt(index)
    }

    /**
     * The capital the list writes [typed] with, when [typed] was written small and the list has
     * the word only with its capital: a German noun ("haus" for "Haus"), a name ("berlin"), the
     * English "I". `null` where the list has it small too, unless it is far rarer so (LatinIME
     * found some "american" too), and for abbreviations ("ag", "ok"): those two letters may be a
     * word the list lacks.
     */
    fun capitalFor(typed: String): String? {
        if (typed.isEmpty() || typed != typed.lowercase()) return null
        var at = firstAt(typed)
        var capital = -1
        var small = -1
        while (at < size && isWord(at, typed)) {
            if (spelling[at] == SMALL) small = frequencyAt(at)
            if (spelling[at] == CAPITAL && (typed.length >= 3 || typed == "i")) capital = frequencyAt(at)
            at++
        }
        if (capital < 0 || small >= 0 && capital - small < CAPITAL_MARGIN) return null
        return typed.replaceFirstChar { it.uppercaseChar() }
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
            if (index >= 0 && frequencyAt(index) > most) {
                most = frequencyAt(index)
                best = wordAt(index)
            }
        }
        return best
    }

    /**
     * [typed] with the "ß" it has "ss" for, where the list has that word and uses it far more
     * than [typed] itself, which it knows as the Swiss write it ("gross" for "groß", "Strasse").
     * Not "Masse" for "Maße" or "floss" for "Floß": those are words of their own.
     */
    fun withSharpS(typed: String): String? {
        val small = typed.lowercase()
        var from = small.indexOf("ss")
        if (from < 0) return null
        var best: String? = null
        var most = frequency(typed) + SHARP_S_MARGIN - 1
        while (from >= 0) {
            val index = find(small.substring(0, from) + "ß" + small.substring(from + 2))
            if (index >= 0 && frequencyAt(index) > most) {
                most = frequencyAt(index)
                best = wordAt(index)
            }
            from = small.indexOf("ss", from + 1)
        }
        return best
    }

    /**
     * [typed] with the dots it lacks, where it was written small and is only a name or a rare
     * noun so, and the word with an umlaut is far more usual ("gluck" for "Glück", "mueller"
     * for "Müller"). With its capital the name was meant, and "schon" and "zahlt" are words of
     * their own, which nothing here tells from "schön" and "zählt".
     */
    fun withUmlaut(typed: String): String? {
        if (capitalFor(typed) == null) return null
        val own = frequency(typed)
        var best: String? = null
        var most = -1
        fun consider(word: String, margin: Int) {
            val index = find(word)
            if (index < 0 || frequencyAt(index) < maxOf(own + margin, most + 1)) return
            most = frequencyAt(index)
            best = wordAt(index)
        }
        for (i in typed.indices) {
            val dotted = KeyNeighbours.dotted(typed[i]) ?: continue
            val before = typed.substring(0, i) + dotted
            consider(before + typed.substring(i + 1), DOTS_MARGIN)
            if (typed.getOrNull(i + 1) == 'e') consider(before + typed.substring(i + 2), TWO_FOR_ONE_MARGIN)
        }
        return best
    }

    /** Where the list has [word] written exactly so, or -1. */
    private fun written(word: String): Int {
        val small = word.lowercase()
        var at = firstAt(small)
        while (at < size && isWord(at, small)) if (wordAt(at++) == word) return at - 1
        return -1
    }

    private fun frequencyAt(index: Int): Int = frequencies[index].toInt() and 0xFF

    private fun lengthAt(index: Int): Int = starts[index + 1] - starts[index]

    private fun wordAt(index: Int): String {
        if (spelling[index] == ODD) return odd.getValue(index)
        val small = letters.concatToString(starts[index], starts[index + 1])
        return if (spelling[index] == CAPITAL) small.replaceFirstChar { it.uppercaseChar() } else small
    }

    /** Whether the word at [index] is [word], given in lowercase. */
    private fun isWord(index: Int, word: String): Boolean = lengthAt(index) == word.length && startsWith(index, word)

    private fun startsWith(index: Int, prefix: String): Boolean {
        if (lengthAt(index) < prefix.length) return false
        val start = starts[index]
        for (i in prefix.indices) if (letters[start + i] != prefix[i]) return false
        return true
    }

    // The first place whose word is not before [word] (in lowercase).
    private fun firstAt(word: String): Int {
        var low = 0
        var high = size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (isBefore(mid, word)) low = mid + 1 else high = mid
        }
        return low
    }

    private fun isBefore(index: Int, word: String): Boolean {
        val start = starts[index]
        val length = lengthAt(index)
        for (i in 0 until min(length, word.length)) {
            val apart = letters[start + i].compareTo(word[i])
            if (apart != 0) return apart < 0
        }
        return length < word.length
    }

    // The first place after [index] whose word does not begin with the same [count] letters.
    private fun afterPrefix(index: Int, count: Int): Int {
        // Mostly few words share a prefix: looked for in growing steps from here.
        var low = index + 1
        var step = 1
        while (low + step <= size && samePrefix(index, low + step - 1, count)) {
            low += step
            step *= 2
        }
        var high = min(low + step - 1, size)
        while (low < high) {
            val mid = (low + high) ushr 1
            if (samePrefix(index, mid, count)) low = mid + 1 else high = mid
        }
        return low
    }

    private fun samePrefix(a: Int, b: Int, count: Int): Boolean {
        if (lengthAt(b) < count) return false
        for (i in 0 until count) if (letters[starts[a] + i] != letters[starts[b] + i]) return false
        return true
    }

    private fun find(word: String): Int {
        val at = firstAt(word)
        return if (at < size && isWord(at, word)) at else -1
    }

    /**
     * Words that [typed] may have been meant as, best first, by how far apart they are on
     * [keys] and how often they are used: a neighbour's letter, a missing or extra letter, two
     * letters swapped, an umlaut typed without its dots. [landings] says where in its key the
     * finger landed for each letter of [typed], where that is known: a letter hit at its edge
     * was more likely meant as the one beside it than a letter hit in its middle.
     */
    fun corrections(typed: String, keys: KeyNeighbours, limit: Int, landings: List<Landing?> = emptyList()): List<Correction> {
        val word = typed.lowercase()
        val found = ArrayList<Correction>()
        val shortest = KeyNeighbours.shortest(word) - 1
        eachNear(word, keys, landings, begins = false) { index, slips ->
            val length = lengthAt(index)
            if (length in shortest..word.length + 1) {
                val cost = slips.cost(length)
                if (cost <= MAX_COST && cost > 0f && frequencyAt(index) > 0) found.add(Correction(wordAt(index), cost, frequencyAt(index)))
            }
        }
        return found.sortedBy { it.score }.take(limit)
    }

    /**
     * Words that [typed] may be the beginning of, best first: those it begins as it stands, and
     * those it begins but for a slip on [keys] ("tre" for "travel"), as [corrections] judges
     * them. What it costs to get from [typed] to the word's beginning is the [Correction.cost].
     */
    fun goingOn(typed: String, keys: KeyNeighbours, limit: Int, landings: List<Landing?> = emptyList()): List<Correction> {
        val word = typed.lowercase()
        // The best so far, best first: a letter or two begin tens of thousands of words.
        val best = IntArray(limit)
        val costs = FloatArray(limit)
        val scores = FloatArray(limit)
        var found = 0
        val shortest = KeyNeighbours.shortest(word)
        eachNear(word, keys, landings, begins = true) { index, slips ->
            val length = lengthAt(index)
            val frequency = frequencyAt(index)
            if (length <= shortest || frequency == 0) return@eachNear
            val cost = slips.begun(min(word.length + 1, length - 1))
            // One no longer than what was typed goes on from it only where two letters are one of its own ("gruess", "Grüße").
            if (cost > if (length <= word.length) KeyNeighbours.TWO_FOR_ONE * (word.length - shortest) else MAX_BEGUN) return@eachNear
            val score = cost * COST - frequency
            if (found == limit && score >= scores[limit - 1]) return@eachNear
            var at = if (found < limit) found++ else limit - 1
            while (at > 0 && scores[at - 1] > score) {
                best[at] = best[at - 1]
                costs[at] = costs[at - 1]
                scores[at] = scores[at - 1]
                at--
            }
            best[at] = index
            costs[at] = cost
            scores[at] = score
        }
        return List(found) { Correction(wordAt(best[it]), costs[it], frequencyAt(best[it])) }
    }

    /**
     * Runs [action] for each word that may cost [MAX_COST] or less against [word], or, where
     * [begins], whose beginning costs [MAX_BEGUN] or less, with what its letters cost: all of
     * them, or one more than [word] has.
     */
    private inline fun eachNear(word: String, keys: KeyNeighbours, landings: List<Landing?>, begins: Boolean, action: (index: Int, slips: Slips) -> Unit) {
        if (word.isEmpty()) return
        val slips = Slips(word, keys, landings.takeIf { it.size == word.length })
        // A word begins with the letter typed, one beside it, or the umlaut whose dots were left out ("uber").
        for (first in (keys.near(word[0]) + word[0] + listOfNotNull(KeyNeighbours.dotted(word[0]))).distinct()) {
            // The words stand in alphabetical order, so each shares its first letters, and what
            // they cost, with the one before it; where those cost too much, all that begin with
            // them are left out at once.
            var known = 0
            var index = firstAt(first.toString())
            while (index < size && letters[starts[index]] == first) {
                val start = starts[index]
                val length = lengthAt(index)
                var at = 0
                while (at < known && at < length && slips.letter(at) == letters[start + at]) at++
                var near = true
                while (near && at < length && at <= word.length) {
                    near = slips.put(at, letters[start + at++], MAX_COST) || begins && slips.begun(at) <= MAX_BEGUN
                }
                known = at
                if (!near) {
                    index = afterPrefix(index, at)
                    continue
                }
                action(index, slips)
                index++
            }
        }
    }

    /**
     * The word [typed] was meant as where several of its letters are those of keys beside the
     * ones meant: more of them than [corrections] reaches, in a word long enough that hardly
     * another is as near ("schilsrneut" for "Schularbeit", "dxhile" for "Schule"). Thumbs in a
     * hurry miss every fifth key, so a long word has three slips often enough, and none of them
     * is far from its key.
     *
     * Where the fingers landed tells ([landings]; `null` where that is not known): each letter
     * that is another was hit, taken together, nearer the key meant than its own key's middle.
     * A word the list lacks that was typed right has its letters hit where they are, and stays.
     * `null` too where another word is nearly as likely, where only the ending differs
     * ([onlyEnding]: the list lacks many forms of a word), and for what reads as words put
     * together ([isJoined], [isDerived]).
     */
    fun slipped(typed: String, keys: KeyNeighbours, landings: List<Landing?>): Correction? {
        val word = typed.lowercase()
        val n = word.length
        if (n < SEVERAL_FROM || landings.size != n || word.length != typed.length || word.any { !it.isLetter() } || frequency(word) >= 0) return null
        val slips = n / 2
        // Others are looked at a little further off than the word may be: whether it is the only one.
        val most = slips * PER_SLIP + SEVERAL_AHEAD / COST
        var best = -1
        var bestCost = 0f
        var bestSlips = 0
        var bestScore = Float.MAX_VALUE
        var nextScore = Float.MAX_VALUE
        val path = CharArray(n)
        val costs = FloatArray(n + 1)
        val counts = IntArray(n + 1)
        for (first in (keys.near(word[0]) + word[0] + listOfNotNull(KeyNeighbours.dotted(word[0]))).distinct()) {
            // As in [eachNear]: a word shares its first letters, and what they cost, with the one before.
            var known = 0
            var index = firstAt(first.toString())
            while (index < size && letters[starts[index]] == first) {
                val start = starts[index]
                val length = lengthAt(index)
                var at = 0
                while (at < known && at < length && path[at] == letters[start + at]) at++
                var near = true
                while (near && at < length && at < n) {
                    val letter = letters[start + at]
                    path[at] = letter
                    val landing = landings[at]
                    val cost = if (letter == word[at]) 0f else if (landing == null) KeyNeighbours.OTHER else keys.substitution(word[at], letter, landing)
                    costs[at + 1] = costs[at] + cost
                    // Dots left out are no slip of a finger.
                    counts[at + 1] = counts[at] + if (cost > KeyNeighbours.MARK_ONLY) 1 else 0
                    near = cost < KeyNeighbours.OTHER && costs[at + 1] <= most && counts[at + 1] <= slips + 1
                    at++
                }
                known = at
                if (!near) {
                    index = afterPrefix(index, at)
                    continue
                }
                if (length > n) {
                    index = afterPrefix(index, n)
                    continue
                }
                val frequency = frequencyAt(index)
                if (length == n && counts[n] > 0 && frequency > 0) {
                    val score = costs[n] * COST - frequency
                    if (score < bestScore) {
                        nextScore = bestScore
                        best = index
                        bestCost = costs[n]
                        bestSlips = counts[n]
                        bestScore = score
                    } else if (score < nextScore) nextScore = score
                }
                index++
            }
        }
        if (best < 0 || bestSlips < 2 || bestSlips > slips || bestCost > bestSlips * PER_SLIP || nextScore < bestScore + SEVERAL_AHEAD) return null
        val meant = Correction(wordAt(best), bestCost, frequencyAt(best))
        if (meant.frequency < leastCorrected(n) || meant.word.none { it.isLowerCase() } || onlyEnding(typed, meant.word) || isJoined(word) || isDerived(word)) return null
        return meant
    }

    /**
     * The words used most and those used often, which are gone through first for a stroke
     * ([swiped]): what the best of them cost leaves out nearly all of the rest at their first letters.
     */
    private val usual: List<WordList> by lazy {
        if (size < FEW) return@lazy emptyList()
        (0 until OFTEN.lastIndex).map { i ->
            val words = Packer()
            for (index in 0 until size) if (frequencyAt(index) in OFTEN[i + 1] until OFTEN[i]) words.add(this, index)
            WordList(words.packed())
        }
    }

    /** Makes ready what [swiped] and [raised] need, so that the first stroke does not wait for it. */
    internal fun prepareSwipes() {
        usual
        used
    }

    /**
     * The likeliest words to have been drawn in one stroke, best first and [limit] at most, by
     * what the stroke [costs] for each and how often it is used. Those far less likely than the
     * best are left out, and so are those that score [under] or more, which are not even looked at closely.
     */
    internal fun swiped(costs: SwipeCosts, limit: Int, under: Float = SwipeCosts.NEVER): List<Swiped> {
        val best = Best(limit, under)
        // The user's own first, as they are the likeliest; they are found again among the others,
        // as usual as those are with everyone, and count once.
        own?.swiped(costs, best, OFTEN[0] - 1)
        (everyone ?: this).swiped(costs, best)
        return best.words().distinctBy { it.word }
    }

    private fun swiped(costs: SwipeCosts, best: Best) {
        usual.forEachIndexed { i, words -> words.swiped(costs, best, OFTEN[i] - 1) }
        swiped(costs, best, if (usual.isEmpty()) OFTEN[0] - 1 else OFTEN.last() - 1)
    }

    // The best words found for a stroke so far, best first.
    private class Best(val limit: Int, private val under: Float) {
        private val lists = arrayOfNulls<WordList>(limit)
        private val places = IntArray(limit)
        private val scores = FloatArray(limit)
        private var found = 0

        /** The score a word must stay under to be among them. */
        val most: Float get() = if (found == 0) under else minOf(under, scores[0] + SWIPED_APART, if (found == limit) scores[limit - 1] else SwipeCosts.NEVER)

        fun add(list: WordList, index: Int, score: Float) {
            var at = if (found < limit) found++ else limit - 1
            while (at > 0 && scores[at - 1] > score) {
                scores[at] = scores[at - 1]
                places[at] = places[at - 1]
                lists[at] = lists[at - 1]
                at--
            }
            scores[at] = score
            places[at] = index
            lists[at] = list
        }

        fun words(): List<Swiped> = (0 until found).filter { scores[it] <= scores[0] + SWIPED_APART }.map { Swiped(lists[it]!!.wordAt(places[it]), scores[it]) }
    }

    /** Goes through the words that are as usual as [to] or less for the [best] of them. */
    private fun swiped(costs: SwipeCosts, best: Best, to: Int) {
        // As in [corrections]: a beginning that already costs too much leaves out all its words.
        var known = 0
        var index = 0
        while (index < size) {
            val start = starts[index]
            val length = lengthAt(index)
            var at = 0
            while (at < known && at < length && costs.letter(at) == letters[start + at]) at++
            var near = true
            // The most a word may cost that is as usual as any here.
            val most = min(costs.costOf(best.most + to * SwipeCosts.USED), costs.most)
            while (near && at < length) near = costs.put(at, letters[start + at++]) <= most
            known = at
            if (!near) {
                index = afterPrefix(index, at)
                continue
            }
            val frequency = frequencyAt(index)
            if (frequency in 1..to && length > 1) {
                val cost = costs.cost(length)
                val score = costs.doubt(cost) - frequency * SwipeCosts.USED
                if (cost <= costs.most && score < best.most) best.add(this, index, score)
            }
            index++
        }
    }

    /**
     * What a space puts in place of [typed], or `null` to keep it: the best of [corrections]
     * that is near enough and usual enough. No list has every word, German least of all, so a
     * word that reads like one is changed only where the finger was all but on another key: one
     * the list has, but hardly ever sees ("ind" for "und"), one that differs from the
     * correction in its ending alone ("tierischem" is not "tierischen"), and one made of two
     * or three others ([isJoined]: "Schneeregen", "Teetasse", which is no "Terrasse"). A usual word is changed only into one of the hundred that are in every
     * other sentence, where the finger was all but on another key ("det" for "der", "yo" for "to"),
     * and never one that is common itself ("mir" for "mit").
     *
     * [elsewhere] is how usual [typed] is in another language that may be meant, or -1.
     */
    fun correction(typed: String, corrections: List<Correction>, elsewhere: Int = -1): Correction? {
        val own = maxOf(usualAs(typed), elsewhere)
        // One that is never offered (a frequency of 0) was meant so by whoever typed it.
        if (own == 0 || own >= COMMON) return null
        // Three letters or fewer: only the best of all, or nothing (a rare word one slip away,
        // "Heu" for "hsu", is no likelier than the frequent one two slips away).
        val candidates = if (typed.length <= 3) corrections.take(1) else corrections
        val compound = own < 0 && isJoined(typed.lowercase())
        // A name the list has with two letters for the umlaut is somebody's ("Krueger").
        val name = own >= 0 && typed != typed.lowercase() && written(typed) >= 0
        fun fits(it: Correction): Boolean {
            if (name && it.word.length < typed.length && it.word.any { c -> c in "äöüÄÖÜ" }) return false
            val most = when {
                own >= USUAL -> min(KeyNeighbours.AT_EDGE + (it.frequency - own - FAR_MORE_USUAL) * PER_FREQUENCY, USUAL_MOST)
                own >= 0 -> min(KeyNeighbours.AT_EDGE + (it.frequency - own - MORE_USUAL) * PER_FREQUENCY, SLIPPED_MOST)
                compound || onlyEnding(typed, it.word) -> SLIPPED
                else -> mostCorrected(typed.length, it.frequency)
            }
            // An abbreviation in capitals ("NSU") is offered, never put in by a space.
            // And no finger tells whether the dots of a usual word were left out ("schon").
            return it.cost <= most && (own < USUAL || it.cost > KeyNeighbours.MARK_ONLY && it.frequency >= FAR_COMMONER) && it.frequency >= leastCorrected(typed.length) && !(it.word.length > 1 && it.word.none { c -> c.isLowerCase() })
        }
        val first = candidates.firstOrNull(::fits) ?: return null
        // Dots or an apostrophe left out stand before every other word, until the finger says more: all but
        // on the key that makes a word far more usual, it meant that one ("sas" is "das", not "saß").
        val meant = if (first.cost > KeyNeighbours.MARK_ONLY) first
        else corrections.firstOrNull { it.cost > KeyNeighbours.MARK_ONLY && it.cost <= BESIDE_MOST && it.frequency >= first.frequency + FAR_LIKELIER && fits(it) } ?: first
        // The list has some words as the Swiss write them too: "groessere" is "größere", not "grössere".
        return withSharpS(meant.word)?.let { meant.copy(word = it) } ?: meant
    }

    /**
     * What a space puts in place of [typed], a word the list knows that would only get its capital
     * or its dots: the more usual word it is with one letter of the key beside, where the finger was
     * all but on that key. A noun typed small is far more often such a slip than itself ("fass"
     * for "dass", "warze" for "warte", "gabe" for "habe", which is no "gäbe"). `null` where it is
     * not known where the fingers landed, and where [correction] would keep the word.
     */
    fun beside(typed: String, keys: KeyNeighbours, limit: Int, landings: List<Landing?>, elsewhere: Int = -1): Correction? {
        if (landings.size != typed.length || landings.any { it == null }) return null
        return correction(typed, corrections(typed, keys, limit, landings).filter { it.cost > KeyNeighbours.MARK_ONLY && it.cost <= BESIDE_MOST }, elsewhere)
    }

    /**
     * The word to offer beside [typed], which is a word itself and stays: one that only has dots
     * more ("schön" for "schon"), or a more usual one where the finger was all but on its key.
     */
    fun nearest(typed: String, corrections: List<Correction>): Correction? {
        val own = frequency(typed)
        return corrections.firstOrNull { if (it.cost <= KeyNeighbours.MARK_ONLY) it.frequency >= USUAL else it.cost <= USUAL_MOST && it.frequency > own }
    }

    /**
     * Two words [typed] may have been meant as, where the thumb missed the space bar between
     * them: it hit nothing ("dasist"), or the letter above the bar ("dasbist"; [landings] say
     * how near the bar it was). `null` where [typed] is a word, or none of its parts are.
     *
     * German writes two words as one all the time ("aufgeben", "Haustür"), and the list has not
     * all of them. So without a letter that tells of the thumb it is [Split.sure] only where
     * one of the two is a word that others are hardly ever made with ([alone]).
     */
    fun split(typed: String, keys: KeyNeighbours, alone: LoneWords, landings: List<Landing?> = emptyList()): Split? {
        val small = typed.lowercase()
        if (frequency(small) >= 0) return null
        val landed = landings.takeIf { it.size == small.length }
        var best: Split? = null
        fun consider(first: String, second: String, cost: Float, sure: Boolean) {
            val least = min(frequency(first), frequency(second))
            if (least < PART_FREQUENCY || best.let { it != null && (it.sure && !sure || it.sure == sure && it.score <= cost * COST - least) }) return
            best = Split("${capitalFor(first) ?: first} ${capitalFor(second) ?: second}", cost, least, sure)
        }
        for (cut in 1 until small.length) {
            val first = small.substring(0, cut)
            // Of the words of one letter only the English "a" and "I" stand in a sentence.
            if (cut == 1 && first !in alone.short || frequency(first) < PART_FREQUENCY) continue
            val second = small.substring(cut)
            if (second.length > 1 || second in alone.short) {
                val sure = second in alone.last && (cut > 2 || first in alone.short) || first in alone.first && second.length > 1 && frequency(second) >= LONE_FREQUENCY
                consider(first, second, NO_SPACE, sure)
            }
            val cost = keys.spaceFor(small[cut], landed?.get(cut) ?: continue) ?: continue
            val rest = small.substring(cut + 1)
            if (rest.length > 1 || rest in alone.short) consider(first, rest, cost, cost <= SPACE_MOST)
        }
        return best
    }

    /**
     * The compound [typed] was meant as, where the list has neither it nor a word near it: two
     * words written as one, as German makes its nouns, one of them as the list has it and the
     * other with a slip in it ("Hausaufgabenhfet"). `null` where [typed] reads as words put
     * together as it stands ([isJoined]), or as one with a syllable that makes another of it
     * ([isDerived]): the list lacks far more compounds than it has, and
     * one that is right must stay.
     *
     * It is [Compound.sure], and a space writes it, where two letters are swapped or the finger
     * was nearer the key beside than its own key's middle, and no other word is as near the
     * part: which of two words was put together nothing tells. A letter more or less is how the
     * forms of one word differ, and never a slip here.
     */
    fun compound(typed: String, keys: KeyNeighbours, landings: List<Landing?> = emptyList()): Compound? {
        val small = typed.lowercase()
        if (small.length < 2 * PART - 1 || small.any { !it.isLetter() } || frequency(small) >= 0 || isJoined(small) || isDerived(small)) return null
        val landed = landings.takeIf { it.size == small.length }
        var best: Compound? = null
        // [wrong] is the part with the slip, from [from] on; [first] and [second] are the two as they were typed.
        fun consider(first: String, second: String, wrong: String, from: Int) {
            if (wrong.length < PART - 1 || frequency(wrong) >= 0 || from > 0 && wrong in SYLLABLES) return
            val near = corrections(wrong, keys, PART_TRIED, landed?.subList(from, from + wrong.length) ?: emptyList())
                .filter { it.word.length >= PART && it.frequency >= PART_USUAL && it.word.any { c -> c.isLowerCase() } }
            val slip = near.firstOrNull() ?: return
            val alone = near.none { !it.word.equals(slip.word, ignoreCase = true) && it.score < slip.score + PART_AHEAD }
            if (slip.cost > if (alone) PART_ALONE else PART_SLIP) return
            val meant = slip.word.lowercase()
            val joined = if (from == 0) meant + first.substring(wrong.length) + second else first + meant
            if (onlyEnding(wrong, meant) || onlyEnding(small, joined)) return
            val sure = alone && (slip.cost <= PART_SURE || swapped(wrong, meant))
            val word = when {
                frequency(joined) >= 0 -> spelled(joined)
                capitalFor(if (from == 0) second else meant) != null -> joined.replaceFirstChar { it.uppercaseChar() }
                else -> joined
            }
            val found = Compound(word, slip.cost, slip.frequency, sure)
            if (best.let { it == null || !it.sure && sure || it.sure == sure && found.score < it.score }) best = found
        }
        for (cut in PART - 1..small.length - (PART - 1)) {
            val first = small.substring(0, cut)
            val second = small.substring(cut)
            // The slip is in the first word, before what joins the two.
            if (second.length >= PART && (isPart(small, cut, small.length) || isJoined(second))) {
                for (joint in JOINTS) if (first.endsWith(joint)) consider(first, second, first.dropLast(joint.length), 0)
            }
            if (cut >= PART && (begins(small, 0, cut) || isJoined(first))) consider(first, second, second, cut)
        }
        return best
    }

    /**
     * Whether [small] reads as words of the list one after the other: two or three, with what
     * may join them between ("Geburtstagskuchen"), and all but the last also without the ending
     * the word has by itself ("Wollmütze", "Wohnzimmer", "Geschichtsbuch"). A word of three
     * letters counts where it is a usual one ("Teetasse"): the list has many that are none.
     */
    internal fun isJoined(small: String, from: Int = 0, before: Int = 0): Boolean {
        for (end in from + SHORT_PART..small.length) {
            if (end == small.length) return before > 0 && isPart(small, from, end)
            if (before == MOST_PARTS - 1 || small.length - end < SHORT_PART) continue
            if (begins(small, from, end) && isJoined(small, end, before + 1)) return true
        }
        return false
    }

    /** Whether [small] reads as a word of the list and a syllable that makes another of it ("herbstlich", "Wachheit"). */
    private fun isDerived(small: String): Boolean = SYLLABLES.any {
        small.length - it.length >= PART && small.endsWith(it) && begins(small, 0, small.length - it.length)
    }

    /**
     * [typed] with the capital German gives it, where it was written small and is a compound
     * the list lacks whose last word is a noun ("winterjacke" for "Winterjacke"): that word
     * says what the whole is. `null` for any other, and for one that ends as adjectives and
     * verbs do ("folgende" is no "Ende", "politisch" no "Tisch").
     */
    fun joinedNoun(typed: String): String? {
        if (typed.length < 2 * SHORT_PART || typed != typed.lowercase() || typed.any { !it.isLetter() } || frequency(typed) >= 0) return null
        return if (endsInNoun(typed)) typed.replaceFirstChar { it.uppercaseChar() } else null
    }

    /**
     * Whether [small] reads as words of the list ([isJoined]) of which the last is a noun. The
     * list has many nouns small, where the word is a verb or an adjective too ("Regen",
     * "Essen", "Fest"): such a one counts after a noun ("Schneeregen", but "aufessen"). A word
     * of three letters before it must be a noun too: "ein", "aus" and "vor" begin verbs.
     */
    internal fun endsInNoun(small: String, from: Int = 0, before: Int = 0, afterNoun: Boolean = false): Boolean {
        for (end in from + SHORT_PART..small.length) {
            if (end == small.length) {
                if (before == 0 || !isPart(small, from, end)) return false
                val last = small.substring(from)
                return afterNoun && last in NOUN_AFTER_NOUN || capitalFor(last) != null && NO_NOUN.none { small.endsWith(it) }
            }
            if (before == MOST_PARTS - 1 || small.length - end < SHORT_PART) continue
            // Whether what stands before the next word is a word, and whether a noun.
            var word = false
            var noun = false
            for (joint in JOINTS) {
                val stem = end - joint.length
                if (stem - from < SHORT_PART || !small.startsWith(joint, stem)) continue
                val whole = small.substring(from, stem)
                if (isPart(small, from, stem)) {
                    val named = capitalFor(whole) != null
                    if (named || stem - from >= PART) word = true
                    if (named) noun = true
                }
                if (stem - from >= PART) for (ending in DROPPED) if (frequency(whole + ending) >= 1) {
                    word = true
                    if (capitalFor(whole + ending) != null) noun = true
                }
            }
            if (word && endsInNoun(small, end, before + 1, noun)) return true
        }
        return false
    }

    /** Whether [small] from [from] to [to] is a word as it stands before another: as it is, with what joins the two, or without its ending. */
    private fun begins(small: String, from: Int, to: Int): Boolean = JOINTS.any { joint ->
        val stem = to - joint.length
        stem - from >= SHORT_PART && small.startsWith(joint, stem) &&
            (isPart(small, from, stem) || stem - from >= PART && DROPPED.any { frequency(small.substring(from, stem) + it) >= 1 })
    }

    private fun isPart(small: String, from: Int, to: Int): Boolean = frequency(small.substring(from, to)) >= if (to - from < PART) SHORT_FREQUENCY else 1

    private fun isAbbreviation(index: Int): Boolean = spelling[index] == ODD && odd.getValue(index).none { it.isLowerCase() }

    private class Packed(val letters: CharArray, val starts: IntArray, val frequencies: ByteArray, val spelling: ByteArray, val odd: Map<Int, String>)

    /** Puts words behind one another as a list keeps them, and in order where they are not. */
    private class Packer(letterCount: Int = 1024, wordCount: Int = 128) {
        private var letters = CharArray(letterCount)
        private var starts = IntArray(wordCount + 1)
        private var frequencies = ByteArray(wordCount)
        private var spelling = ByteArray(wordCount)
        private val odd = HashMap<Int, String>()
        private var count = 0
        private var sorted = true

        fun add(word: String, frequency: Int) {
            val small = word.lowercase()
            val how = when (word) {
                small -> SMALL
                small.replaceFirstChar { it.uppercaseChar() } -> CAPITAL
                else -> ODD
            }
            if (how == ODD) odd[count] = word
            val start = room(small.length)
            for (i in small.indices) letters[start + i] = small[i]
            close(small.length, frequency.coerceIn(0, 255).toByte(), how)
        }

        /** Adds the word that [text] holds from [from] to [to], without making a string of it. */
        fun add(text: String, from: Int, to: Int, frequency: Int) {
            val start = room(to - from)
            var how = SMALL
            for (i in from until to) {
                val char = text[i]
                val small = if (char in 'a'..'z') char else char.lowercaseChar()
                if (small != char) how = if (i == from) CAPITAL else ODD
                letters[start + i - from] = small
            }
            if (how == ODD) odd[count] = text.substring(from, to)
            close(to - from, frequency.toByte(), how)
        }

        fun add(list: WordList, index: Int, frequency: Int = list.frequencyAt(index)) {
            val length = list.lengthAt(index)
            val start = room(length)
            list.letters.copyInto(letters, start, list.starts[index], list.starts[index + 1])
            if (list.spelling[index] == ODD) odd[count] = list.odd.getValue(index)
            close(length, frequency.toByte(), list.spelling[index])
        }

        private fun room(length: Int): Int {
            val start = starts[count]
            if (start + length > letters.size) letters = letters.copyOf((start + length) * 2)
            if (count == frequencies.size) {
                frequencies = frequencies.copyOf(count * 2 + 1)
                spelling = spelling.copyOf(count * 2 + 1)
                starts = starts.copyOf(count * 2 + 2)
            }
            return start
        }

        private fun close(length: Int, frequency: Byte, how: Byte) {
            frequencies[count] = frequency
            spelling[count] = how
            starts[count + 1] = starts[count] + length
            count++
            if (count > 1 && order(count - 2, count - 1) > 0) sorted = false
        }

        // By the letters, then the more frequent first.
        private fun order(a: Int, b: Int): Int {
            val lengthA = starts[a + 1] - starts[a]
            val lengthB = starts[b + 1] - starts[b]
            for (i in 0 until min(lengthA, lengthB)) {
                val apart = letters[starts[a] + i].compareTo(letters[starts[b] + i])
                if (apart != 0) return apart
            }
            if (lengthA != lengthB) return lengthA - lengthB
            return (frequencies[b].toInt() and 0xFF) - (frequencies[a].toInt() and 0xFF)
        }

        fun packed(): Packed {
            if (!sorted) {
                val from = this
                val into = Packer(starts[count], count)
                for (index in (0 until count).sortedWith { a, b -> order(a, b) }) into.add(from, index)
                return into.packed()
            }
            return Packed(letters.copyOf(starts[count]), starts.copyOf(count + 1), frequencies.copyOf(count), spelling.copyOf(count), odd)
        }

        private fun add(from: Packer, index: Int) {
            val length = from.starts[index + 1] - from.starts[index]
            val start = room(length)
            from.letters.copyInto(letters, start, from.starts[index], from.starts[index + 1])
            if (from.spelling[index] == ODD) odd[count] = from.odd.getValue(index)
            close(length, from.frequencies[index], from.spelling[index])
        }
    }

    companion object {
        /** How unlike a correction may be: one letter wrong, missing, extra, or two swapped. */
        const val MAX_COST = 1f

        // The same for a word's beginning, which fits far more words: one slip, or a letter left out.
        private const val MAX_BEGUN = 0.85f

        /**
         * How much more usual a word must be to be offered for its beginning ([goingOn]) before
         * one that what was typed is all of: a word finished with a slip in it needs the strip
         * more than one the user is still writing.
         */
        internal const val BEGUN = 50f

        // How much more usual the word with an apostrophe must be to replace a known word
        // without one: "can't" (160) for "cant" (70), not "I'll" (164) for "ill" (112).
        private const val APOSTROPHE_MARGIN = 60

        // And the word with an "ß" to replace one the list knows with "ss": "groß" (150) for
        // "gross" (88), "außer" (137) for "ausser" (89), not "Maße" (111) for "Masse" (114).
        private const val SHARP_S_MARGIN = 40

        // And one with an umlaut, to replace a name without: its dots left out ("Glück" (109) for
        // "Gluck" (73), not "erhält" (137) for "Erhalt" (104)), or written as two letters, which
        // tells more ("höchst" (112) for "Hoechst" (82)).
        private const val DOTS_MARGIN = 35
        private const val TWO_FOR_ONE_MARGIN = 28

        // And how much more usual a word with its capital, to replace one that is known small:
        // "American" (153) for "american" (72), not "Apple" (109) for "apple" (107).
        private const val CAPITAL_MARGIN = 46

        /**
         * How unlike a word of [length] letters a space may correct it to. A short word has few
         * letters to go wrong in, so two slips in four letters are more likely another word the
         * list lacks ("wifu" was meant as "wifi", not "with"): one slip up to four letters, two
         * neighbours' slips from five, any one letter from six. A letter too many that no key
         * beside it explains is offered only: nobody hits `b` by accident in "Torben".
         *
         * Unless the word is one of those every other sentence has (its [frequency]): "thr" is
         * hardly ever anything but "the", wherever on the `r` the finger was.
         */
        fun mostCorrected(length: Int, frequency: Int = 0): Float = when {
            length <= 3 -> 0.5f + everywhere(frequency)
            length == 4 -> 0.6f + everywhere(frequency)
            length == 5 -> 0.9f
            else -> KeyNeighbours.OTHER
        }

        private fun everywhere(frequency: Int): Float = ((frequency - EVERYWHERE) / 200f).coerceIn(0f, 0.3f)

        /**
         * How frequent a word must be for a space to put it in place of one of [length] letters.
         * Of the short words so many are alike that a rare one ("hau" for "hsu") is as likely not
         * the one that was meant; a long one is like few others.
         */
        fun leastCorrected(length: Int): Int = if (length <= 6) USUAL else 40

        /**
         * Whether [a] and [b] are one word with two endings, as far as their letters say: they
         * begin alike, and what is left of each is an ending (or nothing).
         */
        internal fun onlyEnding(a: String, b: String): Boolean {
            val alike = a.lowercase().commonPrefixWith(b.lowercase()).length
            // A finger that bounced is no ending ("kommenn").
            if (a.length == b.length + 1 && alike > 0 && a[alike] == a[alike - 1]) return false
            // "Lehrern" and "Lehrer", but "habe" and "haben" too: the ending may begin before
            // the letter they part at.
            for (stem in alike downTo maxOf(STEM, alike - 2)) {
                if (a.substring(stem).lowercase() in ENDINGS && b.substring(stem).lowercase() in ENDINGS) return true
            }
            return false
        }

        // The endings of German and English verbs, nouns and adjectives.
        private val ENDINGS = setOf(
            "", "e", "en", "em", "er", "es", "ern", "n", "s", "t", "st", "est", "et", "te", "ten", "tem", "ter", "tes", "test", "tet",
            "end", "ende", "enden", "endem", "ender", "endes", "ere", "eren", "erem", "erer", "eres", "ste", "sten", "stem", "ster", "stes",
            "ed", "d", "ing", "ly", "'s",
        )
        private const val STEM = 4

        // A cost only a letter hit beside its key comes to, or one without its dots.
        private const val SLIPPED = 0.4f

        // How frequent the 50,000 most usual words are: these are always kept.
        private const val USUAL = 73

        // A rare word the list has: how much more usual the one beside it must be where the
        // finger was between the two, and how much further off it may have been for each step
        // more, up to the middle of the key ("ind" for "und", but "Job" is not "hob").
        private const val MORE_USUAL = 30
        private const val PER_FREQUENCY = 1f / 300f
        private const val SLIPPED_MOST = 0.55f

        // The same for a usual word: only as near to the other key as the user's own places tell,
        // so never where it is not known where the finger was (0.45 for a neighbour).
        private const val COMMON = 110
        private const val FAR_COMMONER = 165
        private const val FAR_MORE_USUAL = 40

        // How much more usual a word a key beside must be than the one that only lacks its dots.
        private const val FAR_LIKELIER = 60

        // The most a word is apart from a noun typed small that is taken for its slip: the finger
        // within 3 px of the edge to the other key. Simulated thumbs: up to USUAL_MOST a third more
        // slips were put right, and nine times as many nouns typed right were changed. A right word
        // made wrong costs more than a slip that is left.
        private const val BESIDE_MOST = 0.32f
        private const val USUAL_MOST = 0.44f

        // How frequent the few hundred words are that make up half of all that is written.
        private const val EVERYWHERE = 140

        // The parts of a compound: how long, how usual those of two words typed without their
        // space, and what may stand between them.
        private const val PART = 4
        private const val PART_FREQUENCY = 90
        private val JOINTS = listOf("", "s", "n", "en", "es", "er")

        // A compound that is kept as it was typed: how short its words may be and how usual
        // those are, how many there are, and the endings a word loses before the next.
        private const val SHORT_PART = 3
        private const val SHORT_FREQUENCY = 90
        private const val MOST_PARTS = 3
        private val DROPPED = listOf("e", "en", "n")

        // One with a slip in a part: how usual the word meant is, how many words near the part
        // are looked at, how far behind the next of them must be in [Correction.score] for it
        // to be the only one ("Winter" before the name "Wolter", but not "Hose" before "Hofe"),
        // and the most a slip costs: for a space to put it right (less than a key hit in its
        // middle comes to for the one beside it), with a word like it and without.
        private const val PART_USUAL = 60
        private const val PART_TRIED = 6
        private const val PART_AHEAD = 40f
        private const val PART_SURE = 0.5f
        private const val PART_SLIP = 0.6f
        private const val PART_ALONE = 0.8f

        // How words end that are no nouns, whatever noun their last letters spell: participles,
        // adjectives made of nouns, verbs from other languages.
        private val NO_NOUN = listOf("end", "isch", "ig", "lich", "haft", "sam", "bar", "los", "iv", "wert", "reich", "gleich", "voll", "arm", "ös")
            .flatMap { ending -> listOf("", "e", "en", "er", "es", "em").map { ending + it } } +
            listOf("ieren", "iert", "ierte", "ierten", "fach", "mal", "weise", "wegs", "esten", "este", "ester", "estes", "stand", "standen",
                "ellen", "elle", "eller", "elles", "ehen", "farben", "abel", "samt", "erhand", "orts")

        // What makes a word of another at its end: right as it stands, whatever word is a key beside
        // it ("vergesslich" is not "vergess" and "mich", "Wachheit" no "Zeit").
        private val SYLLABLES = listOf("lich", "isch", "keit", "heit", "schaft", "haft", "chen", "ieren", "iert")
            .flatMap { ending -> listOf("", "e", "en", "er", "es", "em").map { ending + it } }.toSet()

        // Nouns of every day that are the last word of many compounds, and that the list has
        // small, as the verb or adjective they are too, or that end as adjectives do.
        private val NOUN_AFTER_NOUN = setOf(
            "abend", "abende", "teig", "honig", "könig", "käfig",
            "essen", "regen", "suche", "decke", "fest", "platte", "tasse", "fahrt", "reisen", "spiele", "frage", "rede", "sorge",
            "leben", "wissen", "treffen", "training", "rennen", "turnen", "schwimmen", "kochen", "backen", "weg", "zeug", "kabel", "mittel",
            "block", "ticket", "manager", "stifte", "spitzer", "code", "schloss", "creme", "dose", "box", "preis", "kosten", "baby", "fliege",
            "roller", "laden", "note", "ball", "socken", "rock", "schal", "ring", "öl", "wette", "schau", "gas", "morgen",
        )

        /** Whether [typed] is [meant] with two letters next to each other the wrong way round. */
        private fun swapped(typed: String, meant: String): Boolean {
            if (typed.length != meant.length) return false
            val at = typed.indices.firstOrNull { typed[it] != meant[it] } ?: return false
            return at + 1 < typed.length && typed[at] == meant[at + 1] && typed[at + 1] == meant[at] && typed.regionMatches(at + 2, meant, at + 2, typed.length - at - 2)
        }

        // A word with several letters of the keys beside ([slipped]): how long it is at least,
        // what a slip costs at most, all taken together (a little less than a key hit in its
        // middle comes to for the one beside it, 0.55), and how far behind the next word must be
        // in [Correction.score]: "angrnommrm" is as near "angekommen" as "angenommen".
        private const val SEVERAL_FROM = 6
        private const val PER_SLIP = 0.45f
        private const val SEVERAL_AHEAD = 80f

        // What two words cost that lack the space between them, how likely the bar must have
        // been meant for a letter above it to be taken for one, and how usual the other word
        // is beside one of [LoneWords.first].
        private const val NO_SPACE = 0.5f
        private const val SPACE_MOST = 0.55f
        private const val LONE_FREQUENCY = 110

        // How much more than the best word for a stroke one may cost, to be offered beside it.
        internal const val SWIPED_APART = 5f

        // How usual words are that are gone through together for a stroke, from the first of
        // these numbers to the second, and so on; and how short a list is that goes without.
        private val OFTEN = intArrayOf(256, 120, 80)
        private const val FEW = 5000

        // How much more often a word is used for each step of its frequency, and how often one of
        // each frequency is.
        private const val STEP = 1.078
        private val USES = DoubleArray(256) { if (it == 0) 0.0 else STEP.pow(it) }

        // How many words written the list counts as beside the user's own, and how many steps
        // these raise a word at most ([raised]).
        private const val EVERYONE = 2000.0
        private const val RAISED_MOST = 60

        // What a cost of 1 weighs against how usual a word is.
        internal const val COST = 160f

        // How a word is written, for [spelling].
        private const val SMALL: Byte = 0
        private const val CAPITAL: Byte = 1
        private const val ODD: Byte = 2

        /** Reads `word<TAB>frequency` lines; quickest where they are in the list's own order. */
        fun parse(text: String): WordList {
            val words = Packer(text.length, text.length / 12 + 1)
            // By the character: a list of 200,000 words has no time for strings of each, and the
            // keyboard neither suggests nor corrects until it is read.
            var at = 0
            while (at < text.length) {
                val end = text.indexOf('\n', at).let { if (it < 0) text.length else it }
                val tab = text.indexOf('\t', at)
                if (tab in at + 1 until end) {
                    var frequency = 0
                    for (i in tab + 1 until end) if (text[i] in '0'..'9') frequency = minOf(frequency * 10 + (text[i] - '0'), 255)
                    words.add(text, at, tab, frequency)
                }
                at = end + 1
            }
            return WordList(words.packed())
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
    val score: Float get() = cost * WordList.COST - frequency - if (cost <= KeyNeighbours.MARK_ONLY) 100f else 0f
}

/** A compound of two words, one typed with a slip that costs [cost]; the word it was meant as is as usual as [frequency]. */
data class Compound(val word: String, val cost: Float, val frequency: Int, val sure: Boolean) {
    /** Lower is better, as [Correction.score]. */
    val score: Float get() = cost * WordList.COST - frequency
}

/** Two words typed as one, [cost] apart from what was typed, the rarer of them as usual as [frequency]. */
data class Split(val words: String, val cost: Float, val frequency: Int, val sure: Boolean) {
    /** Lower is better, as [Correction.score]. */
    val score: Float get() = cost * WordList.COST - frequency
}

/**
 * Words of a language that are hardly ever a part of a longer one: at its end ([last]: no
 * German word but a few in the list ends with "du" or "nicht") and at its beginning ([first]);
 * and the [short] words of one or two letters that may stand before one of [last].
 */
class LoneWords(last: String, first: String, short: String) {
    val last: Set<String> = last.split(' ').toSet()
    val first: Set<String> = first.split(' ').toSet()
    val short: Set<String> = short.split(' ').toSet()

    companion object {
        // Found by taking each word of the lists away in turn: none of these splits more than
        // one or two of the 200,000 that are one word.
        private val german = LoneWords(
            last = "ich du wir ihr sie mich dich mir dir uns euch das ist sind bin bist war hat habe hast hab kann kannst nicht auch noch schon " +
                "aber oder dann wenn dass jetzt immer wieder sehr alles",
            first = "ich das und auch oder ist sind habe hast eine einen keine dann wenn dass jetzt sehr was nur",
            short = "da es er so wo du ob ja zu wie",
        )
        private val english = LoneWords(
            last = "you we they them the and but not have has had did would could should that this what when your his about there",
            first = "i the and are this that have from what when don't can't",
            short = "i a it is he we so do if me my to of in on at",
        )

        fun of(language: KeyboardLanguage): LoneWords = if (language == KeyboardLanguage.German) german else english
    }
}

/**
 * Where in its key a finger landed: [x] and [y] from the middle of the key's cell, which is
 * [width] by [height], all in logical pixels.
 */
class Landing(val x: Float, val y: Float, val width: Float, val height: Float)

/**
 * How near the letters of a layout are to each other, for corrections. [rows] are the rows with
 * the letters as they are shown, and the one with the space bar: every row is as wide as the
 * first, so a row of fewer keys has wider ones, and the letters' last begins behind the shift key.
 * [thumbs] says where the user's thumbs land on the keys they aim at, where that was learned.
 */
class KeyNeighbours(rows: Rows, private val thumbs: ThumbPlaces? = null) {
    // A key's middle, counted in keys of the first row and in rows, and its width.
    private class Place(val column: Float, val row: Float, val width: Float)

    private val places = HashMap<Char, Place>()
    private var bar: Place? = null

    init {
        val columns = rows.first().sumOf { it.width.toDouble() }.toFloat()
        rows.forEachIndexed { r, row ->
            val scale = columns / row.sumOf { it.width.toDouble() }.toFloat()
            var left = 0f
            for (key in row) {
                val width = key.width * scale
                val place = Place(left + width / 2f, r.toFloat(), width)
                if (key.kind == KeyKind.Char && key.text[0].isLetter()) places[key.text[0]] = place
                if (key.kind == KeyKind.Space) bar = place
                left += width
            }
        }
    }

    /** The letters next to [char]. */
    fun near(char: Char): List<Char> {
        val at = places[char] ?: return emptyList()
        return places.filter { (other, place) -> other != char && span(at, place) < NEXT }.keys.toList()
    }

    /** Whether [char] is a letter with a key of its own. */
    internal fun has(char: Char): Boolean = char in places

    /** The middle and the width of [char]'s key in keys of the first row, and its row. */
    internal fun columnOf(char: Char): Float = places.getValue(char).column

    internal fun widthOf(char: Char): Float = places.getValue(char).width

    internal fun rowOf(char: Char): Float = places.getValue(char).row

    private fun span(a: Place, b: Place): Float {
        val dx = a.column - b.column
        val dy = a.row - b.row
        return sqrt(dx * dx + dy * dy)
    }

    /**
     * What putting [b] for [a] costs: little for an umlaut's base, more for a neighbour,
     * [OTHER] for any other. Where it is known where the finger landed on [a], a neighbour costs by that:
     * least where the finger was as near to it, most from the key's middle.
     */
    internal fun substitution(a: Char, b: Char, landing: Landing?): Float {
        if (a == b) return 0f
        // Dots are left out in a hurry, and never typed by accident.
        if (UMLAUTS[b] == a) return 0.2f
        if (UMLAUTS[a] == b) return EXTRA
        val pa = places[a] ?: return OTHER
        val pb = places[b] ?: return OTHER
        val next = span(pa, pb) < NEXT
        if (!next || landing == null || landing.width <= 0f) return if (next) NEIGHBOUR else OTHER
        // How much likelier a finger that aimed at [a] lands there than one that aimed at [b],
        // both scattering alike around where this user's hit them (the logarithm of it).
        val column = landing.width / pa.width
        val dx = (pb.column - pa.column + right(b) * pb.width) * column - landing.x
        val dy = (pb.row - pa.row + below(b)) * landing.height - landing.y
        val ownX = landing.x - right(a) * landing.width
        val ownY = landing.y - below(a) * landing.height
        val likelier = (dx * dx + dy * dy - ownX * ownX - ownY * ownY) / (2f * SCATTER * SCATTER)
        return (AT_EDGE + likelier * PER_LIKELIER).coerceIn(AT_EDGE, FROM_MIDDLE)
    }

    private fun right(char: Char): Float = thumbs?.rightOn(char) ?: 0f

    private fun below(char: Char): Float = thumbs?.belowOn(char) ?: 0f

    /**
     * [typed] was meant as [meant] (or was right, and is the same), and its letters were hit at
     * [landings]: tells [thumbs] where they landed beside the letters they aimed at. Only where
     * each letter that is another is a neighbour of the one meant, and most are right: what was
     * swapped, left out or thought better of says nothing about where a thumb lands.
     */
    fun learn(typed: String, meant: String, landings: List<Landing?>) {
        val thumbs = thumbs ?: return
        if (typed.length != meant.length || landings.size != typed.length) return
        val a = typed.lowercase()
        val b = meant.lowercase()
        if (a.length != typed.length || b.length != a.length) return
        var others = 0
        for (i in a.indices) {
            if (a[i] == b[i] || UMLAUTS[b[i]] == a[i]) continue
            if (!next(a[i], b[i]) || i > 0 && a[i] == b[i - 1] && a[i - 1] == b[i]) return
            others++
        }
        if (others > (a.length + 1) / 3) return
        for (i in a.indices) {
            val landing = landings[i] ?: continue
            val hit = places[a[i]] ?: continue
            if (landing.width <= 0f || landing.height <= 0f) continue
            // Without its dots the letter that was typed was the one aimed at.
            val aimed = if (UMLAUTS[b[i]] == a[i]) a[i] else b[i]
            val aim = places[aimed] ?: continue
            val right = (hit.column + landing.x * hit.width / landing.width - aim.column) / aim.width
            thumbs.record(aimed, right, hit.row + landing.y / landing.height - aim.row)
        }
    }

    /**
     * What it costs that the space bar was meant where a finger landed on [char] at [landing]:
     * as for a neighbour's letter, by how far above the bar it was. `null` where [char] is not
     * above the bar.
     */
    internal fun spaceFor(char: Char, landing: Landing): Float? {
        val bar = bar ?: return null
        val at = places[char] ?: return null
        if (at.row != bar.row - 1f || landing.width <= 0f) return null
        if (abs(at.column + landing.x * at.width / landing.width - bar.column) > bar.width / 2f) return null
        // The bar is wide: a thumb that aims at it lands somewhere along it.
        val dy = landing.height * (1f + (thumbs?.below ?: 0f)) - landing.y
        val ownX = landing.x - right(char) * landing.width
        val ownY = landing.y - below(char) * landing.height
        val likelier = (dy * dy - ownX * ownX - ownY * ownY) / (2f * SCATTER * SCATTER)
        return (AT_EDGE + likelier * PER_LIKELIER).coerceIn(AT_EDGE, FROM_MIDDLE)
    }

    /**
     * What leaving out the letter of [word] at [i] costs: a finger that brushed the key beside
     * the one it was after typed one too many, or it bounced; any other letter was meant.
     */
    internal fun extra(word: String, i: Int): Float {
        val char = word[i]
        if (char == '\'') return APOSTROPHE
        if (i > 0 && word[i - 1] == char) return DOUBLED
        return if (i > 0 && next(char, word[i - 1]) || i + 1 < word.length && next(char, word[i + 1])) INSERT else EXTRA
    }

    private fun next(a: Char, b: Char): Boolean {
        return span(places[a] ?: return false, places[b] ?: return false) < NEXT
    }

    /**
     * How unlike [b] is what was typed, [a]: see [Slips]. Something above [limit] where that is
     * more than [limit]. [landings] are the places the letters of [a] were hit at, one for each,
     * where they are known.
     */
    fun distance(a: String, b: String, limit: Float, landings: List<Landing?>? = null): Float {
        if (b.length > a.length + 1 || b.length < shortest(a) - 1) return limit + 1f
        val slips = Slips(a, this, landings)
        for (i in b.indices) if (!slips.put(i, b[i], limit)) return limit + 1f
        return slips.cost(b.length)
    }

    companion object {
        /** The most two words are apart that differ only in an umlaut's dots or an apostrophe. */
        const val MARK_ONLY = 0.25f

        /** What a letter in place of one that is not beside it costs: a slip of the mind, not of the finger. */
        const val OTHER = 0.98f
        internal const val INSERT = 0.8f
        private const val EXTRA = 1f
        internal const val DOUBLED = 0.5f
        internal const val APOSTROPHE = 0.2f
        internal const val TWO_FOR_ONE = 0.2f
        internal const val SWAP = 0.6f
        private val UMLAUTS = mapOf('ä' to 'a', 'ö' to 'o', 'ü' to 'u', 'ß' to 's')

        /** The umlaut that is [char] without its dots, or `null`. */
        internal fun dotted(char: Char): Char? = when (char) {
            'a' -> 'ä'
            'o' -> 'ö'
            'u' -> 'ü'
            else -> null
        }

        /**
         * Whether [a] and [b] are how [char] is written where it has no key, or by who is in a
         * hurry: "ss" for "ß", "ae", "oe" and "ue" for the umlauts.
         */
        internal fun isTwoForOne(a: Char, b: Char, char: Char): Boolean = when (char) {
            'ß' -> a == 's' && b == 's'
            'ä', 'ö', 'ü' -> b == 'e' && UMLAUTS[char] == a
            else -> false
        }

        /** How long [typed] is where each two letters that may stand for one ([isTwoForOne]) do. */
        internal fun shortest(typed: String): Int {
            var length = typed.length
            var i = 1
            while (i < typed.length) {
                val a = typed[i - 1]
                val b = typed[i]
                if (b == 's' && a == 's' || b == 'e' && (a == 'a' || a == 'o' || a == 'u')) {
                    length--
                    i++
                }
                i++
            }
            return length
        }

        // How near two keys' middles are for the keys to be next to each other.
        private const val NEXT = 1.3f

        // What a neighbour's letter costs when it is not known where the finger landed.
        private const val NEIGHBOUR = 0.45f

        // What it costs where it is: on the edge between the two, and at most. The first stays
        // above [MARK_ONLY]: a slip is never as sure as a pair of dots left out.
        internal const val AT_EDGE = 0.28f
        private const val FROM_MIDDLE = 0.7f

        // How far a thumb typing fast lands from what it aimed at, in logical pixels, and what
        // each step of the likelihood costs: a letter hit in its middle on a phone held upright
        // comes to 0.55 for the one beside it.
        private const val SCATTER = 10f
        private const val PER_LIKELIER = 0.044f

        /** The letters of [language]'s layout, where the keys show them and [thumbs] hit them. */
        fun of(language: KeyboardLanguage, thumbs: ThumbPlaces? = null): KeyNeighbours =
            KeyNeighbours(keyRows(Layer.Letters, language, KeyboardField(), numberRow = false), thumbs)
    }
}

/**
 * How unlike words are to what was [typed], a weighted edit distance: a letter for another as
 * [KeyNeighbours.substitution] says, a letter less 0.8 (0.5 for a doubled one, 0.2 for an
 * apostrophe), one more the same or 1 where no key beside it explains it
 * ([KeyNeighbours.extra]), two swapped 0.6, two that
 * stand for an umlaut or an "ß" 0.2 ([KeyNeighbours.isTwoForOne]). The words are given letter by letter ([put]), so
 * that words with the same beginning share its cost.
 */
internal class Slips(private val typed: String, private val keys: KeyNeighbours, private val landings: List<Landing?>?) {
    private val extra = FloatArray(typed.length) { keys.extra(typed, it) }
    private val shortest = KeyNeighbours.shortest(typed)
    private val word = CharArray(typed.length + 2)

    // For each count of letters of the word, what it costs against each beginning of [typed],
    // and the least of those.
    private val rows = Array(typed.length + 3) { FloatArray(typed.length + 1) }
    private val least = FloatArray(typed.length + 3)

    // What each letter costs in place of each typed one, once it was asked for.
    private val others = FloatArray(typed.length * LETTERS) { -1f }

    init {
        for (i in 0..typed.length) rows[0][i] = i * KeyNeighbours.INSERT
    }

    /** The word's letter at [index], as it was [put]. */
    fun letter(index: Int): Char = word[index]

    /** What the word costs, [length] letters long. */
    fun cost(length: Int): Float = rows[length][typed.length]

    /**
     * What the word's beginning costs that is nearest to what was typed, of its first [length]
     * letters: a letter more or less in it is one that was left out or hit besides.
     */
    fun begun(length: Int): Float {
        var cost = Float.MAX_VALUE
        for (letters in max(shortest - 1, 1)..length) cost = min(cost, this.cost(letters))
        return cost
    }

    /**
     * The word's letter at [index] is [char], after those before it. Answers whether a word
     * that begins so may still cost [limit] or less.
     */
    fun put(index: Int, char: Char, limit: Float): Boolean {
        word[index] = char
        val above = rows[index]
        val row = rows[index + 1]
        val missing = if (char == '\'') KeyNeighbours.APOSTROPHE else if (index > 0 && word[index - 1] == char) KeyNeighbours.DOUBLED else KeyNeighbours.INSERT
        row[0] = (index + 1) * KeyNeighbours.INSERT
        var best = row[0]
        for (i in 1..typed.length) {
            var value = min(min(row[i - 1] + extra[i - 1], above[i] + missing), above[i - 1] + other(i - 1, char))
            if (i >= 2 && index >= 1 && typed[i - 1] == word[index - 1] && typed[i - 2] == char && typed[i - 1] != char) {
                value = min(value, rows[index - 1][i - 2] + KeyNeighbours.SWAP)
            }
            // Two letters for one: "ss" for the "ß", "ue" for the "ü".
            if (i >= 2 && KeyNeighbours.isTwoForOne(typed[i - 2], typed[i - 1], char)) value = min(value, above[i - 2] + KeyNeighbours.TWO_FOR_ONE)
            row[i] = value
            if (value < best) best = value
        }
        least[index + 1] = best
        // Two letters swapped are paid with the second of them.
        return best <= limit || least[index] + KeyNeighbours.SWAP <= limit
    }

    private fun other(i: Int, char: Char): Float {
        if (char.code >= LETTERS) return keys.substitution(typed[i], char, landings?.get(i))
        val at = i * LETTERS + char.code
        if (others[at] < 0f) others[at] = keys.substitution(typed[i], char, landings?.get(i))
        return others[at]
    }

    private companion object {
        // The letters of the languages the keyboard has, and most accents (Latin-1).
        const val LETTERS = 256
    }
}

/**
 * Words the user typed that the word list does not have (names, slang), kept on the phone only,
 * in the keyboard's settings, and never from a field that asked not to learn. A word is offered
 * once it was typed twice.
 */
class LearnedWords(private val settings: SettingsStore) {
    private val counts = LinkedHashMap<String, Int>()

    // How many words were typed since the counts were written down.
    private var unsaved = 0

    init {
        for (line in settings.lines(KEY)) {
            val tab = line.indexOf('\t')
            if (tab > 0) counts[line.substring(0, tab)] = line.substring(tab + 1).toIntOrNull() ?: 1
        }
    }

    /** Whether [word] was typed often enough to be offered. */
    fun knows(word: String): Boolean = (counts[word] ?: 0) >= OFFERED

    /** The words offered as a list of their own, the more usual the more often they were typed. */
    internal fun list(): WordList = offered ?: WordList(counts.filter { it.value >= OFFERED }.map { (word, count) -> word to usual(count) }).also { offered = it }

    private var offered: WordList? = null

    // Twice as often typed is twice as usual, up to the words of every other sentence.
    private fun usual(count: Int): Int = min(DRAWN + (ln(count.toFloat() / OFFERED) * PER_TIMES).toInt(), MOST)

    /** [word] was typed (or kept against a correction, [times] 2). */
    fun record(word: String, times: Int = 1) {
        if (word.length < 2 || word.length > 40) return
        // At the end, so that of the words typed least the one not typed for longest goes first; and
        // not the new one, or a full list would never learn another.
        offered = null
        counts[word] = (counts.remove(word) ?: 0) + times
        if (counts.size > LIMIT) counts.entries.filter { it.key != word }.minByOrNull { it.value }?.let { counts.remove(it.key) }
        // Written whole each time, which a word typed is no reason for.
        if (++unsaved >= UNSAVED) save()
    }

    /** Writes down what was typed since the last time: the user is done with a field. */
    fun keep() {
        if (unsaved > 0) save()
    }

    /** [word] was a slip: what typing or keeping it once told is taken back. */
    fun doubt(word: String) {
        val count = counts[word] ?: return
        offered = null
        if (count > OFFERED) counts[word] = count - OFFERED else counts.remove(word)
        save()
    }

    /** Every word kept, the most typed first. */
    fun all(): List<String> = counts.entries.sortedByDescending { it.value }.map { it.key }

    /** Forgets [word]. */
    fun forget(word: String) {
        offered = null
        if (counts.remove(word) != null) save()
    }

    /** Forgets every learned word. */
    fun clear() {
        counts.clear()
        offered = null
        unsaved = 0
        settings.remove(KEY)
    }

    private fun save() {
        unsaved = 0
        settings.setLines(KEY, counts.entries.map { "${it.key}\t${it.value}" })
    }

    private companion object {
        const val KEY = "keyboard.learned"
        const val OFFERED = 2

        // As usual as a word of every other message: whoever typed it twice will again.
        const val DRAWN = 130
        const val PER_TIMES = 13.3f
        const val MOST = 180
        const val LIMIT = 500
        const val UNSAVED = 50
    }
}

/**
 * How often the user wrote each word the word list has, in lowercase, kept on the phone only, in
 * the keyboard's settings, and never from a field that asked not to learn. Who writes "Training"
 * every day means it sooner than "Trainer", whatever others write ([WordList.raised]).
 */
class OwnFrequencies(private val settings: SettingsStore) {
    private val counts = LinkedHashMap<String, Int>()
    private var written = 0

    // How many words were written since the counts were written down.
    private var unsaved = 0

    /** Goes up with every change, so that a list made of the counts can tell that it is old. */
    var changes = 0
        private set

    init {
        for (line in settings.lines(KEY)) {
            val tab = line.indexOf('\t')
            if (tab > 0) counts[line.substring(0, tab)] = line.substring(tab + 1).toIntOrNull() ?: 1
        }
        written = counts.values.sum()
    }

    /** How many words are written often enough to count. */
    val size: Int get() = counts.values.count { it >= LEAST }

    /** The words and how often each was written, as they are now. */
    fun all(): Map<String, Int> = HashMap(counts)

    /** [word] was written, [times] times. */
    fun record(word: String, times: Int = 1) {
        val small = word.lowercase()
        // At the end, so that of the words written least the one not written for longest goes first.
        counts[small] = (counts.remove(small) ?: 0) + times
        written += times
        changes++
        if (counts.size > LIMIT) counts.entries.filter { it.key != small }.minByOrNull { it.value }?.let { drop(it.key) }
        // What someone writes about changes: what is long ago counts less and less.
        if (written > MEMORY) {
            for (key in counts.keys.toList()) counts[key] = counts.getValue(key) / 2
            counts.values.removeAll { it == 0 }
            written = counts.values.sum()
        }
        if (++unsaved >= UNSAVED) save()
    }

    /** [word] was a slip: writing it [times] times is taken back, twice where it was let stand before. */
    fun doubt(word: String, times: Int = 2) {
        val small = word.lowercase()
        val count = counts[small] ?: return
        if (count <= times) drop(small) else {
            counts[small] = count - times
            written -= times
        }
        changes++
        unsaved++
    }

    /** Writes down what was written since the last time: the user is done with a field. */
    fun keep() {
        if (unsaved > 0) save()
    }

    /** Forgets [word]. */
    fun forget(word: String) {
        if (word.lowercase() !in counts) return
        drop(word.lowercase())
        changes++
        save()
    }

    /** Forgets every word. */
    fun clear() {
        counts.clear()
        written = 0
        unsaved = 0
        changes++
        settings.remove(KEY)
    }

    private fun drop(small: String) {
        written -= counts.remove(small) ?: 0
    }

    private fun save() {
        unsaved = 0
        settings.setLines(KEY, counts.entries.map { "${it.key}\t${it.value}" })
    }

    internal companion object {
        private const val KEY = "keyboard.frequencies"
        private const val LIMIT = 2000
        private const val MEMORY = 20_000
        private const val UNSAVED = 50

        /** How often a word is written before it counts: once may have been by mistake. */
        const val LEAST = 2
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

    // How many words were typed since the pairs were written down.
    private var unsaved = 0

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
        // Both at the end, so that the pair not typed for longest goes first ([evict]).
        val after = pairs.remove(previous.lowercase()) ?: LinkedHashMap()
        pairs[previous.lowercase()] = after
        after[next] = (after.remove(next) ?: 0) + 1
        if (size > LIMIT) evict(after, next)
        // Written whole each time, which a word typed is no reason for.
        if (++unsaved >= UNSAVED) save()
    }

    /** Writes down what was typed since the last time: the user is done with a field. */
    fun keep() {
        if (unsaved > 0) save()
    }

    /** Whether anything was typed after [previous]. */
    fun knows(previous: String): Boolean = previous.lowercase() in pairs

    /** The words typed after [previous] at least [least] times, most often first. */
    fun after(previous: String, limit: Int, least: Int = 1): List<String> =
        pairs[previous.lowercase()]?.entries?.filter { it.value >= least }?.sortedByDescending { it.value }?.take(limit)?.map { it.key } ?: emptyList()

    /**
     * The word [typed] was meant as after [previous]: one the user wrote there many times as
     * often as [typed], which has a letter of it beside its key and the finger near that key
     * ("hast di" for "hast du"). Both may be usual words, which nothing else tells apart. So
     * the nearer the finger was to its own key's middle, the more often the other must have
     * been written there; the more still where [typed] is one of the words [everywhere], of
     * which each follows nearly any word some day ("und wie", "und wir"). `null` where it is
     * not known where the finger was, and for dots left out: a "schon" is hit like a "schön".
     */
    fun meant(previous: String, typed: String, everywhere: Boolean, keys: KeyNeighbours, landings: List<Landing?>): String? {
        if (landings.size != typed.length) return null
        return beside(previous, typed, keys, landings) { times, own ->
            val unseen = own + if (everywhere) UNSEEN_EVERYWHERE else UNSEEN
            if (times <= unseen) 0f else min(KeyNeighbours.AT_EDGE + (ln(times / unseen) - SURE) * PER_LIKELIER, MOST)
        }
    }

    /**
     * The word to offer beside [typed] after [previous]: one the user wrote there before, and
     * more than twice as often, which is a key beside or two letters the other way round
     * away, wherever the finger landed. Not put in for [typed], as what was [meant] is.
     */
    fun near(previous: String, typed: String, keys: KeyNeighbours, landings: List<Landing?>): String? =
        beside(previous, typed, keys, landings.takeIf { it.size == typed.length }) { times, own -> if (times >= OFTEN && times > 2 * own) BESIDE else 0f }

    // The word after [previous] that is nearest to [typed] on the keys, of those as long, where
    // [most] says how far each may be for how often it and [typed] were written there.
    private inline fun beside(previous: String, typed: String, keys: KeyNeighbours, landings: List<Landing?>?, most: (times: Int, own: Int) -> Float): String? {
        val after = pairs[previous.lowercase()] ?: return null
        var own = 0
        for ((word, times) in after) if (word.equals(typed, ignoreCase = true)) own += times
        val small = typed.lowercase()
        var best: String? = null
        var least = Float.MAX_VALUE
        for ((word, times) in after) {
            if (word.length != small.length || word.equals(small, ignoreCase = true)) continue
            val limit = most(times, own)
            if (limit <= 0f) continue
            val cost = keys.distance(small, word.lowercase(), limit, landings)
            if (cost > KeyNeighbours.MARK_ONLY && cost <= limit && cost < least) {
                least = cost
                best = word
            }
        }
        return best
    }

    /**
     * [corrections] of a word that is none, the likeliest first, with those the user wrote
     * after [previous] before likelier by how often: "mit mur" is "mit mir" to who writes that,
     * whatever "nur" is to the list.
     */
    fun likelier(previous: String, corrections: List<Correction>): List<Correction> {
        val after = pairs[previous.lowercase()] ?: return corrections
        var raised = false
        val all = corrections.map { correction ->
            var times = 0
            for ((word, n) in after) if (word.equals(correction.word, ignoreCase = true)) times += n
            if (times < OFTEN) correction else {
                raised = true
                correction.copy(frequency = correction.frequency + min((ln(times.toFloat()) * PER_TIMES).toInt(), RAISED_MOST))
            }
        }
        return if (raised) all.sortedBy { it.score } else corrections
    }

    /** [next] was not what was typed after [previous] after all: a correction that was taken back. */
    fun takeBack(previous: String, next: String) {
        val after = pairs[previous.lowercase()] ?: return
        val times = after[next] ?: return
        if (times > 1) after[next] = times - 1 else after.remove(next)
        if (after.isEmpty()) pairs.remove(previous.lowercase())
        unsaved++
    }

    /** The words typed after [previous] that begin with [prefix] and are longer, most often first. */
    fun completions(previous: String, prefix: String, limit: Int): List<String> {
        val after = pairs[previous.lowercase()] ?: return emptyList()
        return after.entries.filter { it.key.length > prefix.length && it.key.startsWith(prefix, ignoreCase = true) }
            .sortedByDescending { it.value }.take(limit).map { it.key }
    }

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
        unsaved = 0
        settings.remove(KEY)
    }

    /** Drops the pair typed least, but not the one of [typed] just added to [among]. */
    private fun evict(among: Map<String, Int>, typed: String) {
        var least: Pair<String, String>? = null
        var count = Int.MAX_VALUE
        for ((previous, after) in pairs) for ((next, n) in after) if (n < count && !(after === among && next == typed)) { count = n; least = previous to next }
        val (previous, next) = least ?: return
        pairs[previous]?.remove(next)
        if (pairs[previous]?.isEmpty() == true) pairs.remove(previous)
    }

    private fun save() {
        unsaved = 0
        settings.setLines(KEY, pairs.flatMap { (previous, after) -> after.map { (next, n) -> "$previous\t$next\t$n" } })
    }

    companion object {
        /** Stands for the word before a sentence's first, which has none. */
        const val START = "."

        private const val KEY = "keyboard.next"
        private const val LIMIT = 5000
        private const val UNSAVED = 50

        // A word written after another, and one never written there: that counts as written
        // half a time, and once where it is a word that is written everywhere.
        private const val UNSEEN = 0.5f
        private const val UNSEEN_EVERYWHERE = 1f

        // How many times as often (as a logarithm) the other word must have been written there
        // for a finger on the edge between the two keys: a right word made wrong is worse
        // than a slip that stays. Then what each step more lets the finger be nearer its own
        // key's middle, as in [KeyNeighbours], and the furthest: never where it is not known
        // where the finger was (0.45 for a neighbour).
        private const val SURE = 2f
        private const val PER_LIKELIER = 0.044f
        private const val MOST = 0.4f

        /** How often a word was written after another to be offered there or to count as likelier. */
        internal const val OFTEN = 3

        // How far on the keys one that is offered may be (a key beside from its middle, not a
        // letter more or less), and how much more usual each doubling makes a word there: as
        // much as in the list, up to what sets a usual word apart from a rare one.
        private const val BESIDE = 0.75f
        private const val PER_TIMES = 13f
        private const val RAISED_MOST = 40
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
    private const val NOW = 90
    private const val MANY_MESSAGES = 150
    private const val EVERY_MESSAGE = 175
    private const val EVERY_SENTENCE = 200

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
            "geht's gibt's war's hab's mach's wär's wie's wenn's hat's ist's " +
            // Words even the whole list lacks, however usual they are.
            "überhaupt letztens öfter irgendwohin nirgendwohin überweise überweist überwiesen überweisen drücke drückst drück " +
            "träume träumst träum verspäte verspäten beeile beeilst beeil beeilen erinnere erinnerst erinner antworte antwortest " +
            "überlege überlegst überleg verliere verlierst gewinne gewinnst öffne öffnest schließe schließt schließ lache lachst " +
            "weine weinst ziehe ziehst zieh setze setzt setz stelle stellst stell lege legst leg hänge hängst häng wasche wäschst " +
            "wasch putze putzt putz räume räumst räum vergesse vergisst vergiss verlasse verlässt ausschlafen ausgeschlafen " +
            "drin such ka VPN feine feiner feinen feines weinen hetzt schob " +
            "heimgehen heimfahren heimkommen quatschen gequatscht chatten gechattet googeln gegoogelt liken gelikt streamen " +
            "gestreamt runterladen deinstallieren zocken gezockt kuschelig dreckig schmutzig unpünktlich spiegelglatt " +
            "krankgeschrieben Schoko Gefrierschrank Geschirrspüler Klopapier Rasierer Pulli Sneaker Geldtasche Kassa Bankomat " +
            "Kassenzettel Halsweh Kopfweh Bauchweh Krankmeldung Hausübung Homeoffice Bim Navi Match Sprachnachricht Ladekabel " +
            "ziele Butter Minute Mütze"
        ).split(' ')

    // What many messages have in them: when, where, who, what one does and how it was. The list
    // knows these words, but ranks "wirklich" behind "wirkte", and "zusammen" beside "zusammengefasst".
    // Not here: a noun that is a verb as well ("Frage", "Essen"), which would take its small letter.
    private val germanManyMessages = (
        "wirklich vielleicht eigentlich natürlich genau sicher bestimmt wahrscheinlich ungefähr ziemlich total echt " +
            "voll ganz einfach endlich leider zum Glück trotzdem deshalb deswegen außerdem sonst immer nie niemals oft " +
            "manchmal selten wieder schnell langsam bald später früher vorher nachher danach dann damals zuerst zuletzt " +
            "eben halt eh sowieso alles nichts etwas jemand niemand jeder alle viel viele wenig mehr weniger zusammen " +
            "allein alleine beide selber selbst zurück weiter weg raus rein rauf runter rüber drinnen draußen daheim " +
            "zuhause Hause oben unten hinten vorne links rechts überall nirgends irgendwo irgendwie irgendwann übrigens " +
            "hoffentlich gestern abends nachmittags mittags Abend Nacht Nachmittag Wochenende Montag Dienstag " +
            "Mittwoch Donnerstag Freitag Samstag Sonntag Woche Monat Jahr Tag Tage Stunde Stunden Minuten Uhr Zeit " +
            "Urlaub Ferien Weihnachten Ostern Silvester Geburtstag Party Kaffee Tee Bier Wasser Brot Frühstück " +
            "Mittagessen Abendessen Film Kino Musik Spiel Foto Fotos Bild Bilder Video Nachricht Nummer Adresse Telefon " +
            "Computer Auto Zug Bahn Bahnhof Flughafen Rad Fahrrad Straße Weg Stadt Haus Wohnung Zimmer Küche Bad Bett " +
            "Tür Fenster Schlüssel Tasche Geld Euro Karte Rechnung Arbeit Job Büro Chef Chefin Kollege Kollegin Kollegen " +
            "Besprechung Termin Termine Schule Klasse Lehrer Lehrerin Prüfung Test Hausaufgaben Mathe " +
            "Freund Freundin Freunde Familie Mama Papa Mutter Vater Bruder Schwester Eltern Kind Kinder Leute Frau Mann " +
            "Mädchen Hund Katze Arzt krank gesund müde hungrig Hunger Durst Lust Spaß Angst Problem Probleme Idee " +
            "Antwort Hilfe Plan Sache Sachen Ding Dinge Ahnung Ende Anfang Wetter Regen Schnee Sonne kalt " +
            "warm heiß nass schön schöne schönen schönes super toll cool lustig langweilig lecker nett lieb süß traurig " +
            "böse glücklich froh stolz sauer blöd dumm verrückt komisch wichtig richtig falsch egal klar fertig bereit " +
            "frei offen zu spät pünktlich früh neu neue neuen neues alt alte alten groß große großen klein kleine " +
            "kleinen lang kurz gute guten guter gutes besser beste besten schlecht schlimm perfekt teuer billig günstig " +
            "möglich unmöglich können müssen sollen wollen dürfen mögen möchten werden haben sein gehen kommen machen " +
            "sagen sehen fahren schreiben schicken anrufen telefonieren reden sprechen fragen antworten warten treffen " +
            "bleiben essen trinken schlafen aufstehen arbeiten lernen spielen kaufen einkaufen kochen helfen holen " +
            "abholen bringen mitbringen mitnehmen nehmen geben finden suchen brauchen denken glauben wissen verstehen " +
            "kennen hören lesen schauen anschauen probieren versuchen vergessen erinnern freuen fühlen hoffen wünschen " +
            "lieben vermissen lachen laufen sitzen stehen liegen stellen legen lassen aufmachen zumachen anfangen " +
            "aufhören losfahren ankommen heimkommen vorbeikommen mitkommen weggehen ausgehen duschen putzen waschen " +
            "aufräumen zahlen bezahlen bestellen reservieren buchen kosten kostet passieren passiert passt gemacht " +
            "gesagt gesehen gegangen gekommen gefahren geschrieben geschickt gekauft gegessen getrunken geschlafen " +
            "gearbeitet gelernt gespielt gefunden verloren gehört gelesen gedacht gewusst verstanden bekommen bekomme " +
            "bekommst kriegen kriege kriegst kriegt gewesen geworden wurde angerufen getroffen geholfen gebracht " +
            "mitgebracht mitgenommen muss musste mussten konnte konnten wollte wollten sollte sollten durfte könnte " +
            "könnten würde würden wäre wären hätte hätten war waren hatte hatten gibt gab kommt geht macht sagt sieht " +
            "fährt schreibt wartet bleibt isst schläft arbeitet lernt spielt kauft braucht denkt glaubt weiß versteht " +
            "steht liegt läuft denn weil wenn ob dass als aber oder also sondern obwohl damit bevor nachdem während bis " +
            "seit ohne gegen für über unter zwischen neben hinter vor nur auch sehr so heute dich mich unser unsere " +
            "unseren eure euer eins zwei drei vier fünf sechs sieben acht neun zehn elf zwölf zwanzig halb viertel erste " +
            "ersten letzte letzten nächste nächsten nächstes nächster letztes anderen andere anders welche welcher " +
            "welches diese dieser dieses genug fast kaum sogar wenigstens mindestens höchstens gern gerne lieber am " +
            "liebsten bin ist sind seid habt wollt könnt müsst sollt wohl zwar dafür dagegen dazu darüber davon daran " +
            "dabei darum wozu wofür womit woher wohin worüber"
        ).split(' ')

    // What nearly every message has in it. An encyclopedia has "mit" far more often than
    // "mir", and "sich" than "dich": as it counts, half of these would be slips of other words.
    private val germanEveryMessage = (
        "ich du wir mir dir mich dich uns euch ihr mein meine meinen meinem meiner dein deine deinen deinem deiner " +
            "ja nein nicht hab habe hast bin bist kann kannst will willst muss musst mal was wo wer wann warum wie doch " +
            "schon noch jetzt gleich gerade heute morgen gut hier da so tu tut geht gibt danke bitte"
        ).split(' ')

    // Whom a message is about: as usual there as "der" and "und" are in an encyclopedia. A
    // stroke for "sie" was mostly taken for "die" otherwise.
    private val germanEverySentence = listOf("ich", "du", "sie", "wir", "er", "es")

    // What came up since the list was made (2014), and what is said in Austria: known and offered, but
    // behind the usual words. Not here: what is mostly a slip of one of those ("haten", "sus").
    private val germanNow = (
        // Doing things with a phone or a computer.
        "checke checkst checkt checken gecheckt cancle cancelt canceln gecancelt code codest codet coden gecodet merge mergen gemergt " +
            "committen committet pushe pushen gepusht pullen gepullt deploye deployen deployt debugge debuggen gedebuggt refactoren patchen gepatcht " +
            "hosten gehostet reposten repostet like likst likt disliken gedisliket zocke zockst zockt game gamest gamen gegamt chille chillst chillt " +
            "chillen gechillt chillig cringe flexen geflext roaste roasten geroastet triggere triggert triggern getriggert ghoste ghostet ghosten geghostet shippen " +
            "crushen simpen faken gefakt mobben mobbt gemobbt google googelst googelt snappen gesnappt whatsappen screenshotten update updaten " +
            "updatet geupdatet downloade downloaden downgeloadet gedownloadet uploade uploaden upgeloadet geuploadet runtergeladen raufgeladen raufladen deinstalliert " +
            "deinstalliere neustarten neugestartet entsperre entsperrt entsperren einloggen eingeloggt ausloggen ausgeloggt deabonnieren entfolgen " +
            "stummschalten stummgeschaltet swipen geswipt scrolle scrollst scrollen gescrollt spoilern gespoilert joggen gejoggt bouldern gebouldert " +
            // Names.
            "TikTok TikToks Insta YouTube YouTuber YouTuberin Reddit Discord Twitch Netflix Spotify ChatGPT Claude Gemini GitHub GitLab Kotlin AirPods " +
            "Billa Bipa Hofer MediaMarkt Willhaben Zalando Shein Temu Vinted Klarna PayPal Airbnb Almdudler Aperol Railjet Moodle WebUntis Untis " +
            "KI KIs Alexa Siri iPhone iPad MacBook " +
            // Things.
            "Streamer Streamerin Gamer Follower Abos Powerbank Handyhülle Displayschutz Bildschirmfoto Videocall Videoanruf Gruppenchat Memes Meme Reel Reels " +
            "Playlist Trailer Deadline Workflow Token Tokens Prompt Prompts Branch Branches Commit Commits Release Releases Bug Bugs Feature Features Thread Threads " +
            "Flugmodus Dunkelmodus Ladestation Smartwatch Laptoptasche Jetlag Proteinshake Workout Gym Hoodie Hoodies Leggings Smoothie Bubbletea " +
            "Liegestütz Liegestütze Kniebeugen Bankdrücken Digga Dicka Sheesh Rizz Vibe Vibes Crush Gender gendern gendert gegendert " +
            // School, and the way there.
            "Schulübung Hausübungen Hü Hüs Schularbeit Schularbeiten Matura Maturant Maturantin Maturanten HTL HAK Klassenvorstand Klassensprecher " +
            "Klassensprecherin Supplierstunde Supplierstunden Supplierung supplieren suppliert Freistunde Freistunden Pausenhof Turnsaal Turnstunde Religionsstunde " +
            "Mathestunde Englischstunde Deutschstunde Nachzipf Laptopklasse Projektwoche Skikurs Schikurs Sportwoche Wandertag Elternsprechtag " +
            "Öffi Öffis Klimaticket Jugendticket Anschlusszug Schienenersatzverkehr Mopedschein Bankomatkarte Erlagschein " +
            // Food and feasts.
            "Erdäpfel Erdäpfelsalat Erdäpfelpüree Paradeiser Schlagobers Obers Topfen Topfenstrudel Apfelstrudel Marille Marillen Marillenknödel Ribisel Ribiseln Karfiol " +
            "Fisolen Melanzani Eierschwammerl Schwammerl Palatschinke Palatschinken Kaiserschmarrn Germknödel Leberkäse Leberkäsesemmel Leberkässemmel Käsekrainer " +
            "Langos Schweinsbraten Backhendl Grillhendl Hendl Faschiertes faschierte faschierten Kasnocken Kasspatzen Tafelspitz Krapfen Kipferl Vanillekipferl " +
            "Lebkuchen Punsch Glühwein Raclette Krügerl Seidl Spritzer Eistee Krampus Christkind Christkindl Christkindlmarkt Adventkalender Adventkranz " +
            // How it is said there.
            "eh oida heast bissi bisserl gscheit gscheid deppert urfad urcool urgut fesch leiwand sudern tschick grantig hatschen gehatscht latschen gelatscht " +
            "hackeln raunzen schifahren skifahren rodeln schifoan pfiat griaß servas bussal bissal daham heuriger Heuriger Heurigen"
        ).split(' ').distinct()

    // More of what is said and not written in an encyclopedia, found by looking which of the 30,000 most
    // usual words of films and forums were changed though they were typed right: "geschmeckt" was made
    // "geschmückt", "geguckt" "geduckt", "konntest" "könntest", "deins" "eins".
    private val germanSpoken = (
        "geschmeckt leckere leckeren leckerer leckeres eklige ekligen nennst konntest wurdest musstest solltet durftest sagtest " +
            "möchtet verkaufe verkaufst anfange anfängst fängst schalte schaltest tippst getippt verpasse wirfst trägst bluten drucke " +
            "ausdrucken ausgedruckt kapiere kapierst kapiert kapieren labern labert gelabert geguckt angeguckt geduscht geklickt " +
            "klicke geklingelt klingelt verlinken verlinkt fieser blöder blöden blödes doofen dämlich dämliche bescheuert bekloppt " +
            "abartig wurscht schlapp mieser fleißig Mikros Promis Schiri Dinger Dingen Nickerchen Kissen rausgehen rausgeh " +
            "rausgegangen rauskommen rauskommt rausgekommen rausholen rausfinden rausgefunden reinkommen reinkommt reingehen " +
            "reinschauen runterkommen rumliegen rumlaufen hinfahren hinkommen hinbekommen hinkriegen vorbeischauen vorbeikommst " +
            "nachschauen anschaue angeschaut anmachen aufregen aufgeregt aufpassen aufgepasst klarkommen klarkomme loslegen " +
            "durchatmen wohlfühlen wohlfühle nachdenken nachdenke bedanke wundere wunderst beneide informiere zweifle sammle packst " +
            "stirbst zahlst schwöre schwörst schwör gönnst traust erkläre erklärst erklär erfährst erfahre bestelle bestellst tausche " +
            "rieche riechst schiebe platze vorstelle vorstellst verbringe verbringst erwartest gefrühstückt genieße wehtun gekriegt " +
            "unsers andersrum irgendwem irgendwen meinetwegen vorhin schätze nachhause hinterm unterm"
        ).split(' ')

    private val germanRareSpoken = (
        "hehe hihihi boah aua autsch pfui igitt häh hä jup jap soo sooo jawohl ähem hust huch pst psst oha sprech lern ess nehm " +
            "nenn schaun sagste haste biste kannste willste siehste gehn sehn stehn müd nich vllt vll eigtl jmd iwie iwas vlt glg " +
            "hdgdl gn8 omg deko Deko reha Reha Quali Kita Kitas Azubi Azubis Shirt Shirts Smoothies Trampolin Shisha Mobbing " +
            "Shitstorm Fastfood Papierkram Bauchgefühl Hustensaft Sauerei Abzocke Knackpunkt Kracher Fehlanzeige Viecher Teenie " +
            "Teenies shoppe shoppen geshoppt bemerke bemerkst entscheide entscheidest erwähne erwähnst heul heule heulst geheult " +
            "kiffen gekifft furz furzen ausrasten ausgerastet rausschmeißen rausgeschmissen rauswerfen rausgeworfen reingefallen " +
            "reinziehen reinlegen rumhängen rumgehangen runterfallen runtergefallen hochladen hochgeladen anfühlt angefühlt anlügen " +
            "angelogen verarschen verarscht versaut versaue versauen anprobieren anprobiert aufwachen aufgewacht aufwache einschlafen " +
            "eingeschlafen aufstehe aufgestanden abhauen abgehauen abhole mitkommst mitkomme vorbeibringen vorbeigebracht zurückrufen " +
            "zurückrufe knackig ungut schwindelig langweile stinkt stinken gestunken nervig nervige nervt genervt cooles coole cooler " +
            "coolen tolles toller tollen blocken geblockt stocken auftragen verschlafen verpennt pennen gepennt brummt glitzert " +
            "wehgetan tschuldigung komischerweise überraschenderweise gottseidank samstagmorgen gestrige geile geilen geiler geiles " +
            "geilste Glitzer Herzchen gabs weils siehts machts solls sprecht schwimm starrte verrecken äquivalent äquivalente merci " +
            "neon Fliesen Bein Beine toppen rocken eklig draus nenne mögt esst fange tippe wirf trag trage blute fies fiese faden " +
            "fade blöde doof doofe wirr mies miese Mikro Promi Karre Heft Decke packe pack zahle gönne gönn tanze tanzt atme atmen " +
            "deins meins seins überm übern"
        ).split(' ')

    // Known, so that they stay as they were typed ("scheisse" is no "schieße"), and never offered, as what
    // LatinIME marks as offensive. Not here: what is a key beside a usual word and mostly its slip
    // (one letter from "Jacke"), which nobody wants to have sent.
    private val germanRude = (
        "scheiss scheisse scheissen beschissen beschissene beschissenen geschissen scheißegal scheissegal schiss schiß gekackt verkackt " +
            "gepisst verpiss verpisst angepisst fickt gefickt verfickt verfickte verfickten gebumst fotze fotzen arschlöcher wichsen " +
            "hurensohn hurensöhne pimmel muschi geilsten vollidioten bitch fuck fucking"
        ).split(' ')

    // LatinIME's German list has 63 words that begin with a small umlaut, where it has 886 with a
    // capital one: "Übernahme", but not "übernehmen", nor "ändern", "öffnen", "älter". A word that is
    // not there was made into one that is ("älter" into "Ämter").
    private val germanUmlauts = (
        "ändern ändere änderst ändert änderte geändert ähnlich ähnliche ähnlichen ähnlicher ähnliches älter ältere älteren " +
            "älterer älteres älteste ältesten ältester ängstlich ängstliche ärgern ärgere ärgerst ärgert ärgerlich äußern äußert " +
            "äußerst äußere äußeren öffnen öffne öffnest öffnet öffnete öffentlich öffentliche öffentlichen öffentlicher öfter öfters " +
            "österreichisch österreichische österreichischen örtlich üben übe übst übt geübt übel üblich übliche üblichen " +
            "üblicherweise übrig übrige übrigen überall überhaupt übermorgen übernächste übernächsten übernächstes überlegen überlege " +
            "überlegst überlegt überraschen überrascht überraschend übernehmen übernehme übernimmst übernimmt übernommen übernachten " +
            "übernachte übernachtest übernachtet übersetzen übersetze übersetzt übertreiben übertreibe übertreibst übertreibt " +
            "übertrieben überprüfen überprüfe überprüfst überprüft überweisen überweise überweist überwiesen überzeugen überzeugt " +
            "überzeugend überholen überholt überspringen überspringe übersprungen überreden überredet überfahren überleben überlebe " +
            "überlebt überlassen überlasse übersehen übersehe übersieht übertragen überträgt überarbeiten überarbeite überarbeitet " +
            "überfordert überflüssig übersichtlich überfüllt"
        ).split(' ')

    private val germanRareUmlauts = (
        "änderten ähneln ähnelt ärgerte ärgerliche ärztlich ärztliche ärztlichen äußerte äußerer äußeres äußerlich äh ähm ätzend " +
            "ätzende ästhetisch ächzen öffneten öffentliches ökologisch ökologische ökologischen ökonomisch ökonomische " +
            "österreichischer österreichisches öde ölig ölen örtliche örtlichen östlich östliche östlichen übte übten übend üble " +
            "üblen übler übles üblicher übliches übriges übrigbleiben üppig üppige übernächster übereinander überaus überdies " +
            "übermäßig überglücklich überfällig überwiegend überraschende überregional übermüdet übergewichtig überqualifiziert " +
            "übertriebene überheblich überlegte überlegten überrasche überraschst überraschte übernahm übernachteten übersetzte " +
            "überprüfte überwies überzeuge überzeugte überziehen überzieht überzogen überhole überholst überholte überqueren " +
            "überquere überquert überrede überredest überfährt überlebst überlebte überlässt überlastet überwachen überwacht " +
            "überträgst übertragbar überblicken überbrücken überdenken überdenke überdacht übereinstimmen überfallen überfällt " +
            "überfliegen überfliege überflogen überfluten überflutet überfordern übergeben übergebe übergibt übergab übergehen " +
            "übergangen überhören überhört überkommen überreichen überreicht überreichte überschätzen überschätzt überschneiden " +
            "überschneidet überschreiben überschrieben überschreiten überschreitet überschritten überschwemmt überspielen überspielt " +
            "überstanden überstehen übersteht übersteigen übersteigt überstürzen übertönt übertreffen übertrifft übertroffen " +
            "überwältigt überwältigend überwiegen überwiegt überwinden überwunden überladen überbacken überbackene überbewertet " +
            "übergeschnappt übergriffig überkochen überlaufen überläuft überliefert übermitteln übermittelt überrannt überrumpelt " +
            "überschaubar überschüssig übersät übersiedeln übersiedelt überspannt überstimmt übertrumpfen überwintern überwintert " +
            "übereilt überdimensional übertragbare überpünktlich überempfindlich"
        ).split(' ')

    private val englishTalk = (
        "lol haha yep nope gonna wanna gotta kinda hmm grandma grandpa omg idk tbh thx pls brb btw yay ugh oops " +
            "info PR ate hid hut hood hack vet tear tears ant dine selfie livestream dunno lemme gimme nah ain't y'all wfh lmao lmk bff covid"
        ).split(' ')

    // Known, but no more usual than that: in a German sentence it is an "über" without its dots.
    private val englishNow = listOf("uber")

    /** The words added to [language]'s list. */
    fun of(language: KeyboardLanguage): List<Pair<String, Int>> =
        if (language == KeyboardLanguage.German) germanEverySentence.map { it to EVERY_SENTENCE } + germanEveryMessage.map { it to EVERY_MESSAGE } +
            germanManyMessages.map { it to MANY_MESSAGES } + (german + germanTalk + germanSpoken + germanUmlauts).map { it to FREQUENCY } +
            (germanNow + germanRareSpoken + germanRareUmlauts).map { it to NOW } + germanRude.map { it to 0 }
        else (english + englishTalk).map { it to FREQUENCY } + englishNow.map { it to NOW }
}
