package dev.kpui.examples.isle.web

import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.PickedFile
import dev.kpui.Rect
import dev.kpui.Window
import dev.kpui.examples.apps.pdf.PdfDocument
import dev.kpui.examples.apps.pdf.PdfLink
import dev.kpui.examples.apps.pdf.PdfMatch
import dev.kpui.examples.apps.pdf.PdfOpening
import dev.kpui.examples.apps.pdf.PdfPage
import dev.kpui.examples.apps.pdf.PdfPicker
import dev.kpui.examples.apps.pdf.PdfSource
import dev.kpui.pickFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.await
import kotlin.js.Promise
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.wasm.unsafe.UnsafeWasmMemoryApi
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator

/**
 * The PDF reader's real documents in a page. A browser gives a page no way to draw a PDF, so the
 * page brings PDF.js, the reader of Firefox: `kpui-pdf.mjs` and the library in `pdfjs/`, both in
 * the page's folder [files], are loaded when the first document is opened. The library reads a
 * document in a worker and draws its pages here, a few milliseconds at a time.
 */
internal class WebPdfs(private val files: String) {
    private var reader: JsAny? = null

    /** The document in [file], which the user picked or dropped onto the page. */
    fun source(file: PickedFile): PdfSource = source(file.name) { uint8Of(file.read()) }

    /**
     * The document called [name] whose bytes [read] answers as a `Uint8Array`. It is asked anew
     * for each try with a password, since the library takes the bytes away.
     */
    fun source(name: String, read: suspend () -> JsAny): PdfSource = PdfSource { password ->
        val reader = reader ?: load(files + "kpui-pdf.mjs").await<JsAny>().also { reader = it }
        val opened = jsOpen(reader, read(), password).await<JsAny>()
        val document = documentOf(opened)
        when {
            document != null -> PdfOpening.Opened(WebPdf(reader, document, name, idOf(opened), floatsIn(sizesOf(opened))))
            isLocked(opened) -> PdfOpening.Locked
            else -> PdfOpening.Failed("It is not a PDF, or it is damaged.")
        }
    }

    /** Asks for a PDF with the browser's file dialog of [window]. */
    fun picker(window: () -> Window) = PdfPicker { window().pickFiles(listOf("application/pdf")).firstOrNull()?.let(::source) }

    companion object {
        /**
         * What a page needs to open a PDF, below its folder, for whoever keeps the page for
         * times without a network. The fonts and character maps a document may leave out are
         * not among them, being many: without a network its letters come from the browser's
         * own fonts then, and text that needs a character map is missing.
         */
        val needed = listOf("kpui-pdf.mjs", "pdfjs/pdf.min.mjs", "pdfjs/pdf.worker.min.mjs", "pdfjs/wasm/openjpeg.wasm", "pdfjs/wasm/jbig2.wasm", "pdfjs/wasm/qcms_bg.wasm")
    }
}

/** A document PDF.js has open: [document] is its `PDFDocumentProxy`, [sizes] each page's width and height in points. */
private class WebPdf(
    private val reader: JsAny,
    private val document: JsAny,
    override val name: String,
    fingerprint: String,
    sizes: FloatArray,
) : PdfDocument {
    override val pages: List<PdfPage> = List(sizes.size / 2) { PdfPage(sizes[2 * it], sizes[2 * it + 1]) }

    // What the document says of itself, the same wherever its file lies and whatever it is called.
    override val id: String = if (fingerprint.isNotEmpty()) "pdf:$fingerprint" else "pdf:$name:${pages.size}"

    override val searchable: Boolean get() = true

    override fun tile(page: Int, region: Rect): ImageRequest = object : ImageRequest() {
        override val key: Any = Triple(id, page, region)

        override suspend fun load(width: Int, height: Int): Image? {
            val size = pages[page]
            val partWidth = size.width * region.width
            val partHeight = size.height * region.height
            var scale = max(width / partWidth, height / partHeight)
            val pixels = partWidth * scale * partHeight * scale
            if (pixels > MAX_PIXELS) scale *= sqrt(MAX_PIXELS / pixels)
            val w = max(1, ceil(partWidth * scale).toInt())
            val h = max(1, ceil(partHeight * scale).toInt())
            val drawing = jsDraw(reader, document, page, size.width * region.x, size.height * region.y, scale, w, h)
            val context = try {
                doneOf(drawing).await<JsAny?>()
            } catch (e: CancellationException) {
                // The page was turned or zoomed on before its picture was done.
                cancel(drawing)
                throw e
            } ?: return null
            return Image(w, h, pixelsOf(context, w, h)).also { giveBack(context) }
        }
    }

    override suspend fun search(text: String): List<PdfMatch> {
        val looking = jsSearch(reader, document, text)
        val found = try {
            floatsIn(doneOf(looking).await<JsAny?>()!!)
        } catch (e: CancellationException) {
            cancel(looking)
            throw e
        }
        // Six numbers a box: its page, which place it belongs to, and where it lies.
        val matches = ArrayList<PdfMatch>()
        var boxes = ArrayList<Rect>()
        for (at in found.indices step 6) {
            val first = at == 0 || found[at + 1] != found[at - 5]
            if (first && at > 0) {
                matches.add(PdfMatch(found[at - 6].toInt(), boxes))
                boxes = ArrayList()
            }
            boxes.add(Rect(found[at + 2], found[at + 3], found[at + 4], found[at + 5]))
        }
        if (boxes.isNotEmpty()) matches.add(PdfMatch(found[found.size - 6].toInt(), boxes))
        return matches
    }

    override suspend fun links(page: Int): List<PdfLink> {
        val read = jsLinks(reader, document, page).await<JsAny>()
        val numbers = floatsIn(numbersOf(read))
        val addresses = addressesOf(read).split('\n')
        val links = ArrayList<PdfLink>()
        var at = 0
        var leaving = 0
        while (at + 2 <= numbers.size) {
            val target = numbers[at].toInt()
            val count = numbers[at + 1].toInt()
            val boxes = List(count) { Rect(numbers[at + 2 + 4 * it], numbers[at + 3 + 4 * it], numbers[at + 4 + 4 * it], numbers[at + 5 + 4 * it]) }
            links.add(if (target >= 0) PdfLink.ToPage(boxes, target) else PdfLink.ToAddress(boxes, addresses[leaving++]))
            at += 2 + 4 * count
        }
        return links
    }

    override fun close() {
        jsClose(reader, document)
    }

    private companion object {
        /** The most pixels of one picture: a page at twice a large window's size. Zoomed into, a page is tiles. */
        const val MAX_PIXELS = 8_000_000f
    }
}

