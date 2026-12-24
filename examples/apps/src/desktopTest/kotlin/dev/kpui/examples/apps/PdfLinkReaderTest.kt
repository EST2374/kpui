package dev.kpui.examples.apps

import dev.kpui.Rect
import dev.kpui.SettingsStore
import dev.kpui.ThemeMode
import dev.kpui.VirtualClock
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.pdf.PdfBytes
import dev.kpui.examples.apps.pdf.PdfDocument
import dev.kpui.examples.apps.pdf.PdfLink
import dev.kpui.examples.apps.pdf.PdfLinkReader
import dev.kpui.examples.apps.pdf.PdfMatch
import dev.kpui.examples.apps.pdf.PdfModel
import dev.kpui.examples.apps.pdf.PdfOpening
import dev.kpui.examples.apps.pdf.PdfPage
import dev.kpui.examples.apps.pdf.PdfSource
import dev.kpui.examples.apps.pdf.PdfView
import dev.kpui.examples.apps.pdf.SamplePdf
import dev.kpui.examples.apps.pdf.pdfThemes
import dev.kpui.ImageRequest
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * W7's links to pages, read from the file itself (`PdfLinkReader`): Android's `PdfRenderer`
 * gives only GoTo actions to an `/XYZ` view, so a table of contents from LibreOffice or Word
 * did nothing on a tap. Every way a PDF writes a link to a page leads to that page here, in a
 * file with a classic cross-reference table and in one compressed as PDF 1.5 writes them.
 */
class PdfLinkReaderTest {
    @Test
    fun everyFormOfALinkToAPageLeadsThere() {
        for (compressed in listOf(false, true)) {
            val reader = reader(linksDocument().write(compressed))
            assertEquals(FORMS.size + 1, reader.pageCount, "compressed: $compressed")
            val links = reader.links(0)!!
            assertEquals((1..FORMS.size).toList(), links.filterIsInstance<PdfLink.ToPage>().map { it.page }, "compressed: $compressed")
            assertEquals(listOf("https://example.org/"), links.filterIsInstance<PdfLink.ToAddress>().map { it.address })
            // From the page's top left corner, in points: the first box is 52 in and 80 down.
            assertEquals(listOf(Rect(52f, 80f, 490f, 32f)), links.first().boxes)
            assertEquals(emptyList(), reader.links(1))
        }
    }

    @Test
    fun aLaterUpdateOfTheFileWins() {
        val document = linksDocument()
        val first = document.write(compressed = true)
        // An editor saved the file again with the first link now leading to page 6.
        val updated = document.update(first, mapOf(70 to link(0, "/Dest [${pageRef(5)} /Fit]")))
        assertEquals(5, (reader(updated).links(0)!!.first() as PdfLink.ToPage).page)
        assertEquals(1, (reader(first).links(0)!!.first() as PdfLink.ToPage).page)
    }

    @Test
    fun aBoxIsOnThePageAsShownCroppedAndTurned() {
        val document = PdfFile()
        document.objects[1] = "<< /Type /Catalog /Pages 2 0 R >>"
        document.objects[2] = "<< /Type /Pages /Count 2 /Kids [3 0 R 4 0 R] /MediaBox [0 0 600 800] /Rotate 90 >>"
        document.objects[3] = "<< /Type /Page /Parent 2 0 R /CropBox [50 50 550 750] /Annots [5 0 R] >>"
        document.objects[4] = "<< /Type /Page /Parent 2 0 R /Rotate 0 /Annots [6 0 R] >>"
        document.objects[5] = "<< /Type /Annot /Subtype /Link /Rect [60 700 160 740] /Dest [4 0 R /Fit] >>"
        document.objects[6] = "<< /Subtype /Link /Rect [160 740 60 700] /A << /S /GoTo /D [3 0 R /XYZ 0 0 0] >> >>"
        val reader = reader(document.write(compressed = false))
        // The crop box is 500 x 700; turned a quarter clockwise, its top left corner goes right.
        assertEquals(listOf(Rect(650f, 10f, 40f, 100f)), reader.links(0)!!.single().boxes)
        // The second page has the whole media box, upright, and its link's corners swapped.
        assertEquals(listOf(Rect(60f, 60f, 100f, 40f)), reader.links(1)!!.single().boxes)
        assertEquals(0, (reader.links(1)!!.single() as PdfLink.ToPage).page)
    }

