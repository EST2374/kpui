package dev.kpui.examples.keyboard

import dev.kpui.SettingsStore
import kotlin.math.roundToInt

/** [typed] was meant as [meant], as the user put it right by hand; [sure] once it happened twice. */
data class OwnSlip(val typed: String, val meant: String, val sure: Boolean)

/**
 * What the user mistyped and put right by hand, kept on the phone only, in the keyboard's
 * settings, and never from a field that asked not to learn. The word meant is offered after the
 * first time and put in by a space after the second: the word list alone leaves many slips as
 * they are, because they may be words it lacks.
 */
class OwnSlips(private val settings: SettingsStore) {
    private class Meant(val word: String, var times: Int)

    // By what was typed, in lowercase; the oldest first.
    private val slips = LinkedHashMap<String, Meant>()

    init {
        for (line in settings.lines(KEY)) {
            val parts = line.split('\t')
            if (parts.size == 3) slips[parts[0]] = Meant(parts[1], parts[2].toIntOrNull() ?: 1)
        }
    }

    /** How many slips are kept. */
    val size: Int get() = slips.size

    /** What [typed] was meant as the times before, or `null`. */
    fun meant(typed: String): OwnSlip? = slips[typed.lowercase()]?.let { OwnSlip(typed, it.word, it.times >= SURE) }

    /** [typed] was put right to [meant]. */
    fun record(typed: String, meant: String) {
        if (typed.length > LONGEST || meant.length > LONGEST) return
        val slip = typed.lowercase()
        // The other way round, one of the two was a change of mind.
        slips.remove(meant.lowercase())
        val before = slips.remove(slip)
        // Meant as another word than before: it begins again.
        slips[slip] = Meant(meant, if (before?.word == meant) before.times + 1 else 1)
        if (slips.size > LIMIT) slips.remove(slips.keys.first())
        save()
    }

    /** [typed] was meant so after all. */
    fun forget(typed: String) {
        if (slips.remove(typed.lowercase()) != null) save()
    }

    /** Forgets every slip that [word] was meant with. */
    fun forgetMeant(word: String) {
        if (slips.values.removeAll { it.word.equals(word, ignoreCase = true) }) save()
    }

    /** Every slip kept, the newest first. */
    fun all(): List<OwnSlip> = slips.entries.map { OwnSlip(it.key, it.value.word, it.value.times >= SURE) }.asReversed()

    /** Forgets every slip. */
    fun clear() {
        slips.clear()
        settings.remove(KEY)
    }

    private fun save() = settings.setLines(KEY, slips.map { (typed, meant) -> "$typed\t${meant.word}\t${meant.times}" })

    private companion object {
        const val KEY = "keyboard.slips"
        const val SURE = 2
        const val LIMIT = 300
        const val LONGEST = 40
    }
}

/**
 * Where the user's thumbs land beside the middle of the keys they aim at, learned from the words
 * that came out right and from those put right: some thumbs land low, a left one often to the
 * right. The corrections then judge a letter from where this user would have hit it
 * ([KeyNeighbours]). In parts of a key's width and height, for each letter, a letter hit
 * seldom leaning on all the others. No text can be read from it.
 */
class ThumbPlaces(private val settings: SettingsStore = SettingsStore.inMemory()) {
    private val counts = IntArray(LETTERS)
    private val x = FloatArray(LETTERS)
    private val y = FloatArray(LETTERS)
    private var unsaved = 0

    /** How many letters it was learned from. */
    var letters: Int = 0
        private set
    private var allX = 0f
    private var allY = 0f

