package dev.kpui.editor.model

/**
 * The edits that turn [old] into [new], whole lines each, sorted and in [old]'s offsets: what
 * lies between them is the same in both, so carets and folds there can stay where they are.
 * Myers' algorithm, the shortest way from one to the other. Where more than [limit] lines are
 * gone or new it stops looking and takes everything between the common start and end as one edit.
 */
internal fun lineEdits(old: String, new: String, limit: Int = 1000): List<Edit> {
    if (old == new) return emptyList()
    val from = lineStarts(old)
    val to = lineStarts(new)
    // The last entry is the text's end, not a line.
    val oldCount = from.size - 1
    val newCount = to.size - 1
    fun same(a: Int, b: Int): Boolean {
        val length = from[a + 1] - from[a]
        return length == to[b + 1] - to[b] && old.regionMatches(from[a], new, to[b], length)
    }
    var head = 0
    while (head < oldCount && head < newCount && same(head, head)) head++
    var tail = 0
    while (tail < oldCount - head && tail < newCount - head && same(oldCount - 1 - tail, newCount - 1 - tail)) tail++
    val edits = ArrayList<Edit>()
    fun edit(oldFrom: Int, oldTo: Int, newFrom: Int, newTo: Int) {
        if (oldFrom < oldTo || newFrom < newTo) edits.add(Edit(from[oldFrom], from[oldTo], new.substring(to[newFrom], to[newTo])))
    }
    val kept = keptLines(oldCount - head - tail, newCount - head - tail, limit) { a, b -> same(head + a, head + b) }
    var atOld = head
    var atNew = head
    // Backwards, as they were found.
    for (i in kept.indices.reversed()) {
        val (a, b) = kept[i]
        edit(atOld, head + a, atNew, head + b)
        atOld = head + a + 1
        atNew = head + b + 1
    }
    edit(atOld, oldCount - tail, atNew, newCount - tail)
    return edits
}

// Where each line starts, and the end of the text last; a line includes its break.
private fun lineStarts(text: String): IntArray {
    var count = 2
    for (at in 0 until text.length - 1) if (text[at] == '\n') count++
    val starts = IntArray(count)
    var line = 0
    for (at in 0 until text.length - 1) if (text[at] == '\n') starts[++line] = at + 1
    starts[count - 1] = text.length
    return starts
}

// The lines both sides keep, last first, as their numbers on each side; none where it takes
// more than limit steps to find them.
private fun keptLines(oldCount: Int, newCount: Int, limit: Int, same: (Int, Int) -> Boolean): List<Pair<Int, Int>> {
    if (oldCount == 0 || newCount == 0) return emptyList()
    val most = minOf(oldCount + newCount, limit)
    // How far each diagonal (old line minus new line) got, and the same before every step.
    val reach = IntArray(2 * most + 3)
    val middle = most + 1
    val steps = ArrayList<IntArray>()
    for (step in 0..most) {
        steps.add(reach.copyOfRange(middle - step - 1, middle + step + 2))
        for (diagonal in -step..step step 2) {
            val down = diagonal == -step || diagonal != step && reach[middle + diagonal - 1] < reach[middle + diagonal + 1]
            var a = if (down) reach[middle + diagonal + 1] else reach[middle + diagonal - 1] + 1
            while (a < oldCount && a - diagonal < newCount && same(a, a - diagonal)) a++
            reach[middle + diagonal] = a
            if (a >= oldCount && a - diagonal >= newCount) return walkBack(steps, oldCount, newCount)
        }
    }
    return emptyList()
}

private fun walkBack(steps: List<IntArray>, oldCount: Int, newCount: Int): List<Pair<Int, Int>> {
    val kept = ArrayList<Pair<Int, Int>>()
    var a = oldCount
    var b = newCount
    for (step in steps.indices.reversed()) {
        val reach = steps[step]
        val middle = step + 1
        val diagonal = a - b
        val down = diagonal == -step || diagonal != step && reach[middle + diagonal - 1] < reach[middle + diagonal + 1]
        val before = if (down) diagonal + 1 else diagonal - 1
        val startOld = if (step == 0) 0 else reach[middle + before]
        val startNew = if (step == 0) 0 else startOld - before
        while (a > startOld && b > startNew && (step == 0 || a > (if (down) startOld else startOld + 1))) {
            a--
            b--
            kept.add(a to b)
        }
        a = startOld
        b = startNew
    }
    return kept
}
