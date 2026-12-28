package dev.kpui.editor.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A text of values in rows, read as a table. */
class TableTextTest {
    private fun rows(table: TableText) = (0 until table.rowCount).map { row -> (0 until table.columnCount).map { table.value(row, it) } }

    private fun read(text: String, name: String = "a.csv") = TableText.read(name, text)

    @Test
    fun valuesAreReadInRowsAndColumns() {
        val table = read("name,city,age\nAnna,Wien,31\nBen,Graz,7\n")
        assertEquals(',', table.delimiter)
        assertEquals(listOf(listOf("name", "city", "age"), listOf("Anna", "Wien", "31"), listOf("Ben", "Graz", "7")), rows(table))
        assertTrue(table.hasHeader)
        assertEquals(2, table.bodyCount)
        assertEquals(listOf("name", "city", "age"), (0 until 3).map { table.title(it) })
        assertEquals(listOf(false, false, true), (0 until 3).map { table.isNumeric(it) })
        assertFalse(table.isCut)
    }

    @Test
    fun aValueInQuotesHoldsCommasQuotesAndLineBreaks() {
        val text = "id,said\n1,\"Hello, \"\"you\"\"\"\n2,\"two\nlines\"\n3,5\" nails\n4,\"a\"b\n"
        val table = read(text)
        assertEquals(listOf("Hello, \"you\"", "two\nlines", "5\" nails", "ab"), (1..4).map { table.value(it, 1) })
        // Where a value is in the text, its quotes included.
        assertEquals("\"two\nlines\"", text.substring(table.start(2, 1), table.end(2, 1)))
        assertEquals(2, table.rowAt(text.indexOf("lines")))
        assertEquals(1, table.columnAt(2, text.indexOf("lines")))
        assertEquals(0, table.columnAt(3, text.indexOf("3,5")))
    }

    @Test
    fun rowsOfDifferentLengthsAndEmptyLines() {
        val table = read("a,b,c\r\n1\r\n\r\n2,3,4,5\r\n,\r\n")
        assertEquals(4, table.columnCount)
        assertEquals(listOf(listOf("a", "b", "c", ""), listOf("1", "", "", ""), listOf("2", "3", "4", "5"), listOf("", "", "", "")), rows(table))
        assertEquals(2, table.cellCount(3))
        // A value the row does not have is at its end.
        assertEquals(table.end(1, 0), table.start(1, 2))
        assertEquals("Column 4", table.title(3))
        // Nothing at all is a table without rows.
        assertEquals(0, read("").rowCount)
        assertEquals(0, read("\n\n").rowCount)
        assertEquals(listOf(listOf("x")), rows(read("x")))
        // A comma at the very end starts one more value.
        assertEquals(listOf(listOf("x", "")), rows(read("x,")))
    }

    @Test
    fun whatPartsTheValuesIsFound() {
        assertEquals(';', read("name;city\nAnna;Wien, Graz\n").delimiter)
        assertEquals('\t', read("name\tcity\nAnna\tWien\n").delimiter)
        assertEquals('|', read("name|city\nAnna|Wien\n").delimiter)
        // A tab in a file that says so, whatever is in it.
        assertEquals('\t', read("a,b\n1,2\n", "a.tsv").delimiter)
        assertEquals(listOf(listOf("a,b"), listOf("1,2")), rows(read("a,b\n1,2\n", "a.tsv")))
        // The one that gives every row as many values, not the one that the first row has more of.
        assertEquals(';', read("a, b, c;d\n1;2\n3;4\n5;6\n").delimiter)
        // The commas inside quotes do not count.
        assertEquals(';', read("\"a,b,c\";d\n\"1,2,3\";2\n").delimiter)
        // One column: commas, as the name says.
        assertEquals(',', read("word\nother\n").delimiter)
        assertTrue(TableText.canRead("Data.CSV") && TableText.canRead("a.tsv") && !TableText.canRead("a.txt"))
    }

