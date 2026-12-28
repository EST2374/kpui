package dev.kpui.editor.model

/**
 * A text of values in rows, CSV or TSV, read as a table. A value in quotes may hold the sign
 * that parts values, a line break, and a quote written twice; a value is in quotes only where
 * its first sign is one, as the programs that write such files have it. Rows may be of
 * different lengths: the table is as wide as its longest.
 *
 * The table keeps where each value is in the text and reads it from there when asked, so that
 * a large file costs two numbers a value. Rows are counted from 0 with the [hasHeader] row.
 */
class TableText private constructor(
    private val text: String,
    /** What parts the values of a row: a comma, a semicolon, a tab or a bar. */
    val delimiter: Char,
    // Where each value starts and ends in the text, its quotes included, and for each row which value is its first; one more at the end.
    private val starts: IntArray,
    private val ends: IntArray,
    private val firsts: IntArray,
    /** How many values the longest row has. */
    val columnCount: Int,
    /** Whether the first row names the columns. */
    val hasHeader: Boolean,
    /** Whether the text goes on behind the last row that was read. */
    val isCut: Boolean,
) {
    /** How many rows there are, the one with the columns' names included. */
    val rowCount: Int get() = firsts.size - 1

    /** The first row that is not the header. */
    val firstBody: Int get() = if (hasHeader) 1 else 0

    /** How many rows are under the header. */
    val bodyCount: Int get() = rowCount - firstBody

    // Whether all that is written in a column is a number, and how many characters its longest value of the first rows has.
    private val numeric = BooleanArray(columnCount)
    private val widths = IntArray(columnCount)

    init {
        val counted = minOf(rowCount, SAMPLE)
        val some = BooleanArray(columnCount)
        numeric.fill(true)
        for (row in 0 until counted) {
            for (column in 0 until cellCount(row)) {
                val value = value(row, column)
                widths[column] = maxOf(widths[column], columnsOf(value))
                if (row < firstBody || value.isBlank()) continue
                some[column] = true
                if (numeric[column] && number(value, delimiter != ',').isNaN()) numeric[column] = false
            }
        }
        for (column in 0 until columnCount) {
            if (!some[column]) numeric[column] = false
            if (!hasHeader) widths[column] = maxOf(widths[column], title(column).length)
        }
    }

    /** How many values [row] has. */
    fun cellCount(row: Int): Int = firsts[row + 1] - firsts[row]

    /** Where the value of [row] in [column] starts in the text; the end of the row for one it does not have. */
    fun start(row: Int, column: Int): Int = if (column < cellCount(row)) starts[firsts[row] + column] else ends[firsts[row + 1] - 1]

    /** Where that value ends, its quotes included. */
    fun end(row: Int, column: Int): Int = if (column < cellCount(row)) ends[firsts[row] + column] else ends[firsts[row + 1] - 1]

    /** The value of [row] in [column] without its quotes; empty for one the row does not have. */
    fun value(row: Int, column: Int): String {
        if (column >= cellCount(row)) return ""
        val start = starts[firsts[row] + column]
        val end = ends[firsts[row] + column]
        if (start == end || text[start] != '"') return text.substring(start, end)
        val out = StringBuilder(end - start)
        var i = start + 1
        while (i < end) {
            val c = text[i]
            if (c != '"') {
                out.append(c)
                i++
            } else if (i + 1 < end && text[i + 1] == '"') {
                out.append('"')
                i += 2
            } else {
                // What follows the closing quote belongs to the value as it stands.
                out.append(text, i + 1, end)
                break
            }
        }
        return out.toString()
    }

    /** What the column is called: the header's word, or its number where there is none. */
    fun title(column: Int): String = (if (hasHeader) value(0, column).trim() else "").ifEmpty { "Column ${column + 1}" }

    /** Whether every value of [column] is a number, so that it is sorted as numbers and stands at the right. */
    fun isNumeric(column: Int): Boolean = numeric[column]

    /** How many characters wide the column's values are, of the first rows and at most [WIDEST]. */
    fun width(column: Int): Int = widths[column].coerceIn(NARROWEST, WIDEST)

    /** The row that [offset] of the text is in; the last one behind them all. */
    fun rowAt(offset: Int): Int {
        var low = 0
        var high = rowCount - 1
        while (low < high) {
            val middle = (low + high + 1) ushr 1
            if (starts[firsts[middle]] <= offset) low = middle else high = middle - 1
        }
        return low
    }

    /** The column of [row] that [offset] of the text is in. */
    fun columnAt(row: Int, offset: Int): Int {
        val cells = cellCount(row)
        for (column in cells - 1 downTo 1) if (starts[firsts[row] + column] <= offset) return column
        return 0
    }

    /**
     * The rows under the header in the order of [column]'s values, the largest first with
     * [descending]. Numbers are compared as numbers in a column of them, words without regard
     * to capitals; rows that say the same keep their order, and those without a value are last.
     */
    fun sorted(column: Int, descending: Boolean): IntArray {
        val rows = ArrayList<Int>(bodyCount)
        for (row in firstBody until rowCount) rows.add(row)
        val sign = if (descending) -1 else 1
        if (isNumeric(column)) {
            val keys = DoubleArray(rowCount) { number(value(it, column), delimiter != ',') }
            rows.sortWith { a, b ->
                val x = keys[a]
                val y = keys[b]
                if (x.isNaN() || y.isNaN()) (if (x.isNaN()) 1 else 0) - (if (y.isNaN()) 1 else 0) else sign * x.compareTo(y)
            }
        } else {
            val keys = Array(rowCount) { value(it, column).trim() }
            rows.sortWith { a, b ->
                val x = keys[a]
                val y = keys[b]
                if (x.isEmpty() || y.isEmpty()) (if (x.isEmpty()) 1 else 0) - (if (y.isEmpty()) 1 else 0)
                else sign * x.compareTo(y, ignoreCase = true).let { if (it != 0) it else x.compareTo(y) }
            }
        }
        return rows.toIntArray()
    }

    /** [value] as this text writes it: in quotes where it holds what parts values or rows, a quote, or a space at an end. */
    fun written(value: String): String {
        val plain = value.none { it == delimiter || it == '"' || it == '\n' || it == '\r' } && value.trim().length == value.length
        return if (plain) value else "\"" + value.replace("\"", "\"\"") + "\""
    }

    companion object {
        /** How many rows are read at most; a longer text is [isCut]. */
        const val MOST_ROWS = 500_000

        /** How many characters a column shows at most. */
        const val WIDEST = 40
        private const val NARROWEST = 3

        // How many rows say how wide a column is and whether it holds numbers.
        private const val SAMPLE = 5_000

        // How many rows say what parts the values.
        private const val SNIFFED = 30

        // The rarer a sign is in what people write, the more it says: where two part the rows as well, the earlier one here does.
        private const val DELIMITERS = "\t|;,"

        /** Whether a file of this name is read as a table. */
        fun canRead(name: String): Boolean = when (name.substringAfterLast('.').lowercase()) {
            "csv", "tsv", "tab" -> true
            else -> false
        }

        /**
         * What parts the values of [text], a file called [name]: a tab in a `.tsv`, else what
         * gives the first rows the same number of values, and more than one: a tab, a bar, a
         * semicolon or a comma. Commas where nothing does.
         */
        fun delimiterOf(name: String, text: CharSequence): Char {
            val ending = name.substringAfterLast('.').lowercase()
            if (ending == "tsv" || ending == "tab") return '\t'
            var best = ','
            var bestRows = 0
            var bestValues = 0
            for (candidate in DELIMITERS) {
                // How many values the rows have, and how many rows have as many as the first.
                var values = 0
                var rows = 0
                var read = 0
                var i = 0
                while (i < text.length && read < SNIFFED) {
                    if (text[i] == '\n' || text[i] == '\r') {
                        i++
                        continue
                    }
                    var count = 1
                    while (true) {
                        i = valueEnd(text, i, candidate)
                        if (i < text.length && text[i] == candidate) {
                            count++
                            i++
                        } else {
                            break
                        }
                    }
                    if (read == 0) values = count
                    if (count == values) rows++
                    read++
                }
                if (values > 1 && (rows > bestRows || rows == bestRows && values > bestValues)) {
                    best = candidate
                    bestRows = rows
                    bestValues = values
                }
            }
            return best
        }

        // Where the value that starts at [from] ends: at what parts values, at the end of its line or of the text.
        private fun valueEnd(text: CharSequence, from: Int, delimiter: Char): Int {
            var i = from
            val n = text.length
            if (i < n && text[i] == '"') {
                i++
                while (i < n) {
                    if (text[i] != '"') {
                        i++
                    } else if (i + 1 < n && text[i + 1] == '"') {
                        i += 2
                    } else {
                        i++
                        break
                    }
                }
            }
            while (i < n && text[i] != delimiter && text[i] != '\n' && text[i] != '\r') i++
            return i
        }

        /**
         * Reads [text], a file called [name], with at most [mostRows] rows. Empty lines are no
         * rows. [cut] says that [text] is only the start of the file's.
         */
        fun read(name: String, text: String, mostRows: Int = MOST_ROWS, cut: Boolean = false): TableText {
            val delimiter = delimiterOf(name, text)
            var starts = IntArray(256)
            var ends = IntArray(256)
            var firsts = IntArray(64)
            var cells = 0
            var rows = 0
            var widest = 0
            var i = 0
            val n = text.length
            while (i < n && rows < mostRows) {
                if (text[i] == '\n' || text[i] == '\r') {
                    i++
                    continue
                }
                if (rows + 1 >= firsts.size) firsts = firsts.copyOf(firsts.size * 2)
                firsts[rows++] = cells
                while (true) {
                    val start = i
                    i = valueEnd(text, i, delimiter)
                    if (cells == starts.size) {
                        starts = starts.copyOf(cells * 2)
                        ends = ends.copyOf(cells * 2)
                    }
                    starts[cells] = start
                    ends[cells++] = i
                    if (i < n && text[i] == delimiter) i++ else break
                }
                widest = maxOf(widest, cells - firsts[rows - 1])
            }
            firsts[rows] = cells
            // What is left may be the empty lines at the end.
            while (i < n && (text[i] == '\n' || text[i] == '\r')) i++
            val kept = firsts.copyOf(rows + 1)
            return TableText(text, delimiter, starts, ends, kept, widest, hasHeader(text, delimiter, starts, ends, kept), isCut = cut || i < n)
        }

        // The first row names the columns where each of its values is a word: none empty, none a number, and rows under it.
        private fun hasHeader(text: String, delimiter: Char, starts: IntArray, ends: IntArray, firsts: IntArray): Boolean {
            if (firsts.size < 3) return false
            for (cell in 0 until firsts[1]) {
                val value = text.substring(starts[cell], ends[cell]).trim().trim('"')
                if (value.isBlank() || !number(value, delimiter != ',').isNaN()) return false
            }
            return true
        }

        /**
         * The number that [value] writes, or NaN for anything else. Thousands may be set apart,
         * `1,234.5` or `1.234,5`, a `%` may follow, and with [decimalComma] a single comma is
         * the decimal sign, as files with semicolons have it.
         */
        fun number(value: CharSequence, decimalComma: Boolean): Double {
            var from = 0
            var to = value.length
            while (from < to && value[from] == ' ') from++
            while (to > from && value[to - 1] == ' ') to--
            if (to > from && value[to - 1] == '%') to--
            val first = if (from < to && (value[from] == '-' || value[from] == '+')) from + 1 else from
            if (first >= to || value[first] !in '0'..'9') return Double.NaN
            var dots = 0
            var commas = 0
            var lastDot = -1
            var lastComma = -1
            for (i in first until to) {
                when (value[i]) {
                    in '0'..'9' -> Unit
                    '.' -> {
                        dots++
                        lastDot = i
                    }
                    ',' -> {
                        commas++
                        lastComma = i
                    }
                    // 1.5e-3, as programs write small and large numbers.
                    'e', 'E' -> return if (commas == 0 && dots <= 1 && exponent(value, i + 1, to)) value.subSequence(from, to).toString().toDoubleOrNull() ?: Double.NaN else Double.NaN
                    else -> return Double.NaN
                }
            }
            // Which of the two is the decimal sign: the later one of both, or the only one where it cannot set thousands apart.
            val decimal = when {
                dots > 0 && commas > 0 -> if (lastDot > lastComma) lastDot else lastComma
                commas == 1 -> if (decimalComma || to - lastComma != 4) lastComma else -1
                dots == 1 -> lastDot
                dots > 1 && !decimalComma -> return Double.NaN
                else -> -1
            }
            if (decimal >= 0 && (if (value[decimal] == '.') dots else commas) != 1) return Double.NaN
            val digits = StringBuilder(to - from)
            if (value[from] == '-') digits.append('-')
            var group = -1
            for (i in first until to) {
                val c = value[i]
                if (i == decimal) {
                    if (group >= 0 && group != 3) return Double.NaN
                    digits.append('.')
                    group = -1
                } else if (c == '.' || c == ',') {
                    // Thousands stand in threes, behind at most three digits.
                    if (decimal in 0 until i || (if (group < 0) i - first > 3 else group != 3)) return Double.NaN
                    group = 0
                } else {
                    digits.append(c)
                    if (group >= 0) group++
                }
            }
            if (group >= 0 && group != 3) return Double.NaN
            return digits.toString().toDoubleOrNull() ?: Double.NaN
        }

        // Whether an exponent's digits stand from [from] to [to], behind a sign or none.
        private fun exponent(value: CharSequence, from: Int, to: Int): Boolean {
            val first = if (from < to && (value[from] == '-' || value[from] == '+')) from + 1 else from
            if (first >= to) return false
            for (i in first until to) if (value[i] !in '0'..'9') return false
            return true
        }

        /** How many columns of a text with letters of one width [value] takes; wide signs (Chinese, emoji) count twice, a line break as one. */
        fun columnsOf(value: CharSequence): Int {
            var count = 0
            for (c in value) count += if (c.code >= 0x1100 && (c.code < 0x1160 || c.code in 0x2E80..0xA4CF || c.code in 0xAC00..0xD7A3 || c.code in 0xF900..0xFAFF || c.code in 0xFE30..0xFE4F || c.code in 0xFF00..0xFF60 || c.code in 0xD83C..0xD83E)) 2 else if (c.isLowSurrogate()) 0 else 1
            return count
        }
    }
}

