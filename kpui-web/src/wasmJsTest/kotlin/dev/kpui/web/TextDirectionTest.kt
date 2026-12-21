package dev.kpui.web

import dev.kpui.Caret
import dev.kpui.ShapedTextLayout
import dev.kpui.TextDirection
import dev.kpui.TextStyle
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * A paragraph that runs right to left with the browser's shaper: [WebShaper] has to ask bidi-js
 * for the levels of such a paragraph, in Latin text too. Lines and carets are common code, held
 * by kpui-core's tests; this holds the part that is the browser's.
 */
class TextDirectionTest {
    private fun assertClose(expected: Float, actual: Float, what: String) =
        assertTrue(abs(expected - actual) < 0.01f, "$what: expected $expected, was $actual")

    @Test
    fun aParagraphFromTheRightHasItsOwnLevels() = runTest(timeout = 5.minutes) {
        val system = WebTextSystem(machineFonts())
        val rtl = TextStyle(direction = TextDirection.Rtl)
        fun layout(text: String, style: TextStyle) = system.layout(text, style, 300f) as ShapedTextLayout

        // Latin: the words stay in their order and end at the right edge, the full stop after
        // them is at their left, where the paragraph goes on.
        val text = "Hello world."
        val latin = layout(text, rtl)
        assertTrue(latin.lines.single().isRtl)
        val plain = layout(text, TextStyle())
        assertFalse(plain.lines.single().isRtl)
        assertClose(0f, plain.caretX(Caret(0)), "where the plain text starts")
        val width = plain.caretX(Caret(text.length, upstream = true))
        assertClose(300f, latin.caretX(Caret(text.length - 1, upstream = true)), "the end of 'world'")
        assertClose(300f - width, latin.caretX(Caret(text.length)), "the paragraph's end")
        val stop = latin.caretX(Caret(0)) - latin.caretX(Caret(text.length))
        assertTrue(stop > 1f && stop < width / 4f, "the full stop takes $stop left of the words")

        // Hebrew: the paragraph starts at the right edge and ends at its left end.
        val hebrew = layout("שלום עולם.", rtl)
        assertClose(300f, hebrew.caretX(Caret(0)), "where the Hebrew starts")
        assertTrue(hebrew.caretX(Caret(10)) < hebrew.caretX(Caret(9)), "the full stop is the leftmost")
        assertTrue(hebrew.caretX(Caret(10)) > 150f)

        // By its first letter, paragraph for paragraph.
        val auto = layout("שלום, world.\nHello, עולם.", TextStyle(direction = TextDirection.Auto))
        assertEquals(listOf(true, false), auto.lines.map { it.isRtl })
    }
}
