package dev.kpui.skin

/**
 * JSON as plain Kotlin values: an object is a `Map<String, Any?>` in the order it was written,
 * an array a `List<Any?>`, a number a `Double`. A manifest comes from strangers, so the reader
 * takes nothing JSON does not allow, and no more than [MAX_DEPTH] levels.
 */
internal object SkinJson {
    const val MAX_DEPTH = 32

    /** Reads one value from [text]; throws [IllegalArgumentException] for anything else. */
    fun parse(text: String): Any? {
        val reader = Reader(text)
        val value = reader.value(0)
        reader.space()
        if (!reader.atEnd) reader.fail("nothing more is expected")
        return value
    }

    /** Writes [value] so that a person can go on with it: what fits stands on one line. */
    fun write(value: Any?): String = StringBuilder().also { write(value, "", it) }.append('\n').toString()

    private fun write(value: Any?, indent: String, out: StringBuilder) {
        val line = StringBuilder().also { inline(value, it) }
        val isObject = value is Map<*, *>
        if (value !is Map<*, *> && value !is List<*> || line.length + indent.length <= LINE) {
            out.append(line)
            return
        }
        val inner = "$indent  "
        out.append(if (isObject) '{' else '[')
        var first = true
        fun item(write: () -> Unit) {
            out.append(if (first) "\n" else ",\n").append(inner)
            first = false
            write()
        }
        if (value is Map<*, *>) {
            for ((key, entry) in value) item { quote(key.toString(), out); out.append(": "); write(entry, inner, out) }
        } else {
            for (entry in value as List<*>) item { write(entry, inner, out) }
        }
        out.append('\n').append(indent).append(if (isObject) '}' else ']')
    }

    private fun inline(value: Any?, out: StringBuilder) {
        when (value) {
            null -> out.append("null")
            is String -> quote(value, out)
            is Map<*, *> -> {
                out.append('{')
                value.entries.forEachIndexed { at, (key, item) ->
                    out.append(if (at == 0) " " else ", ")
                    quote(key.toString(), out)
                    out.append(": ")
                    inline(item, out)
                }
                out.append(if (value.isEmpty()) "}" else " }")
            }
            is List<*> -> {
                out.append('[')
                value.forEachIndexed { at, item -> if (at > 0) out.append(", "); inline(item, out) }
                out.append(']')
            }
            is Float, is Double -> {
                val number = (value as Number).toDouble()
                if (number == number.toLong().toDouble()) out.append(number.toLong()) else out.append(value)
            }
            else -> out.append(value)
        }
    }

    private fun quote(text: String, out: StringBuilder) {
        out.append('"')
        for (c in text) when {
            c == '"' || c == '\\' -> out.append('\\').append(c)
            c < ' ' -> out.append("\\u").append(c.code.toString(16).padStart(4, '0'))
            else -> out.append(c)
        }
        out.append('"')
    }

    private const val LINE = 110

    private class Reader(private val text: String) {
        private var at = 0
        val atEnd: Boolean get() = at == text.length

        /** Says where as an editor counts, for a designer to go there. */
        fun fail(expected: String): Nothing {
            val before = text.substring(0, minOf(at, text.length))
            val line = before.count { it == '\n' } + 1
            throw IllegalArgumentException("$expected, in line $line at character ${before.length - before.lastIndexOf('\n')}")
        }

        fun space() {
            while (at < text.length && (text[at] == ' ' || text[at] == '\n' || text[at] == '\r' || text[at] == '\t')) at++
        }

        private fun take(c: Char): Boolean {
            space()
            if (at >= text.length || text[at] != c) return false
            at++
            return true
        }

        fun value(depth: Int): Any? {
            if (depth > MAX_DEPTH) fail("no more than $MAX_DEPTH levels are allowed")
            space()
            if (atEnd) fail("the text ends too early")
            return when (val c = text[at]) {
                '{' -> entries(depth)
                '[' -> items(depth)
                '"' -> string()
                't' -> word("true", true)
                'f' -> word("false", false)
                'n' -> word("null", null)
                else -> if (c == '-' || c in '0'..'9') number() else fail("a value is expected")
            }
        }

        private fun <T> word(word: String, value: T): T {
            if (!text.startsWith(word, at)) fail("a value is expected")
            at += word.length
            return value
        }

        private fun entries(depth: Int): Map<String, Any?> {
            at++
            val out = LinkedHashMap<String, Any?>()
            if (take('}')) return out
            while (true) {
                space()
                if (atEnd || text[at] != '"') fail("a name in quotes is expected")
                val key = string()
                if (key in out) fail("\"$key\" is there twice")
                if (!take(':')) fail("a colon is expected after \"$key\"")
                out[key] = value(depth + 1)
                if (take('}')) return out
                if (!take(',')) fail("a comma or } is expected")
            }
        }

        private fun items(depth: Int): List<Any?> {
            at++
            val out = ArrayList<Any?>()
            if (take(']')) return out
            while (true) {
                out.add(value(depth + 1))
                if (take(']')) return out
                if (!take(',')) fail("a comma or ] is expected")
            }
        }

        private fun string(): String {
            at++
            val out = StringBuilder()
            while (true) {
                if (atEnd) fail("the text ends inside quotes")
                val c = text[at++]
                when {
                    c == '"' -> return out.toString()
                    c < ' ' -> fail("a line ends inside quotes")
                    c != '\\' -> out.append(c)
                    atEnd -> fail("the text ends inside quotes")
                    else -> when (val escaped = text[at++]) {
                        '"', '\\', '/' -> out.append(escaped)
                        'n' -> out.append('\n')
                        't' -> out.append('\t')
                        'r' -> out.append('\r')
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'u' -> {
                            val code = if (at + 4 <= text.length) text.substring(at, at + 4).takeIf { digits -> digits.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } } else null
                            out.append((code ?: fail("four digits are expected after \\u")).toInt(16).toChar())
                            at += 4
                        }
                        else -> fail("\\$escaped means nothing")
                    }
                }
            }
        }

        private fun number(): Double {
            val start = at
            while (at < text.length && (text[at] in '0'..'9' || text[at] in "+-.eE")) at++
            val written = text.substring(start, at)
            return written.takeIf { NUMBER.matches(it) }?.toDoubleOrNull() ?: run { at = start; fail("\"$written\" is no number") }
        }
    }

    private val NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")
}
