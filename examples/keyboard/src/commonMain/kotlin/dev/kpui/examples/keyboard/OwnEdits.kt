package dev.kpui.examples.keyboard

/**
 * Tells a field's reports of its caret that answer the keyboard's own edits from those of a
 * caret the user or the app moved.
 *
 * A field reports its caret after every change, and it reports late: an app answers on its
 * own thread, some only with their next frame. Typing fast, the report of the space after a
 * word arrives when the next word's first letter is already being composed, and it looks like a
 * caret moved away from that letter. Taken as one, it ended the word after one letter: the
 * rest of it was a word of its own to the suggestions and to the correction a space makes.
 *
 * So the keyboard keeps where each of its edits leaves the caret, and a report of one of those
 * places is its own, however late. Only the caret is followed, in UTF-16 units as fields count;
 * where the keyboard cannot know it (a key it sent, a selection it replaced), it says so with
 * [lost]: the field's next report that is none of the keyboard's own tells where the caret is,
 * and what the keyboard has written since (the first letters of the next line, typed before
 * Enter's report came) is followed from there ([settled]).
 */
class OwnEdits(private val keepMillis: Long = 2000) {
    // Where the caret is once the field has made every edit so far; -1 when that is not known.
    private var caret = -1
    private var composingStart = -1

    // The carets the edits not yet reported lead to, oldest first, and when each was made. Room
    // for a field that is a second behind a fast typist.
    private var places = IntArray(64)
    private var times = LongArray(64)
    private var count = 0

    // After [lost]: how many of the places were expected before it, and where the caret was
    // taken to be then. The places from there on are that far off the field's; -1 for no guess.
    private var guessAt = -1
    private var guessed = 0

    /**
     * Whether the last report told where the caret was after something the keyboard could not
     * follow ([lost]), with edits of the keyboard's own made since: those stand, and the word
     * being typed with them is none the report ends.
     */
    var settled = false
        private set

    /** The caret the keyboard expects after its edits so far, or -1. */
    val expectedCaret: Int get() = caret

    /** A field starts with its caret at [at] (-1 when the app does not say). */
    fun start(at: Int) {
        caret = at
        composingStart = -1
        count = 0
        guessAt = -1
        settled = false
    }

    /** The word being composed is now [length] long. */
    fun composed(length: Int, now: Long) {
        if (caret < 0) return
        val start = if (composingStart >= 0) composingStart else caret
        composingStart = if (length == 0) -1 else start
        caret = start + length
        expect(now)
    }

    /** The composed word became text. The caret stays, and fields report the word's end. */
    fun finished(now: Long) {
        composingStart = -1
        if (caret >= 0) expect(now)
    }

    /** Text of [length] was written, in the composed word's place where there is one. */
    fun committed(length: Int, now: Long) {
        if (caret < 0) return
        val start = if (composingStart >= 0) composingStart else caret
        composingStart = -1
        caret = start + length
        expect(now)
    }

    /**
     * [length] of the text up to [end], where the field said its caret is once it has made
     * every edit so far, became the composed word again.
     */
    fun takenUp(length: Int, end: Int, now: Long) {
        // That answer settles what was not known ([lost]).
        if (guessAt >= 0) count = guessAt
        guessAt = -1
        composingStart = end - length
        caret = end
        expect(now)
    }

    /** [length] of text before the caret was deleted. */
    fun deleted(length: Int, now: Long) {
        if (caret < 0) return
        caret = (caret - length).coerceAtLeast(0)
        expect(now)
    }

    /**
     * The keyboard did something whose effect on the caret it cannot tell (a key it sent). The
     * field will report it; until then the keyboard's edits are followed from where the caret
     * was, and moved along once that report says how far off this is.
     */
    fun lost() {
        composingStart = -1
        if (caret < 0) {
            count = 0
            return
        }
        // A second one before the first is known: what was written between them is not followed.
        if (guessAt >= 0) count = guessAt
        guessAt = count
        guessed = caret
    }

    /**
     * The field reports its selection from [start] to [end] at [now], with the word being
     * composed beginning at [composing] (-1 for none). `true` when that is where one of the
     * keyboard's edits left the caret; `false` for a caret moved by anything else, which is
     * where the keyboard goes on from.
     */
    fun reported(start: Int, end: Int, now: Long, composing: Int = -1): Boolean {
        // An edit a field never reported must not make a later tap at its place the keyboard's:
        // once the keyboard has been still for a while, nothing is expected any more. (Not each
        // edit by its own age: a field that is behind reports late what is still to come.)
        if (count > 0 && now - times[count - 1] > keepMillis) {
            count = 0
            guessAt = -1
        }
        settled = false
        if (start == end) {
            val sure = if (guessAt < 0) count else guessAt
            for (i in 0 until sure) {
                if (places[i] == start) {
                    // Reports come in the order of the edits: what led here is done with.
                    drop(i + 1)
                    return true
                }
            }
            if (guessAt >= 0) {
                // The report of what the keyboard could not follow: the caret is here, and
                // every edit made since is as far off as the guess was.
                val off = start - guessed
                drop(guessAt)
                for (i in 0 until count) places[i] += off
                caret += off
                if (composingStart >= 0) composingStart += off
                settled = count > 0
                guessAt = -1
                return false
            }
        }
        count = 0
        guessAt = -1
        composingStart = if (start == end) composing else -1
        caret = if (start == end) start else -1
        return false
    }

    private fun expect(now: Long) {
        if (count == places.size) drop(1)
        places[count] = caret
        times[count] = now
        count++
    }

    private fun drop(first: Int) {
        if (first <= 0) return
        places.copyInto(places, 0, first, count)
        times.copyInto(times, 0, first, count)
        count -= first
        if (guessAt >= 0) guessAt = (guessAt - first).coerceAtLeast(0)
    }
}

/**
 * A field reports its selection ([selectionStart] to [selectionEnd]) and the word it shows as
 * being composed ([composingStart] to [composingEnd], -1 for none) at [now]: the keyboard
 * takes it as a moved caret ([KeyboardModel.selectionMoved]) unless it is its own doing.
 *
 * Its own is the caret where one of its edits left it, as [edits] knows them, however late the
 * app says so; the report of a key the keyboard sent when it has typed on since
 * ([OwnEdits.settled]); and the caret at the end of the word being typed, for where the
 * keyboard lost track of the place. Answers whether the caret had moved.
 */
fun KeyboardModel.fieldReported(
    edits: OwnEdits, selectionStart: Int, selectionEnd: Int, composingStart: Int, composingEnd: Int, now: Long,
): Boolean {
    val expected = edits.reported(selectionStart, selectionEnd, now, composingStart)
    // The report of Enter or an arrow, come after the next word was begun, does not end that word.
    val own = expected || edits.settled && composing.isNotEmpty() ||
        composing.isNotEmpty() && composingEnd >= 0 && selectionStart == composingEnd && selectionEnd == composingEnd
    if (!own) selectionMoved(collapsed = selectionStart == selectionEnd) else if (!expected) fieldChanged()
    return !own
}
