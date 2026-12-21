package dev.kpui.backend

/**
 * JSON as plain Kotlin values, both ways: an object is a `Map<String, Any?>` (in the order of
 * its keys), an array a `List<Any?>`, a whole number a `Long`, any other number a `Double`, and
 * `true`, `false`, `null` and strings as themselves. The server's answers and the sync state are
 * small, plain JSON, so two hundred lines do where a serialization library would be a new
 * dependency (the weather app and the editor each have such a reader of their own).
 */
object Json {
    /** Reads one JSON value from [text]; throws [IllegalArgumentException] for anything else. */
    fun parse(text: String): Any? {
        val reader = Reader(text)
        val value = reader.value()
        reader.space()
        require(reader.i == text.length) { "Unexpected text at ${reader.i}" }
        return value
    }

    /** Reads a JSON object from [text]. */
    @Suppress("UNCHECKED_CAST")
    fun parseObject(text: String): Map<String, Any?> =
        parse(text) as? Map<String, Any?> ?: throw IllegalArgumentException("Not a JSON object")

    /** Writes [value] as compact JSON. Numbers other than [Long], [Int] and [Double] are written by `toString`. */
    fun write(value: Any?): String = StringBuilder().also { write(value, it) }.toString()

    private fun write(value: Any?, out: StringBuilder) {
        when (value) {
            null -> out.append("null")
            is String -> string(value, out)
            is Boolean -> out.append(value)
            is Double -> if (value == Math.floor(value) && !value.isInfinite() && Math.abs(value) < 1e15) out.append(value.toLong()) else out.append(value)
            is Number -> out.append(value.toString())
            is Map<*, *> -> {
                out.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) out.append(',')
                    first = false
                    string(k.toString(), out)
                    out.append(':')
                    write(v, out)
                }
                out.append('}')
            }
            is Iterable<*> -> {
                out.append('[')
                var first = true
                for (v in value) {
                    if (!first) out.append(',')
                    first = false
                    write(v, out)
                }
                out.append(']')
            }
            else -> string(value.toString(), out)
        }
    }

    private fun string(s: String, out: StringBuilder) {
        out.append('"')
        for (c in s) {
            when (c) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                else -> if (c < ' ') out.append("\\u").append(c.code.toString(16).padStart(4, '0')) else out.append(c)
            }
        }
        out.append('"')
    }

    private class Reader(val s: String) {
        var i = 0

        fun space() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        fun value(): Any? {
            space()
            require(i < s.length) { "Unexpected end" }
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> array()
                '"' -> string()
                't' -> word("true", true)
                'f' -> word("false", false)
                'n' -> word("null", null)
                else -> if (c == '-' || c.isDigit()) number() else throw IllegalArgumentException("Unexpected '$c' at $i")
            }
        }

        private fun word(w: String, v: Any?): Any? {
            require(s.startsWith(w, i)) { "Expected $w at $i" }
            i += w.length
            return v
        }

        // A revision is an int64: whole numbers stay exact as Long.
        private fun number(): Any {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            val text = s.substring(start, i)
            return if (text.any { it == '.' || it == 'e' || it == 'E' }) text.toDouble() else text.toLongOrNull() ?: text.toDouble()
        }

        private fun string(): String {
            i++ // the opening quote
            val out = StringBuilder()
            while (true) {
                require(i < s.length) { "Unterminated string" }
                when (val c = s[i++]) {
                    '"' -> return out.toString()
                    '\\' -> {
                        require(i < s.length) { "Unterminated string" }
                        when (val e = s[i++]) {
                            'n' -> out.append('\n')
                            't' -> out.append('\t')
                            'r' -> out.append('\r')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'u' -> {
                                require(i + 4 <= s.length) { "Short \\u escape at $i" }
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
            require(i < s.length) { "Unterminated array" }
            if (s[i] == ']') { i++; return out }
            while (true) {
                out.add(value())
                space()
                require(i < s.length) { "Unterminated array" }
                when (s[i++]) {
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
            require(i < s.length) { "Unterminated object" }
            if (s[i] == '}') { i++; return out }
            while (true) {
                space()
                require(i < s.length && s[i] == '"') { "Expected a key at $i" }
                val key = string()
                space()
                require(i < s.length && s[i] == ':') { "Expected : at $i" }
                i++
                out[key] = value()
                space()
                require(i < s.length) { "Unterminated object" }
                when (s[i++]) {
                    ',' -> continue
                    '}' -> return out
                    else -> throw IllegalArgumentException("Expected , or } at ${i - 1}")
                }
            }
        }
    }
}

/** The JSON object under [key], or `null`. */
@Suppress("UNCHECKED_CAST")
internal fun Map<String, Any?>.obj(key: String): Map<String, Any?>? = this[key] as? Map<String, Any?>

/** The JSON array under [key], or an empty list. */
internal fun Map<String, Any?>.list(key: String): List<Any?> = this[key] as? List<Any?> ?: emptyList()

/** The string under [key], or `null`. */
internal fun Map<String, Any?>.str(key: String): String? = this[key] as? String

/** The string under [key]; throws when the answer has none, which the contract says it must. */
internal fun Map<String, Any?>.need(key: String): String =
    this[key] as? String ?: throw IllegalArgumentException("The server's answer has no \"$key\"")

/** The whole number under [key], or `null`. */
internal fun Map<String, Any?>.long(key: String): Long? = when (val v = this[key]) {
    is Long -> v
    is Int -> v.toLong()
    is Double -> v.toLong()
    else -> null
}