/**
 * Splits a line of values (CSV, TSV) into [Tokens]: each column has a colour of its own, which
 * comes again after seven, so that a value is seen to be of its column without a table. A value
 * in quotes may go on in the next lines.
 */
class ValuesTokenizer private constructor(
    /** What parts the values. */
    val delimiter: Char,
) : Tokenizer {
    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        val n = line.length
        // A line that starts inside quotes says which column they are in.
        var column = if (state == 0) 0 else state - 1
        var quoted = state != 0
        var i = 0
        while (true) {
            val start = i
            if (quoted || i < n && line[i] == '"') {
                if (!quoted) i++
                var closed = false
                while (i < n && !closed) {
                    if (line[i] != '"') {
                        i++
                    } else if (i + 1 < n && line[i + 1] == '"') {
                        i += 2
                    } else {
                        i++
                        closed = true
                    }
                }
                if (!closed) {
                    if (i > start) out.add(start, i, KINDS[column % KINDS.size])
                    return 1 + column % KINDS.size
                }
                quoted = false
            }
            while (i < n && line[i] != delimiter) i++
            if (i > start) out.add(start, i, KINDS[column % KINDS.size])
            if (i >= n) return 0
            out.add(i, i + 1, TokenKind.Punctuation)
            i++
            column++
        }
    }

    override val isIndentedByBrackets: Boolean get() = false

    override val completes: Boolean get() = false

    companion object {
        private val KINDS = arrayOf(TokenKind.Identifier, TokenKind.Keyword, TokenKind.String, TokenKind.Type, TokenKind.Function, TokenKind.Number, TokenKind.Property)

        /** For values parted by commas, the usual. */
        val Comma = ValuesTokenizer(',')

        /** For values parted by tabs. */
        val Tab = ValuesTokenizer('\t')
        private val Semicolon = ValuesTokenizer(';')
        private val Bar = ValuesTokenizer('|')

        /** The one for values parted by [delimiter]. */
        fun of(delimiter: Char): ValuesTokenizer = when (delimiter) {
            ';' -> Semicolon
            '\t' -> Tab
            '|' -> Bar
            else -> Comma
        }
    }
}