    @Test
    fun theFirstRowNamesTheColumnsWhereItIsWords() {
        assertTrue(read("name,age\nAnna,3\n").hasHeader)
        assertTrue(read("\"name\",\"age\"\nAnna,3\n").hasHeader)
        // Numbers are values.
        assertFalse(read("1,2\n3,4\n").hasHeader)
        assertFalse(read("name,\nAnna,3\n").hasHeader)
        // One row alone is not a header over nothing.
        assertFalse(read("name,age\n").hasHeader)
        val without = read("1,2\n3,4\n")
        assertEquals("Column 2", without.title(1))
        assertEquals(0, without.firstBody)
    }

    @Test
    fun numbersAreReadAsTheyAreWritten() {
        fun number(value: String, decimalComma: Boolean = false) = TableText.number(value, decimalComma)
        assertEquals(12.0, number("12"))
        assertEquals(-1.5, number(" -1.5 "))
        assertEquals(1234.5, number("1,234.5"))
        assertEquals(1234567.0, number("1,234,567"))
        assertEquals(1234.5, number("1.234,5", decimalComma = true))
        assertEquals(1.5, number("1,5", decimalComma = true))
        // Three digits behind a comma are thousands where commas part the values, a fraction elsewhere.
        assertEquals(1500.0, number("1,500"))
        assertEquals(1.5, number("1,500", decimalComma = true))
        assertEquals(1.5, number("1,5"))
        assertEquals(1234567.0, number("1.234.567", decimalComma = true))
        assertEquals(0.0015, number("1.5e-3"))
        assertEquals(50.0, number("50%"))
        assertEquals(7.0, number("+7"))
        for (other in listOf("", " ", "-", "abc", "1a", "1.2.3", "2026-12-27", "27.12.2026", "1,23,4", "12,34.5", "1,2345.6", "1.5,000", "e5", "1e", "0x10", "NaN", "Infinity", "1 2", ".5", "1,234,56")) {
            assertTrue(number(other).isNaN(), other)
        }
        assertTrue(number("192.168.0.1", decimalComma = true).isNaN())
    }

    @Test
    fun aColumnOfNumbersIsSortedAsNumbers() {
        val table = read("name;price;note\nb;10,5;\nA;9;x\nc;;y\na;100;X\n")
        assertEquals(listOf(false, true, false), (0 until 3).map { table.isNumeric(it) })
        fun order(column: Int, descending: Boolean = false) = table.sorted(column, descending).map { table.value(it, 0) }
        assertEquals(listOf("A", "b", "a", "c"), order(1))
        // The row without a price stays last.
        assertEquals(listOf("a", "b", "A", "c"), order(1, descending = true))
        // Words without regard to capitals, the capital first of the same word.
        assertEquals(listOf("A", "a", "b", "c"), order(0))
        assertEquals(listOf("c", "b", "a", "A"), order(0, descending = true))
        assertEquals(listOf("a", "A", "c", "b"), order(2))
    }

    @Test
    fun aValueIsWrittenInQuotesWhereItNeedsThem() {
        val table = read("a;b\n1;2\n")
        assertEquals("plain, with a comma", table.written("plain, with a comma"))
        assertEquals("\"a;b\"", table.written("a;b"))
        assertEquals("\"say \"\"hi\"\"\"", table.written("say \"hi\""))
        assertEquals("\"two\nlines\"", table.written("two\nlines"))
        assertEquals("\" spaced\"", table.written(" spaced"))
        assertEquals("", table.written(""))
        // What is written is read back the same.
        for (value in listOf("a;b", "say \"hi\"", "two\nlines", " spaced ", "", "\"", "\"\"", "x\"y", ";")) {
            assertEquals(value, read("a;b\n1;" + table.written(value) + "\n").value(1, 1), value)
        }
    }

    @Test
    fun columnsAreAsWideAsTheirValues() {
        val table = read("id,name\n1,Anna\n2,${"x".repeat(100)}\n3,日本語\n")
        assertEquals(3, table.width(0))
        assertEquals(TableText.WIDEST, table.width(1))
        assertEquals(6, TableText.columnsOf("日本語"))
        assertEquals(2, TableText.columnsOf("😀"))
    }

