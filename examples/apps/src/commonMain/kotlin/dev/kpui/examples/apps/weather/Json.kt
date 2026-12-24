package dev.kpui.examples.apps.weather

/**
 * Reads JSON into plain Kotlin values, and writes them: an object is a `Map<String, Any?>`, an array a
 * `List<Any?>`, a number a `Double`, and so on. The weather service's answers are a few
 * kilobytes of plain JSON, so a hundred lines do where a serialization library would be a new
 * dependency (FEEDBACK.md: the editor has the same reader, in a module the apps cannot use).
 */
internal object Json {
    /** Reads one JSON value from [text]; throws [IllegalArgumentException] for anything else. */
    fun parse(text: String): Any? {
        val reader = Reader(text)
        val value = reader.value()
        reader.space()
        require(reader.i == text.length) { "Unexpected text at ${reader.i}" }
        return value
    }

    /**
     * Writes [value] as JSON: a `Map` as an object, a `List` as an array, a `String`, a
     * `Boolean`, a number or `null` as themselves. What [parse] reads from it is the same value
     * again, with every number a `Double`. A number JSON has no word for (not finite) is `null`.
     */
    fun write(value: Any?): String = StringBuilder().also { write(value, it) }.toString()

    private fun write(value: Any?, out: StringBuilder) {
        when (value) {
            null -> out.append("null")
            is String -> quote(value, out)
            is Boolean -> out.append(value)
            is Double -> if (value.isFinite()) out.append(value) else out.append("null")
            is Float -> if (value.isFinite()) out.append(value) else out.append("null")
            is Number -> out.append(value)
            is Map<*, *> -> {
                out.append('{')
                var first = true
                for ((key, item) in value) {
                    if (!first) out.append(',')
                    first = false
                    quote(key.toString(), out)
                    out.append(':')
                    write(item, out)
                }
                out.append('}')
            }
            is Iterable<*> -> {
                out.append('[')
                var first = true
                for (item in value) {
                    if (!first) out.append(',')
                    first = false
                    write(item, out)
                }
                out.append(']')
            }
            else -> throw IllegalArgumentException("Not a JSON value: ${value::class}")
        }
    }

    private fun quote(text: String, out: StringBuilder) {
        out.append('"')
        for (c in text) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == '\t' -> out.append("\\t")
                c < ' ' -> out.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                else -> out.append(c)
            }
        }
        out.append('"')
    }

    private class Reader(val s: String) {
        var i = 0

        // How deep arrays and objects are nested where the reader is.
        private var depth = 0

        fun space() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        // The character the reader is at. Text that was cut short ends in the middle of a value:
        // that is text that is not JSON, as any other, and not an index past its end.
        private fun peek(): Char {
            require(i < s.length) { "Unexpected end" }
            return s[i]
        }

        private fun next(): Char = peek().also { i++ }

        fun value(): Any? {
            space()
            return when (val c = peek()) {
                '{' -> nested { obj() }
                '[' -> nested { array() }
                '"' -> string()
                't' -> word("true", true)
                'f' -> word("false", false)
                'n' -> word("null", null)
                else -> if (c == '-' || c.isDigit()) number() else throw IllegalArgumentException("Unexpected '$c' at $i")
            }
        }

        // Each level is a call inside a call: text of nothing but brackets would use up the stack.
        private inline fun <T> nested(read: () -> T): T {
            require(depth < MAX_DEPTH) { "Nested deeper than $MAX_DEPTH at $i" }
            depth++
            return read().also { depth-- }
        }

        private fun word(w: String, v: Any?): Any? {
            require(s.startsWith(w, i)) { "Expected $w at $i" }
            i += w.length
            return v
        }

        private fun number(): Double {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            return s.substring(start, i).toDouble()
        }

        private fun string(): String {
            i++ // the opening quote
            val out = StringBuilder()
            while (true) {
                require(i < s.length) { "Unterminated string" }
                val c = s[i++]
                when (c) {
                    '"' -> return out.toString()
                    '\\' -> {
                        when (val e = next()) {
                            'n' -> out.append('\n')
                            't' -> out.append('\t')
                            'r' -> out.append('\r')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'u' -> {
                                require(i + 4 <= s.length) { "Unterminated string" }
                                out.append(s.substring(i, i + 4).toInt(16).toChar())
                                i += 4
                            }
                            else -> out.append(e)
                        }
                    }
                    else -> out.append(c)
                }
            }
        }

        private fun array(): List<Any?> {
            i++
            val out = ArrayList<Any?>()
            space()
            if (peek() == ']') { i++; return out }
            while (true) {
                out.add(value())
                space()
                when (next()) {
                    ',' -> continue
                    ']' -> return out
                    else -> throw IllegalArgumentException("Expected , or ] at ${i - 1}")
                }
            }
        }

        private fun obj(): Map<String, Any?> {
            i++
            val out = LinkedHashMap<String, Any?>()
            space()
            if (peek() == '}') { i++; return out }
            while (true) {
                space()
                require(peek() == '"') { "Expected a key at $i" }
                val key = string()
                space()
                require(next() == ':') { "Expected : at ${i - 1}" }
                out[key] = value()
                space()
                when (next()) {
                    ',' -> continue
                    '}' -> return out
                    else -> throw IllegalArgumentException("Expected , or } at ${i - 1}")
                }
            }
        }
    }

    // More levels than any answer the apps read has, and few enough for the smallest stack.
    private const val MAX_DEPTH = 200
}
