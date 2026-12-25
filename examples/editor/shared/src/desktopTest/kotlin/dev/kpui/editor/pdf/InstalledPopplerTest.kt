package dev.kpui.editor.pdf

import dev.kpui.Rect
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** PDF files through poppler's own programs. Says nothing on a machine without them. */
class InstalledPopplerTest {
    // A page of 300 by 200 points on which [writing] is, turned by [turn] degrees.
    private fun file(writing: String, turn: Int = 0): ByteArray {
        val objects = listOf(
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 200] /Rotate $turn /Contents 4 0 R /Resources << /Font << /F 5 0 R >> >> >>",
            "<< /Length ${writing.length} >>\nstream\n$writing\nendstream",
            "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
        )
        val out = StringBuilder("%PDF-1.4\n")
        val places = objects.mapIndexed { i, content -> out.length.also { out.append("${i + 1} 0 obj\n$content\nendobj\n") } }
        val table = out.length
        out.append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
        for (place in places) out.append("$place".padStart(10, '0')).append(" 00000 n \n")
        out.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$table\n%%EOF\n")
        return out.toString().encodeToByteArray()
    }

    // What the program drew, before it becomes a picture of kpui's.
    private var drawn: BufferedImage? = null

    private val poppler = PopplerPdfs { program, arguments, input, complaints ->
        ProcessConverters.run(program, arguments, input, complaints)?.also { if (program == "pdftoppm") drawn = ImageIO.read(ByteArrayInputStream(it.bytes)) }
    }

    private fun isInstalled() = runBlocking { ProcessConverters.run("pdfinfo", listOf("-v"), ByteArray(0), complaints = true) != null }

    // Whether the point (x, y) of what was drawn is ink.
    private fun isDark(x: Int, y: Int) = drawn!!.getRGB(x, y) and 0xFF < 128

    @Test
    fun aTurnedPageHasItsShape() = runBlocking {
        if (!isInstalled()) return@runBlocking
        // A square of 100 points, 20 from the left and the lower edge before the page was turned to the right.
        poppler.open(file("20 20 100 100 re f", turn = 90)).use { document ->
            val page = document.pages.single()
            assertEquals(200f to 300f, page.width to page.height)
            assertNotNull(document.draw(0, Rect(0f, 0f, 200f, 300f), 400, 600))
            assertEquals(400 to 600, drawn!!.width to drawn!!.height)
            for ((x, y) in listOf(44 to 44, 236 to 44, 44 to 236, 236 to 236)) assertTrue(isDark(x, y), "$x, $y")
            for ((x, y) in listOf(36 to 100, 244 to 100, 100 to 36, 100 to 244)) assertTrue(!isDark(x, y), "$x, $y")
            // And a part of it, larger: the square's lower right corner is in its middle.
            assertNotNull(document.draw(0, Rect(100f, 100f, 40f, 40f), 160, 160))
            assertTrue(isDark(70, 70) && !isDark(90, 70) && !isDark(70, 90))
        }
    }

    @Test
    fun aPageTellsItsWordsAndTheirPlaces() = runBlocking {
        if (!isInstalled()) return@runBlocking
        poppler.open(file("BT /F 20 Tf 20 160 Td (Fish & <chips>) Tj ET BT /F 20 Tf 20 60 Td (divi-) Tj 0 -24 Td (ded) Tj ET")).use { document ->
            val page = document.text(0..0).single()
            assertEquals("Fish & <chips>\n\ndivi-\nded", page.text)
            val found = page.find("divided").single()
            val (first, second) = page.places(found.first, found.last + 1)
            // Its line stands on 60 from below, so on 140 from above.
            assertTrue(first.x in 19f..21f && first.y in 115f..130f && first.y + first.height in 140f..150f, "$first")
            assertTrue(second.y > first.y && second.width < first.width, "$second")
        }
    }

    @Test
    fun theWordsOfATurnedPageLieWhereTheyAreDrawn() = runBlocking {
        if (!isInstalled()) return@runBlocking
        poppler.open(file("BT /F 40 Tf 20 60 Td (HHHH) Tj ET", turn = 90)).use { document ->
            val page = document.text(0..0).single()
            val place = page.places(0, page.text.length).single()
            assertNotNull(document.draw(0, Rect(0f, 0f, 200f, 300f), 200, 300))
            val ink = (0 until 300).flatMap { y -> (0 until 200).filter { x -> isDark(x, y) }.map { x -> x to y } }
            assertTrue(ink.isNotEmpty() && place.height > place.width, "$place")
            for ((x, y) in ink) assertTrue(x + 1f >= place.x && x <= place.x + place.width && y + 1f >= place.y && y <= place.y + place.height, "$x, $y in $place")
        }
    }
}