    @Test
    fun aLongTextIsCut() {
        val table = TableText.read("a.csv", "n,m\n" + (1..100).joinToString("") { "$it,x\n" }, mostRows = 11)
        assertEquals(11, table.rowCount)
        assertTrue(table.isCut)
        assertEquals("10", table.value(10, 0))
        assertFalse(TableText.read("a.csv", "n,m\n1,x\n\n\n", mostRows = 2).isCut)
    }

    @Test
    fun anyTextIsATable() {
        val signs = "ab1,;\t|\"\n\r 😀.-"
        for (seed in 0 until 2_000) {
            val random = Random(seed)
            val text = buildString { repeat(random.nextInt(60)) { append(signs[random.nextInt(signs.length)]) } }
            val table = read(text, if (seed % 5 == 0) "a.tsv" else "a.csv")
            var before = 0
            for (row in 0 until table.rowCount) {
                assertTrue(table.cellCount(row) in 1..table.columnCount, "seed $seed")
                for (column in 0 until table.columnCount) {
                    // The values follow each other in the text, and each is found again from where it is.
                    assertTrue(table.start(row, column) >= before && table.end(row, column) >= table.start(row, column), "seed $seed")
                    before = table.end(row, column)
                    table.value(row, column)
                    if (column < table.cellCount(row)) {
                        assertEquals(row, table.rowAt(table.start(row, column)), "seed $seed")
                        assertEquals(column, table.columnAt(row, table.start(row, column)), "seed $seed")
                    }
                }
            }
            for (column in 0 until table.columnCount) assertEquals(table.bodyCount, table.sorted(column, seed % 2 == 0).toSet().size, "seed $seed")
            // The colours of the text see the same values in a row of one line.
            val tokens = Tokens()
            var state = 0
            for (line in text.split('\n')) state = ValuesTokenizer.of(table.delimiter).tokenize(line.removeSuffix("\r"), state, tokens)
        }
    }

    @Test
    fun eachColumnOfTheTextHasItsColour() {
        fun read(tokenizer: Tokenizer, text: String): List<List<Pair<String, TokenKind>>> {
            val tokens = Tokens()
            var state = 0
            return text.split('\n').map { line ->
                state = tokenizer.tokenize(line, state, tokens)
                (0 until tokens.count).map { line.substring(tokens.start(it), tokens.end(it)) to tokens.kind(it) }
            }
        }
        val comma = Tokenizer.forFile("a.csv", "a,b")
        assertEquals(
            listOf("a" to TokenKind.Identifier, "," to TokenKind.Punctuation, "\"b,c\"" to TokenKind.Keyword, "," to TokenKind.Punctuation, "d e" to TokenKind.String),
            read(comma, "a,\"b,c\",d e").single(),
        )
        // A value in quotes goes on in the next line, in its column's colour.
        val lines = read(comma, "1,\"two\nlines\",3\n4,5")
        assertEquals(listOf("1" to TokenKind.Identifier, "," to TokenKind.Punctuation, "\"two" to TokenKind.Keyword), lines[0])
        assertEquals(listOf("lines\"" to TokenKind.Keyword, "," to TokenKind.Punctuation, "3" to TokenKind.String), lines[1])
        assertEquals("4" to TokenKind.Identifier, lines[2][0])
        // The first row says what parts the values.
        val semicolon = Tokenizer.forFile("a.csv", "name;city, country")
        assertEquals(listOf("a, b" to TokenKind.Identifier, ";" to TokenKind.Punctuation, "c" to TokenKind.Keyword), read(semicolon, "a, b;c").single())
        assertEquals(listOf("a,b" to TokenKind.Identifier, "\t" to TokenKind.Punctuation, "c" to TokenKind.Keyword), read(Tokenizer.forFile("a.tsv", "x"), "a,b\tc").single())
        // The eighth column has the colour of the first.
        assertEquals(TokenKind.Identifier, read(comma, "1,2,3,4,5,6,7,8").single().last().second)
        assertEquals(TokenKind.Property, read(comma, "1,2,3,4,5,6,7,8").single()[12].second)
    }
}
