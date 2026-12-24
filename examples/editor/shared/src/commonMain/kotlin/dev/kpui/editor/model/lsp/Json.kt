package dev.kpui.editor.model.lsp

/**
 * The JSON that the language server protocol needs, without a library: values are plain Kotlin
 * objects. An object is a `Map<String, Any?>`, an array a `List<Any?>`, a string a `String`, a
 * number a `Long` when it has no fraction or exponent and a `Double` otherwise, `true` and
 * `false` a `Boolean`, and `null` is `null`.
 *
 * The protocol's messages are small and few (a message per keystroke at most), and its subset
 * of JSON is plain, so a reader of two hundred lines does where a serialization library and its
 * compiler plugin would have been a new dependency for the editor and for every platform it
 * runs on.
 */
object Json {
    /** Reads one JSON value from [text]; throws [IllegalArgumentException] for anything else. */
    fun parse(text: String): Any? {
        val reader = Reader(text)
        reader.skipSpace()
        val value = reader.value()
        reader.skipSpace()
        require(reader.atEnd) { "Unexpected '${text[reader.index]}' at ${reader.index} after the value" }
        return value
    }

    /** Writes [value] (built from the types above; any other [Number] too) as compact JSON. */
    fun write(value: Any?): String = StringBuilder().also { write(value, it) }.toString()

    /** Appends [value] as compact JSON to [out]. */
    fun write(value: Any?, out: StringBuilder) {
        when (value) {
            null -> out.append("null")
            is String -> writeString(value, out)
            is Boolean -> out.append(value)
            is Int, is Long, is Short, is Byte -> out.append(value.toString())
            is Double -> writeDouble(value, out)
            is Float -> writeDouble(value.toDouble(), out)
            is Map<*, *> -> {
                out.append('{')
                var first = true
                for ((key, item) in value) {
                    if (!first) out.append(',')
                    first = false
                    writeString(key.toString(), out)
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
            is Array<*> -> write(value.asList(), out)
            is IntArray -> write(value.asList(), out)
            else -> throw IllegalArgumentException("Not a JSON value: ${value::class.simpleName}")
        }
    }

    private fun writeDouble(value: Double, out: StringBuilder) {
        require(value.isFinite()) { "JSON has no $value" }
        out.append(value.toString())
    }

    private fun writeString(value: String, out: StringBuilder) {
        out.append('"')
        for (c in value) {
            when (c) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                else -> if (c < ' ') {
                    out.append("\\u")
                    val hex = c.code.toString(16)
                    repeat(4 - hex.length) { out.append('0') }
                    out.append(hex)
                } else {
                    out.append(c)
                }
            }
        }
        out.append('"')
    }

    private class Reader(val text: String) {
        var index = 0
        val atEnd: Boolean get() = index >= text.length

        fun skipSpace() {
            while (index < text.length) {
                val c = text[index]
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t') index++ else break
            }
        }

        // How many objects and arrays are open around the value being read.
        private var depth = 0

        fun value(): Any? {
            require(index < text.length) { "JSON ends where a value should be" }
            return when (val c = text[index]) {
                '{' -> nested { obj() }
                '[' -> nested { array() }
                '"' -> string()
                't' -> word("true", true)
                'f' -> word("false", false)
                'n' -> word("null", null)
                else -> if (c == '-' || c in '0'..'9') number() else throw IllegalArgumentException("Unexpected '$c' at $index")
            }
        }

        // Each level is a call inside a call: brackets that only open would use up the stack,
        // which is an error no caller of [Json.parse] expects, where this is one they do.
        private inline fun <T> nested(read: () -> T): T {
            require(depth < MAX_DEPTH) { "Nested more than $MAX_DEPTH deep at $index" }
            depth++
            return read().also { depth-- }
        }

        private fun word(word: String, value: Any?): Any? {
            require(text.startsWith(word, index)) { "Expected $word at $index" }
            index += word.length
            return value
        }

        private fun obj(): Map<String, Any?> {
            index++
            val map = LinkedHashMap<String, Any?>()
            skipSpace()
            if (peek() == '}') {
                index++
                return map
            }
            while (true) {
                skipSpace()
                require(peek() == '"') { "Expected a key at $index" }
                val key = string()
                skipSpace()
                expect(':')
                skipSpace()
                map[key] = value()
                skipSpace()
                when (peek()) {
                    ',' -> index++
                    '}' -> {
                        index++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at $index")
                }
            }
        }

        private fun array(): List<Any?> {
            index++
            val list = ArrayList<Any?>()
            skipSpace()
            if (peek() == ']') {
                index++
                return list
            }
            while (true) {
                skipSpace()
                list.add(value())
                skipSpace()
                when (peek()) {
                    ',' -> index++
                    ']' -> {
                        index++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at $index")
                }
            }
        }

        private fun string(): String {
            index++
            val out = StringBuilder()
            while (true) {
                require(index < text.length) { "A string is not closed" }
                when (val c = text[index++]) {
                    '"' -> return out.toString()
                    '\\' -> {
                        require(index < text.length) { "A string ends in an escape" }
                        when (val e = text[index++]) {
                            '"', '\\', '/' -> out.append(e)
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'u' -> {
                                require(index + 4 <= text.length) { "A \\u escape is cut off" }
                                out.append(text.substring(index, index + 4).toInt(16).toChar())
                                index += 4
                            }
                            else -> throw IllegalArgumentException("Unknown escape \\$e at ${index - 1}")
                        }
                    }
                    else -> out.append(c)
                }
            }
        }

        private fun number(): Any {
            val start = index
            if (peek() == '-') index++
            var fraction = false
            while (index < text.length) {
                val c = text[index]
                if (c in '0'..'9') {
                    index++
                } else if (c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') {
                    fraction = true
                    index++
                } else {
                    break
                }
            }
            val digits = text.substring(start, index)
            return if (fraction) digits.toDouble() else digits.toLongOrNull() ?: digits.toDouble()
        }

        private fun peek(): Char = if (index < text.length) text[index] else '\u0000'

        private fun expect(c: Char) {
            require(peek() == c) { "Expected '$c' at $index" }
            index++
        }
    }

    /** Deeper than any message nests: a language server's deepest answers follow the nesting of the code. */
    private const val MAX_DEPTH = 500
}

// Reading the values of a parsed message. The protocol is loose (a field may be missing, a
// number may come as a whole or a fraction), so each of these gives null rather than throwing.

/** [this] as a JSON object, or `null`. */
@Suppress("UNCHECKED_CAST")
internal fun Any?.asObject(): Map<String, Any?>? = this as? Map<String, Any?>

/** [this] as a JSON array, or `null`. */
internal fun Any?.asList(): List<Any?>? = this as? List<Any?>

/** The member [key] of [this] object, or `null`. */
internal operator fun Any?.get(key: String): Any? = asObject()?.get(key)

/** [this] as a whole number, or `null`. */
internal fun Any?.asInt(): Int? = (this as? Number)?.toInt()

/** [this] as a string, or `null`. */
internal fun Any?.asString(): String? = this as? String

/** [this] as a boolean, or `null`. */
internal fun Any?.asBoolean(): Boolean? = this as? Boolean