    init {
        for (line in settings.lines(KEY)) {
            val parts = line.split('\t').map { it.toIntOrNull() ?: 0 }
            if (parts.size != 4) continue
            val (at, count, right, down) = parts
            // What is kept may be anything, after a restored backup or a file that was cut: a count
            // below nought made the means no numbers at all, and the keyboard then failed every time
            // it wrote them down, which it does whenever it hides.
            if (count <= 0) continue
            if (at == ALL) {
                letters = minOf(count, MOST_COUNTED)
                allX = (right / STEPS).coerceIn(-FURTHEST, FURTHEST)
                allY = (down / STEPS).coerceIn(-FURTHEST, FURTHEST)
            } else if (at in 0 until LETTERS) {
                counts[at] = minOf(count, MOST_COUNTED)
                x[at] = (right / STEPS).coerceIn(-FURTHEST, FURTHEST)
                y[at] = (down / STEPS).coerceIn(-FURTHEST, FURTHEST)
            }
        }
    }

    /** How far right of a key's middle the thumbs land on the whole, in parts of its width. */
    val right: Float get() = allX * letters / (letters + FIRST_LETTERS)

    /** How far below a key's middle they land on the whole, in parts of its height. */
    val below: Float get() = allY * letters / (letters + FIRST_LETTERS)

    /** How far right of the middle of [char]'s key the thumb lands, in parts of its width. */
    fun rightOn(char: Char): Float = leaning(char, x, right)

    /** How far below the middle of [char]'s key the thumb lands, in parts of its height. */
    fun belowOn(char: Char): Float = leaning(char, y, below)

    private fun leaning(char: Char, own: FloatArray, all: Float): Float {
        if (char.code >= LETTERS) return all
        val count = counts[char.code]
        return ((own[char.code] * count + all * FIRST_HITS) / (count + FIRST_HITS)).coerceIn(-MOST, MOST)
    }

    /** A thumb that aimed at [char] landed [right] and [below] of its middle, in parts of the key. */
    fun record(char: Char, right: Float, below: Float) {
        if (char.code >= LETTERS) return
        // The mean of all, and later of the last ones: people change phones, cases and thumbs.
        val count = ++counts[char.code]
        val weight = 1f / minOf(count, LAST_HITS)
        x[char.code] += (right - x[char.code]) * weight
        y[char.code] += (below - y[char.code]) * weight
        val weightOfAll = 1f / minOf(++letters, LAST_LETTERS)
        allX += (right - allX) * weightOfAll
        allY += (below - allY) * weightOfAll
        if (++unsaved >= SAVE_AFTER) save()
    }

    /** Writes what was learned since the last time to the settings. */
    fun save() {
        if (unsaved == 0) return
        unsaved = 0
        val lines = ArrayList<String>()
        lines += line(ALL, letters, allX, allY)
        for (at in counts.indices) if (counts[at] > 0) lines += line(at, counts[at], x[at], y[at])
        settings.setLines(KEY, lines)
    }

    private fun line(at: Int, count: Int, x: Float, y: Float) = "$at\t$count\t${(x * STEPS).roundToInt()}\t${(y * STEPS).roundToInt()}"

    /** Forgets it all. */
    fun clear() {
        counts.fill(0)
        x.fill(0f)
        y.fill(0f)
        letters = 0
        allX = 0f
        allY = 0f
        unsaved = 0
        settings.remove(KEY)
    }

    private companion object {
        const val KEY = "keyboard.thumbs"
        const val LETTERS = 256
        const val ALL = -1
        // What is written: thousandths of a key.
        const val STEPS = 1000f
        // How many letters it takes for the mean of all to count half, and hits on one key for
        // that key's own to count as much as the others'.
        const val FIRST_LETTERS = 40f
        const val FIRST_HITS = 15f
        // Of how many hits the mean is, on one key and on all.
        const val LAST_HITS = 100
        const val LAST_LETTERS = 1000
        // Nobody aims further off than this: beyond it something else was learned.
        const val MOST = 0.35f
        // No landing is counted further from its key than the next key but one.
        const val FURTHEST = 2f
        // More than anybody types, and far from where counting on would start again below nought.
        const val MOST_COUNTED = 1_000_000_000
        const val SAVE_AFTER = 200
    }
}
