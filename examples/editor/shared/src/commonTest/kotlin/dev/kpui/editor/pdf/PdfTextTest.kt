package dev.kpui.editor.pdf

import dev.kpui.Rect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PdfTextTest {
    // As pdftotext prints two paragraphs, and a page without text.
    private val printed = """
        <doc>
          <page width="200.0" height="100.0">
            <flow>
              <block xMin="10.0" yMin="10.0" xMax="90.0" yMax="40.0">
                <line xMin="10.0" yMin="10.0" xMax="90.0" yMax="20.0">
                  <word xMin="10.000000" yMin="10.000000" xMax="40.000000" yMax="20.000000">Das</word>
                  <word xMin="50.000000" yMin="10.000000" xMax="90.000000" yMax="20.000000">Zei-</word>
                </line>
                <line xMin="10.0" yMin="30.0" xMax="90.0" yMax="40.0">
                  <word xMin="10.000000" yMin="30.000000" xMax="50.000000" yMax="40.000000">chen</word>
                  <word xMin="60.000000" yMin="30.000000" xMax="90.000000" yMax="40.000000">&amp;&lt;&#xFB01;</word>
                </line>
              </block>
            </flow>
            <flow>
              <block xMin="110.0" yMin="10.0" xMax="150.0" yMax="20.0">
                <line xMin="110.0" yMin="10.0" xMax="150.0" yMax="20.0">
                  <word xMin="110.000000" yMin="10.000000" xMax="150.000000" yMax="20.000000">oﬃce</word>
                  <word xMin="nan" yMin="10.000000" xMax="150.000000" yMax="20.000000">nowhere</word>
                </line>
              </block>
            </flow>
          </page>
          <page width="200.0" height="100.0">
          </page>
        </doc>
    """.trimIndent().replace("&#xFB01;", "\uFB01")

    private val page = PdfText.pages(printed)[0]

    @Test
    fun theProgramSaysWhereTheWordsStand() {
        val pages = PdfText.pages(printed)
        assertEquals(listOf("Das Zei-\nchen &<fi\n\noffice", ""), pages.map { it.text })
        assertEquals(listOf(Rect(10f, 10f, 80f, 10f), Rect(10f, 30f, 20f, 10f)), page.places(0, 11))
        assertEquals(listOf(Rect(20f, 10f, 10f, 10f)), page.places(1, 2))
        assertTrue(page.places(3, 3).isEmpty())
        assertEquals(0, PdfText.pages("no pages").size)
    }

    @Test
    fun aPlaceLeadsToALetter() {
        assertEquals(0, page.offsetAt(0f, 12f))
        assertEquals(1, page.offsetAt(21f, 12f))
        assertEquals(8, page.offsetAt(95f, 15f), "beside a line it is that line's end")
        assertEquals("Das Zei-\n".length, page.offsetAt(2f, 34f))
        assertEquals(page.text.length, page.offsetAt(190f, 14f))
        assertEquals(-1, PdfText(emptyList()).offsetAt(1f, 1f))
        assertEquals(4..7, page.wordAt(60f, 15f))
        assertNull(page.wordAt(45f, 15f))
    }

    @Test
    fun findingGoesOverTheEndsOfLines() {
        fun found(what: String) = page.find(what).map { page.text.substring(it) }
        assertEquals(listOf("Zei-\nchen"), found("zeichen"))
        assertEquals(listOf("Das Zei"), found(" das  ZEI "))
        assertEquals(listOf("fi\n\noff"), found("fi off"))
        assertEquals(listOf("office"), found("Office"))
        assertEquals(emptyList(), found(" "))
        assertEquals(emptyList(), found("nowhere"))
    }

    @Test
    fun aWordUpThePageIsTakenWhole() {
        val upright = PdfText(listOf(PdfWord("Margin", Rect(5f, 10f, 10f, 60f), startsLine = true)))
        assertEquals(listOf(Rect(5f, 10f, 10f, 60f)), upright.places(1, 3))
        assertEquals(0, upright.offsetAt(6f, 12f))
        assertEquals(6, upright.offsetAt(6f, 65f))
    }
}
