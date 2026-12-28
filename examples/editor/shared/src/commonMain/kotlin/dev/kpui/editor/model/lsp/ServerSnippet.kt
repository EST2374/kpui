package dev.kpui.editor.model.lsp

import dev.kpui.editor.model.Expansion

/**
 * The text of a proposal with places to fill in, as the protocol writes it: `$1` or `${2:name}` is a
 * place Tab goes to, `${3|a,b|}` one with a choice, of which the first stands there, `$0` where the
 * caret ends. A place that comes twice is visited once and says the same at first. Variables
 * (`${TM_FILENAME:x}`) are not known here: what stands behind the colon takes their place. What
 * is no such thing stays as it is written.
 */
internal object ServerSnippet {
    /**
     * [text] written out: its lines after the first begin with [indent], a tab is [indentUnit],
     * and lines end with [lineBreak].
     */
    fun expand(text: String, indent: String = "", indentUnit: String = "\t", lineBreak: String = "\n"): Expansion {
        val reader = Reader(text, indent, indentUnit, lineBreak)
        reader.read(inside = false)
        val last = reader.stops.remove(0)
        val stops = reader.stops.keys.sorted().mapTo(ArrayList()) { reader.stops.getValue(it) }
        // The end is a place to fill in, too, where something stands in it.
        if (last != null && !last.isEmpty()) stops += last
        return Expansion(reader.out.toString(), stops, if (last == null) reader.out.length else last.last + 1)
    }

    private class Reader(val text: String, val indent: String, val indentUnit: String, val lineBreak: String) {
        val out = StringBuilder()
        val stops = HashMap<Int, IntRange>()
        private var i = 0

        // Up to the end, or up to the brace that closes the placeholder this is [inside] of.
        fun read(inside: Boolean) {
            while (i < text.length) {
                val c = text[i]
                when {
                    c == '\\' && i + 1 < text.length && text[i + 1] in "\\$}" -> {
                        out.append(text[i + 1])
                        i += 2
                    }
                    c == '}' && inside -> return
                    c == '$' && place() -> Unit
                    else -> {
                        write(c)
                        i++
                    }
                }
            }
        }

        private fun write(c: Char) {
            when (c) {
                '\n' -> out.append(lineBreak).append(indent)
                '\r' -> Unit
                '\t' -> out.append(indentUnit)
                else -> out.append(c)
            }
        }

        // The place or variable whose `$` is at [i]; false, and nothing read, when it is none.
        private fun place(): Boolean {
            val braced = text.getOrNull(i + 1) == '{'
            var at = if (braced) i + 2 else i + 1
            val nameStart = at
            val isNumber = text.getOrNull(at)?.isDigit() == true
            while (at < text.length && (if (isNumber) text[at].isDigit() else text[at].isLetterOrDigit() || text[at] == '_')) at++
            val name = text.substring(nameStart, at)
            if (name.isEmpty()) return false
            val number = if (isNumber) name.toIntOrNull() ?: return false else -1
            val from = out.length
            if (!braced) {
                i = at
                put(number, from)
                return true
            }
            when (text.getOrNull(at)) {
                '}' -> i = at + 1
                ':' -> {
                    i = at + 1
                    read(inside = true)
                    // Where the brace never closes, all that is left was in it.
                    i++
                }
                '|' -> {
                    val end = text.indexOf("|}", at + 1)
                    if (end < 0) return false
                    var k = at + 1
                    while (k < end && text[k] != ',') {
                        if (text[k] == '\\' && k + 1 < end) k++
                        write(text[k++])
                    }
                    i = end + 2
                }
                // `${NAME/pattern/format/}` changes a variable, which is empty here.
                '/' -> i = (text.indexOf('}', at).takeIf { it >= 0 } ?: return false) + 1
                else -> return false
            }
            put(number, from)
            return true
        }

        private fun put(number: Int, from: Int) {
            if (number < 0) return
            val before = stops[number]
            if (before == null) stops[number] = from until out.length
            // `$1` again: what stood in it the first time.
            else if (out.length == from) out.append(out.substring(before.first, before.last + 1))
        }
    }
}
