package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** The properties format without Java; `DesktopStorageTest` holds it against Java's own class. */
@OptIn(InternalKpuiApi::class)
class PropertiesTextTest {
    private val awkward = mapOf(
        "plain" to "value",
        "a key: with = signs" to " leading and trailing ",
        "lines" to "one\ntwo\r\nthree\ttab\u000c",
        "umlaut" to "Größe ü 東京 \uD83D\uDE00",
        "#not a comment" to "!nor this",
        "back\\slash" to "c:\\path\\",
        "" to "empty key",
        "empty" to "",
    )

    @Test
    fun whatIsWrittenIsReadAgain() {
        assertEquals(awkward, PropertiesText.decode(PropertiesText.encode(awkward)))
        assertEquals(emptyMap(), PropertiesText.decode(PropertiesText.encode(emptyMap())))
    }

    @Test
    fun aFileIsWrittenAsJavaWritesIt() {
        // Java 21's Properties.store of the same values, without its first line, the date.
        val javas = "=empty key\n" +
            "\\#not\\ a\\ comment=\\!nor this\n" +
            "a\\ key\\:\\ with\\ \\=\\ signs=\\ leading and trailing \n" +
            "back\\\\slash=c\\:\\\\path\\\\\n" +
            "empty=\n" +
            "lines=one\\ntwo\\r\\nthree\\ttab\\f\n" +
            "plain=value\n" +
            "umlaut=Gr\\u00F6\\u00DFe \\u00FC \\u6771\\u4EAC \\uD83D\\uDE00\n"
        assertEquals(javas, PropertiesText.encode(awkward))
        assertEquals(awkward, PropertiesText.decode("#Sun Dec 27 16:24:40 UTC 2026\n$javas"))
    }

    @Test
    fun aFileWrittenByHandIsRead() {
        val text = "# a comment\r\n" +
            "! another\n" +
            "\n" +
            "   indented = spaced out  \n" +
            "colon:value\n" +
            "blank value\n" +
            "alone\n" +
            "long = first \\\n" +
            "       second\\\n" +
            "\tthird\n" +
            "odd\\\\\\\n" +
            "  key = ends in two backslashes\n" +
            "twice = first\n" +
            "twice = last\r" +
            "tab\tseparates\n" +
            "escaped\\ space = \\x \\u0041"
        assertEquals(
            mapOf(
                "indented" to "spaced out  ",
                "colon" to "value",
                "blank" to "value",
                "alone" to "",
                "long" to "first secondthird",
                "odd\\key" to "ends in two backslashes",
                "twice" to "last",
                "tab" to "separates",
                "escaped space" to "x A",
            ),
            PropertiesText.decode(text),
        )
    }

    @Test
    fun aBrokenEscapeIsRefused() {
        assertFailsWith<IllegalArgumentException> { PropertiesText.decode("key=\\u12") }
        assertFailsWith<IllegalArgumentException> { PropertiesText.decode("key=\\u12xz") }
    }
}
