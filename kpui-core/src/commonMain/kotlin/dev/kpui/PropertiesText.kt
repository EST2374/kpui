package dev.kpui

/**
 * The text of a Java properties file, read and written as `java.util.Properties` does, for hosts
 * without Java: a native program keeps its settings in the file the same program on the JVM
 * keeps them in (`FileSettingsHost` in `dev.kpui.desktop` and in `dev.kpui.native`), and either
 * reads what the other wrote. `DesktopStorageTest` holds both directions against Java's own
 * class.
 *
 * A file is ISO 8859-1 by Java's rule, so the text here has one character per byte; [encode]
 * writes ASCII only, with `\uXXXX` for the rest, as Java's `store` to a stream does.
 */
@InternalKpuiApi
object PropertiesText {
    /** The keys and values of [text]; a later line for a key replaces an earlier one. */
    fun decode(text: String): Map<String, String> {
        val values = LinkedHashMap<String, String>()
        val line = StringBuilder()
        var at = 0
        while (at < text.length) {
            // A line starts after its blanks; an empty one and a comment are skipped.
            while (at < text.length && isBlank(text[at])) at++
            if (at == text.length) break
            if (isLineEnd(text[at])) { at++; continue }
            if (text[at] == '#' || text[at] == '!') {
                while (at < text.length && !isLineEnd(text[at])) at++
                continue
            }
            // A line that ends in a backslash of its own goes on in the next, after its blanks.
            line.clear()
            var escaped = false
            while (at < text.length) {
                val char = text[at++]
                if (!isLineEnd(char)) {
                    line.append(char)
                    escaped = char == '\\' && !escaped
                    continue
                }
                if (!escaped) break
                line.setLength(line.length - 1)
                escaped = false
                if (char == '\r' && at < text.length && text[at] == '\n') at++
                while (at < text.length && isBlank(text[at])) at++
            }
            if (escaped) line.setLength(line.length - 1)
            entry(line, values)
        }
        return values
    }

    // The key ends at the first '=', ':' or blank that no backslash stands before; blanks around
    // that sign belong to neither side.
    private fun entry(line: CharSequence, into: MutableMap<String, String>) {
        var keyEnd = 0
        var valueStart = line.length
        var separated = false
        var escaped = false
        while (keyEnd < line.length) {
            val char = line[keyEnd]
            if (!escaped && (char == '=' || char == ':')) {
                valueStart = keyEnd + 1
                separated = true
                break
            }
            if (!escaped && isBlank(char)) {
                valueStart = keyEnd + 1
                break
            }
            escaped = char == '\\' && !escaped
            keyEnd++
        }
        while (valueStart < line.length) {
            val char = line[valueStart]
            if (!isBlank(char)) {
                if (!separated && (char == '=' || char == ':')) separated = true else break
            }
            valueStart++
        }
        into[unescape(line, 0, keyEnd)] = unescape(line, valueStart, line.length)
    }

    private fun unescape(line: CharSequence, from: Int, to: Int): String {
        val out = StringBuilder(to - from)
        var at = from
        while (at < to) {
            val char = line[at++]
            if (char != '\\' || at == to) {
                out.append(char)
                continue
            }
            when (val next = line[at++]) {
                't' -> out.append('\t')
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                'f' -> out.append('\u000c')
                'u' -> {
                    // Java refuses a file with a malformed \uXXXX; so does this, and the host
                    // counts such a file as empty.
                    require(at + 4 <= to) { "Malformed \\uXXXX in a properties file" }
                    var code = 0
                    repeat(4) {
                        val digit = line[at++].digitToIntOrNull(16)
                        require(digit != null) { "Malformed \\uXXXX in a properties file" }
                        code = code * 16 + digit
                    }
                    out.append(code.toChar())
                }
                else -> out.append(next)
            }
        }
        return out.toString()
    }

    /** [values] as the text of a file, a line each, sorted by key so that a file changes only where a value did. */
    fun encode(values: Map<String, String>): String {
        val out = StringBuilder()
        for (key in values.keys.sorted()) {
            escape(key, isKey = true, out)
            out.append('=')
            escape(values.getValue(key), isKey = false, out)
            out.append('\n')
        }
        return out.toString()
    }

    private fun escape(text: String, isKey: Boolean, out: StringBuilder) {
        text.forEachIndexed { index, char ->
            when (char) {
                '\\' -> out.append("\\\\")
                // A value keeps its blanks but for the first, which a reader would drop.
                ' ' -> out.append(if (isKey || index == 0) "\\ " else " ")
                '\t' -> out.append("\\t")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\u000c' -> out.append("\\f")
                '=', ':', '#', '!' -> out.append('\\').append(char)
                else -> if (char.code < 0x20 || char.code > 0x7e) {
                    out.append("\\u").append(char.code.toString(16).uppercase().padStart(4, '0'))
                } else {
                    out.append(char)
                }
            }
        }
    }

    private fun isBlank(char: Char) = char == ' ' || char == '\t' || char == '\u000c'

    private fun isLineEnd(char: Char) = char == '\n' || char == '\r'
}
