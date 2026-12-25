package dev.kpui.editor.pdf

import dev.kpui.Rect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class PdfsTest {
    private val info = """
        Title:           A report
        Pages:           3
        Page    1 size:  595.276 x 841.89 pts (A4)
        Page    1 rot:   0
        Page    2 size:  595.276 x 841.89 pts (A4)
        Page    2 rot:   90
        Page    3 size:  0 x 100 pts
        Page    3 rot:   180
        File size:       10070 bytes
    """.trimIndent()

    private class Started(val program: String, val arguments: List<String>)

    private fun poppler(started: ArrayList<Started>, answer: (program: String) -> Printed?) =
        PopplerPdfs { program, arguments, _, _ ->
            started += Started(program, arguments)
            answer(program)
        }

    @Test
    fun aNameTells() {
        assertTrue(Pdfs.canRead("docs/Report.PDF"))
        assertFalse(Pdfs.canRead("pdf"))
        assertFalse(Pdfs.canRead("report.pdf.txt"))
    }

    @Test
    fun theProgramSaysHowLargeThePagesAre() = runTest {
        val started = ArrayList<Started>()
        val document = poppler(started) { program -> if (program == "pdfinfo") Printed(true, info.encodeToByteArray()) else Printed(false, ByteArray(0)) }.open(ByteArray(9))
        // The second is printed as it was before it was turned, and a page of no width still counts.
        assertEquals(listOf(595.276f to 841.89f, 841.89f to 595.276f, 1f to 100f), document.pages.map { it.width to it.height })
        fun asked(from: String) = started.last().arguments.dropWhile { it != from }
        assertNull(document.draw(1, Rect(0f, 0f, 841.89f, 595.276f), 842, 596))
        assertEquals(listOf("-f", "2", "-l", "2", "-scale-to-x", "596", "-scale-to-y", "842", "-x", "0", "-y", "0", "-W", "842", "-H", "596", "-"), asked("-f"))
        // A part of one that is three times as large, at its lower right corner.
        document.draw(0, Rect(500f, 800f, 95.276f, 41.89f), 286, 126)
        assertEquals(listOf("-scale-to-x", "1787", "-scale-to-y", "2532", "-x", "1501", "-y", "2406", "-W", "286", "-H", "126", "-"), asked("-scale-to-x"))
    }

    @Test
    fun whatIsWrongIsSaidInWords() = runTest {
        suspend fun says(answer: Printed?): String = assertFailsWith<IllegalStateException> { poppler(ArrayList()) { answer }.open(ByteArray(9)) }.message!!
        assertTrue("not installed" in says(null))
        assertTrue("password" in says(Printed(false, "Command Line Error: Incorrect password".encodeToByteArray())))
        assertTrue("damaged" in says(Printed(false, "Syntax Error: Couldn't read xref table".encodeToByteArray())))
    }
}