/** Loads the script at [url] as a module, which the page's bundler is to leave alone. */
private fun load(url: String): Promise<JsAny> = js("import(/* webpackIgnore: true */ url)")

private fun jsOpen(reader: JsAny, bytes: JsAny, password: String?): Promise<JsAny> = js("reader.open(bytes, password)")

private fun documentOf(opened: JsAny): JsAny? = js("opened.document ?? null")

private fun idOf(opened: JsAny): String = js("opened.id")

private fun sizesOf(opened: JsAny): JsAny = js("opened.sizes")

private fun isLocked(opened: JsAny): Boolean = js("opened.locked === true")

private fun jsClose(reader: JsAny, pdf: JsAny) { js("reader.close(pdf)") }

private fun jsDraw(reader: JsAny, pdf: JsAny, page: Int, left: Float, top: Float, scale: Float, width: Int, height: Int): JsAny =
    js("reader.draw(pdf, page, left, top, scale, width, height)")

private fun jsSearch(reader: JsAny, pdf: JsAny, words: String): JsAny = js("reader.search(pdf, words)")

private fun jsLinks(reader: JsAny, pdf: JsAny, page: Int): Promise<JsAny> = js("reader.links(pdf, page)")

private fun numbersOf(links: JsAny): JsAny = js("links.numbers")

private fun addressesOf(links: JsAny): String = js("links.addresses")

/** What a piece of work of the reader's comes to. */
private fun doneOf(work: JsAny): Promise<JsAny?> = js("work.done")

private fun cancel(work: JsAny) { js("work.cancel()") }

/** A canvas holds its pixels until the browser clears up; a page's are many. */
private fun giveBack(context: JsAny) { js("context.canvas.width = context.canvas.height = 0") }

/**
 * The picture on the canvas of [context] as the browser's renderers want an image. A page is
 * drawn on white paper, so nothing of it is see-through and its colours are as they are.
 */
@OptIn(UnsafeWasmMemoryApi::class)
private fun pixelsOf(context: JsAny, width: Int, height: Int): ByteArray {
    val out = ByteArray(width * height * 4)
    // In strips: the memory a page once took it never gives back.
    val strip = max(1, STRIP_BYTES / (width * 4))
    for (top in 0 until height step strip) withScopedMemoryAllocator { allocator ->
        val rows = min(strip, height - top)
        val at = allocator.allocate(width * rows * 4)
        copyRows(wasmMemory, context, at.address.toInt(), top, width, rows)
        val start = top * width * 4
        for (i in 0 until width * rows * 4) out[start + i] = (at + i).loadByte()
    }
    return out
}

private fun copyRows(memory: JsAny, context: JsAny, address: Int, top: Int, width: Int, rows: Int) {
    js("new Uint8Array(memory.buffer).set(context.getImageData(0, top, width, rows).data, address)")
}

/** The numbers of a `Float32Array`. */
@OptIn(UnsafeWasmMemoryApi::class)
private fun floatsIn(array: JsAny): FloatArray {
    val out = FloatArray(countOf(array))
    if (out.isEmpty()) return out
    withScopedMemoryAllocator { allocator ->
        val at = allocator.allocate(out.size * 4)
        copyFloats(wasmMemory, array, at.address.toInt())
        for (i in out.indices) out[i] = Float.fromBits((at + 4 * i).loadInt())
    }
    return out
}

private fun countOf(array: JsAny): Int = js("array.length")

private fun copyFloats(memory: JsAny, array: JsAny, address: Int) {
    js("new Uint8Array(memory.buffer).set(new Uint8Array(array.buffer, array.byteOffset, array.byteLength), address)")
}

/** [bytes] as a `Uint8Array`. */
@OptIn(UnsafeWasmMemoryApi::class)
internal fun uint8Of(bytes: ByteArray): JsAny {
    val out = newBytes(bytes.size)
    for (from in bytes.indices step STRIP_BYTES) withScopedMemoryAllocator { allocator ->
        val count = min(STRIP_BYTES, bytes.size - from)
        val at = allocator.allocate(count)
        for (i in 0 until count) (at + i).storeByte(bytes[from + i])
        putBytes(wasmMemory, out, at.address.toInt(), from, count)
    }
    return out
}

private fun newBytes(size: Int): JsAny = js("new Uint8Array(size)")

private fun putBytes(memory: JsAny, out: JsAny, address: Int, from: Int, count: Int) {
    js("out.set(new Uint8Array(memory.buffer, address, count), from)")
}

/** How much goes through the page's memory at once on its way between Kotlin and the browser. */
private const val STRIP_BYTES = 1 shl 20
