package dev.kpui.editor.model.lsp

import dev.kpui.editor.model.Document
import dev.kpui.editor.model.Rope

/**
 * The offsets of [edits] in [rope], sorted by where they start, with their texts: what
 * [Document.replaceRanges] takes. The protocol does not order a file's edits, but they may not
 * overlap; one that does anyway is left out rather than garbling the text.
 */
internal fun rangesOf(rope: Rope, edits: List<TextEdit>): Pair<List<IntRange>, List<String>> {
    // Sorting is stable, so inserts at one place stay in the order the server gave them.
    val sorted = edits.map { rope.offsetsOf(it.range) to it.newText }.sortedBy { it.first.first }
    val ranges = ArrayList<IntRange>(sorted.size)
    val texts = ArrayList<String>(sorted.size)
    var end = 0
    for ((range, text) in sorted) {
        if (range.first < end) continue
        ranges += range
        texts += text
        end = range.last + 1
    }
    return ranges to texts
}

/** Makes [edits], a server's edits of this document, as one step for undo. */
fun Document.applyEdits(edits: List<TextEdit>) {
    if (edits.isEmpty()) return
    val (ranges, texts) = rangesOf(rope, edits)
    replaceRanges(ranges, texts)
}

/** [text] with [edits] made, for a file that is not open in an editor. */
fun applyEdits(text: String, edits: List<TextEdit>): String {
    if (edits.isEmpty()) return text
    val (ranges, texts) = rangesOf(Rope.of(text), edits)
    val out = StringBuilder(text.length)
    var at = 0
    for (i in ranges.indices) {
        out.append(text, at, ranges[i].first)
        out.append(texts[i])
        at = ranges[i].last + 1
    }
    out.append(text, at, text.length)
    return out.toString()
}
