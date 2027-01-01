package dev.kpui.shell

/**
 * Reads the JSON that hyprctl and busctl answer with into maps, lists, strings, numbers
 * (`Double`), booleans and nulls; null for text that is no JSON. Small enough to spare the
 * example a library.
 */
fun parseJson(text: String): Any? = try {
    JsonReader(text).run { value().also { end() } }
} catch (_: IllegalArgumentException) {
    null
}

/** The value under [path], through maps by key and lists by index; null where there is none. */
fun Any?.at(vararg path: Any): Any? = path.fold(this) { value, key ->
    when {
        value is Map<*, *> -> value[key]
        value is List<*> && key is Int -> value.getOrNull(key)
        else -> null
    }
}

private class JsonReader(private val text: String) {
    private var i = 0
    // A value in a value takes a call in a call, and a native program that runs out of stack ends without a word.
    private var depth = 0

    private fun fail(): Nothing = throw IllegalArgumentException("no JSON at $i")
    private fun peek(): Char = if (i < text.length) text[i] else fail()
    private fun skip() { while (i < text.length && text[i].isWhitespace()) i++ }
    private fun take(char: Char) { if (peek() != char) fail(); i++ }

    fun end() { skip(); if (i != text.length) fail() }

    fun value(): Any? {
        skip()
        return when (peek()) {
            '{' -> LinkedHashMap<String, Any?>().also { map ->
                inside { items('}') { val key = string(); skip(); take(':'); map[key] = value() } }
            }
            '[' -> ArrayList<Any?>().also { list -> inside { items(']') { list.add(value()) } } }
            '"' -> string()
            't' -> word("true", true)
            'f' -> word("false", false)
            'n' -> word("null", null)
            else -> number()
        }
    }

    private inline fun inside(read: () -> Unit) {
        if (++depth > DEEPEST) fail()
        read()
        depth--
    }

    private inline fun items(close: Char, item: () -> Unit) {
        i++
        skip()
        if (peek() == close) { i++; return }
        while (true) {
            skip()
            item()
            skip()
            if (peek() == close) { i++; return }
            take(',')
        }
    }

    private fun word(word: String, value: Any?): Any? {
        if (!text.startsWith(word, i)) fail()
        i += word.length
        return value
    }

    private fun number(): Double {
        val start = i
        while (i < text.length && (text[i].isLetterOrDigit() || text[i] in "+-.")) i++
        return text.substring(start, i).toDoubleOrNull() ?: fail()
    }

    private fun string(): String {
        take('"')
        val out = StringBuilder()
        while (true) {
            val char = peek()
            i++
            if (char == '"') return out.toString()
            if (char != '\\') { out.append(char); continue }
            val escaped = peek()
            i++
            when (escaped) {
                'n' -> out.append('\n')
                't' -> out.append('\t')
                'r' -> out.append('\r')
                'b' -> out.append('\b')
                'f' -> out.append('\u000C')
                'u' -> {
                    if (i + 4 > text.length) fail()
                    out.append((text.substring(i, i + 4).toIntOrNull(16) ?: fail()).toChar())
                    i += 4
                }
                else -> out.append(escaped)
            }
        }
    }
}

/** What hyprctl, pactl and the weather's service answer is a handful of levels deep. */
private const val DEEPEST = 64