    @Test
    fun whatItCannotReadIsThePlatforms() {
        val encrypted = linksDocument().apply { trailerExtra = " /Encrypt << /Filter /Standard >>" }.write(compressed = false)
        assertNull(reader(encrypted).links(0), "encrypted")
        assertNull(reader("not a PDF at all".toByteArray()).links(0), "no PDF")
        val whole = linksDocument().write(compressed = true)
        assertNull(reader(whole.copyOf(whole.size / 2)).links(0), "cut off")
        assertNull(reader(ByteArray(0)).pageCount, "empty")
    }

    @Test
    fun aTreeOfNamesThatLeadsBackToItselfIsReadOnce() {
        // A file made to hold a reader up: the root of the names' tree lists itself twice among
        // its kids, which is 2^64 nodes before the limit of the depth ends it. The first link's
        // name is in none of them, so every one is looked at.
        val document = linksDocument()
        document.objects[6] = "<< /Kids [7 0 R 8 0 R 6 0 R 6 0 R] >>"
        document.objects[70] = link(0, "/Dest (nowhere)")
        // Without a cycle too: 40 levels that each name the next one twice.
        val shared = linksDocument()
        for (level in 0 until 40) shared.objects[100 + level] = "<< /Kids [${101 + level} 0 R ${101 + level} 0 R] >>"
        shared.objects[140] = "<< /Names [(elsewhere) [${pageRef(2)} /Fit]] >>"
        shared.objects[6] = "<< /Kids [7 0 R 8 0 R 100 0 R] >>"
        shared.objects[70] = link(0, "/Dest (nowhere)")
        shared.objects[71] = link(1, "/Dest (elsewhere)")
        // On a thread of its own, which may be left behind: a reader that is held up never ends.
        val done = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "pdf-names").apply { isDaemon = true } }
        try {
            val read = done.submit<List<List<PdfLink>>> {
                listOf(document, shared).flatMap { file -> listOf(false, true).map { reader(file.write(it)).links(0)!! } }
            }
            val links = try {
                read.get(20, java.util.concurrent.TimeUnit.SECONDS)
            } catch (late: java.util.concurrent.TimeoutException) {
                throw AssertionError("The tree of names is still being read after 20 seconds")
            }
            // The link that leads nowhere is left out and the others are as they were; in the
            // second file the name below the shared nodes is found and leads to the third page.
            for (found in links) assertEquals((2..FORMS.size).toList(), found.filterIsInstance<PdfLink.ToPage>().map { it.page })
        } finally {
            done.shutdownNow()
        }
    }

    @Test
    fun theReaderFollowsALinkReadFromTheFile() {
        val reader = reader(linksDocument().write(compressed = true))
        val document = object : PdfDocument {
            override val id = "links"
            override val name = "links.pdf"
            override val pages = List(reader.pageCount!!) { PdfPage(595f, 842f) }
            override val searchable = false
            private val pictures = SamplePdf()
            override fun tile(page: Int, region: Rect): ImageRequest = pictures.tile(0, region)
            override suspend fun search(text: String): List<PdfMatch> = emptyList()
            override suspend fun links(page: Int): List<PdfLink> = reader.links(page).orEmpty()
        }
        val model = PdfModel(PdfSource { PdfOpening.Opened(document) }, SettingsStore.inMemory())
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { PdfView(model, pdfThemes(ThemeMode.Light)) }
        try {
            model.start()
            window.settle()
            val toPages = model.linksOn(0).filterIsInstance<PdfLink.ToPage>()
            assertEquals(FORMS.size, toPages.size)
            model.follow(toPages[4])
            window.settle()
            assertEquals(5, model.page)
            assertTrue(window.shows("6 / 13"))
        } finally {
            window.dispose()
        }
    }

    // ---------------------------------------------------------------------------------------

    private fun HeadlessWindow.settle() {
        advance(0)
        renderFrame()
    }

    private fun reader(bytes: ByteArray) = PdfLinkReader(PdfBytes.of(bytes), ::inflate)

    private fun inflate(data: ByteArray): ByteArray? {
        val inflater = Inflater()
        try {
            inflater.setInput(data)
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                if (n == 0 && inflater.needsInput()) break
                out.write(buffer, 0, n)
            }
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    /**
     * A PDF written by hand: [objects] by number, each the text between `obj` and `endobj`
     * (a stream's dictionary carries its data after `stream`, written by [write]).
     */
    private class PdfFile {
        val objects = sortedMapOf<Int, String>()
        var trailerExtra = ""

        /**
         * The file: with a classic table, or [compressed] as PDF 1.5 writes it, every object
         * but the pages' contents in an object stream and the table a stream filtered by PNG's
         * "up" rows.
         */
        fun write(compressed: Boolean): ByteArray {
            val out = ByteArrayOutputStream()
            out.write("%PDF-1.7\n%âã\n".toByteArray(Charsets.ISO_8859_1))
            val offsets = HashMap<Int, Long>()
            val packed = HashMap<Int, Int>()
            val root = objects.keys.first()
            if (!compressed) {
                for ((number, body) in objects) {
                    offsets[number] = out.size().toLong()
                    out.write("$number 0 obj\n$body\nendobj\n".toByteArray(Charsets.ISO_8859_1))
                }
                val size = objects.keys.max() + 1
                val xref = out.size()
                val table = StringBuilder("xref\n0 $size\n0000000000 65535 f \n")
                for (number in 1 until size) {
                    val at = offsets[number]
                    table.append(if (at != null) "%010d 00000 n \n".format(at) else "0000000000 65535 f \n")
                }
                table.append("trailer\n<< /Size $size /Root $root 0 R$trailerExtra >>\nstartxref\n$xref\n%%EOF\n")
                out.write(table.toString().toByteArray(Charsets.ISO_8859_1))
                return out.toByteArray()
            }
            // Streams stay outside the object stream, as the format wants.
            val loose = objects.filterValues { "stream\n" in it }
            val inStream = objects.filterKeys { it !in loose }
            for ((number, body) in loose) {
                offsets[number] = out.size().toLong()
                out.write("$number 0 obj\n$body\nendobj\n".toByteArray(Charsets.ISO_8859_1))
            }
            val header = StringBuilder()
            val bodies = StringBuilder()
            for ((index, entry) in inStream.entries.withIndex()) {
                header.append("${entry.key} ${bodies.length} ")
                bodies.append(entry.value).append('\n')
                packed[entry.key] = index
            }
            val objectStream = objects.keys.max() + 1
            val data = deflate((header.toString() + bodies).toByteArray(Charsets.ISO_8859_1))
            offsets[objectStream] = out.size().toLong()
            out.write("$objectStream 0 obj\n<< /Type /ObjStm /N ${inStream.size} /First ${header.length} /Filter /FlateDecode /Length ${data.size} >>\nstream\n".toByteArray(Charsets.ISO_8859_1))
            out.write(data)
            out.write("\nendstream\nendobj\n".toByteArray(Charsets.ISO_8859_1))
            val xrefNumber = objectStream + 1
            val xref = out.size().toLong()
            offsets[xrefNumber] = xref
            val size = xrefNumber + 1
            val rows = ArrayList<ByteArray>()
            for (number in 0 until size) {
                val row = when {
                    number in packed -> byteArrayOf(2, 0, (objectStream shr 8).toByte(), objectStream.toByte(), packed[number]!!.toByte())
                    number in offsets -> offsets[number]!!.let { byteArrayOf(1, (it shr 16).toByte(), (it shr 8).toByte(), it.toByte(), 0) }
                    else -> byteArrayOf(0, 0, 0, 0, 0)
                }
                rows.add(row)
            }
            val predicted = ByteArrayOutputStream()
            var previous = ByteArray(5)
            for (row in rows) {
                predicted.write(2)
                for (i in row.indices) predicted.write((row[i] - previous[i]) and 0xFF)
                previous = row
            }
            val table = deflate(predicted.toByteArray())
            out.write(
                ("$xrefNumber 0 obj\n<< /Type /XRef /Size $size /W [1 3 1] /Root $root 0 R$trailerExtra /Filter /FlateDecode " +
                    "/DecodeParms << /Predictor 12 /Columns 5 >> /Length ${table.size} >>\nstream\n").toByteArray(Charsets.ISO_8859_1),
            )
            out.write(table)
            out.write("\nendstream\nendobj\nstartxref\n$xref\n%%EOF\n".toByteArray(Charsets.ISO_8859_1))
            return out.toByteArray()
        }

        /** [base] saved again with [changed] objects appended, and a table that leads back to it. */
        fun update(base: ByteArray, changed: Map<Int, String>): ByteArray {
            val text = String(base, Charsets.ISO_8859_1)
            val previous = text.substring(text.lastIndexOf("startxref") + 9).trim().substringBefore('\n').trim()
            val out = ByteArrayOutputStream()
            out.write(base)
            val offsets = HashMap<Int, Int>()
            for ((number, body) in changed) {
                offsets[number] = out.size()
                out.write("$number 0 obj\n$body\nendobj\n".toByteArray(Charsets.ISO_8859_1))
            }
            val xref = out.size()
            val table = StringBuilder("xref\n")
            for ((number, at) in offsets) table.append("$number 1\n%010d 00000 n \n".format(at))
            table.append("trailer\n<< /Size ${objects.keys.max() + 3} /Prev $previous >>\nstartxref\n$xref\n%%EOF\n")
            out.write(table.toString().toByteArray(Charsets.ISO_8859_1))
            return out.toByteArray()
        }

        private fun deflate(data: ByteArray): ByteArray {
            val deflater = Deflater()
            deflater.setInput(data)
            deflater.finish()
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
            deflater.end()
            return out.toByteArray()
        }
    }

    private companion object {
        /**
         * The ways a link names a page, as `examples/android/scripts/pdf_links.py` writes them:
         * `{page}` is the target's reference, `{number}` its number from 0. Link n leads to
         * page n + 1 (from 0).
         */
        val FORMS = listOf(
            "/Dest [{page} /XYZ null null null]",
            "/Dest [{page} /XYZ 0 842 0]",
            "/Dest [{page} /Fit]",
            "/Dest (named-xyz)",
            "/Dest /namedfit",
            "/A << /S /GoTo /D [{page} /XYZ null null null] >>",
            "/A << /S /GoTo /D [{page} /XYZ 0 842 0] >>",
            "/A << /S /GoTo /D [{page} /Fit] >>",
            "/A << /S /GoTo /D (goto-xyz) >>",
            "/A << /S /GoTo /D /gotofith >>",
            // hyperref's names, in a tree of two leaves with their limits, and #-escaped.
            "/A << /S /GoTo /D <676F746F2D666974> >>",
            "/Dest [{number} /Fit]",
        )

        fun pageRef(index: Int) = "${10 + index} 0 R"

        fun link(n: Int, action: String): String {
            val y = 740 - 48 * n
            return "<< /Type /Annot /Subtype /Link /Rect [52 ${y - 10} 542 ${y + 22}] /Border [0 0 0] $action >>"
        }

        /** The first page links to every other, each in one of [FORMS], and to a web address. */
        fun linksDocument(): PdfFile {
            val document = PdfFile()
            val pages = FORMS.size + 1
            val annots = ArrayList<String>()
            for ((n, form) in FORMS.withIndex()) {
                document.objects[70 + n] = link(n, form.replace("{page}", pageRef(n + 1)).replace("{number}", "${n + 1}"))
                annots.add("${70 + n} 0 R")
            }
            document.objects[70 + FORMS.size] = link(FORMS.size, "/A << /S /URI /URI (https://example.org/) >>")
            annots.add("${70 + FORMS.size} 0 R")
            for (i in 0 until pages) {
                val content = "BT /F1 24 Tf 100 400 Td (Page ${i + 1}) Tj ET"
                document.objects[40 + i] = "<< /Length ${content.length} >>\nstream\n$content\nendstream"
                val annotations = if (i == 0) " /Annots [${annots.joinToString(" ")}]" else ""
                document.objects[10 + i] = "<< /Type /Page /Parent 2 0 R /Contents ${40 + i} 0 R$annotations >>"
            }
            fun named(form: String) = FORMS.indexOfFirst { form in it } + 1
            document.objects[1] = "<< /Type /Catalog /Pages 2 0 R /Names 4 0 R /Dests 5 0 R >>"
            document.objects[2] = "<< /Type /Pages /Count $pages /MediaBox [0 0 595 842] /Kids [${(0 until pages).joinToString(" ") { pageRef(it) }}] >>"
            document.objects[4] = "<< /Dests 6 0 R >>"
            document.objects[5] = "<< /namedfit [${pageRef(named("/namedfit"))} /Fit] /goto#66ith << /D [${pageRef(named("/gotofith"))} /FitH 842] >> >>"
            document.objects[6] = "<< /Kids [7 0 R 8 0 R] >>"
            document.objects[7] = "<< /Limits [(goto-fit) (goto-xyz)] /Names [(goto-fit) [${pageRef(named("<676F"))} /Fit] (goto-xyz) [${pageRef(named("(goto-xyz)"))} /XYZ 0 842 0]] >>"
            document.objects[8] = "<< /Limits [(named-xyz) (named-xyz)] /Names [(named\\055xyz) 9 0 R] >>"
            document.objects[9] = "[${pageRef(named("(named-xyz)"))} /XYZ 0 842 0]"
            return document
        }
    }
}
