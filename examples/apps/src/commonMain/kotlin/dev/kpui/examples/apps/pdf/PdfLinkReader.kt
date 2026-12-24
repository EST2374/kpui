package dev.kpui.examples.apps.pdf

import dev.kpui.Rect
import kotlin.math.max
import kotlin.math.min

/** A PDF file's bytes, read where the reader asks: never the whole file at once. */
interface PdfBytes {
    /** The file's length in bytes. */
    val size: Long

    /** Up to [length] bytes from [at] on; fewer at the file's end. */
    fun read(at: Long, length: Int): ByteArray

    companion object {
        /** A file held in memory, for the tests. */
        fun of(bytes: ByteArray): PdfBytes = object : PdfBytes {
            override val size: Long get() = bytes.size.toLong()
            override fun read(at: Long, length: Int): ByteArray {
                val from = at.coerceIn(0L, bytes.size.toLong()).toInt()
                return bytes.copyOfRange(from, min(bytes.size, from + length))
            }
        }
    }
}

/**
 * Reads the links of a PDF's pages from the file itself: the link annotations of each page,
 * with where they lead.
 *
 * Android's `PdfRenderer` gives a page's links to other pages (`getGotoLinks`) only when the
 * link is a GoTo action to a destination with an `/XYZ` view; a `/Dest` on the link itself,
 * the way LibreOffice writes its tables of contents, and a destination that fits the page
 * (`/Fit`, `/FitH`) are left out, so in many documents a tap on a link to a page did nothing
 * (`examples/android/scripts/pdf_links.py` writes every form). This reader takes them all:
 * explicit destinations, named ones (the `/Names` tree and the catalog's `/Dests`), on the link
 * or in a GoTo action, and web addresses (URI actions). It reads classic cross-reference
 * tables and the compressed ones of PDF 1.5 (object streams), across incremental updates.
 * Encrypted documents it leaves to the platform: [links] answers `null`, as for anything it
 * cannot read.
 *
 * Boxes are in the page's points from its top left corner, on the page as shown: its crop box,
 * turned by its `/Rotate`, as `PdfRenderer` sizes a page. Streams are decompressed by
 * [inflate] (zlib's format, as `FlateDecode` writes it), which the platform gives.
 */
class PdfLinkReader(
    private val bytes: PdfBytes,
    private val inflate: (ByteArray) -> ByteArray?,
) {
    private var document: Parsed? = null
    private var failed = false
    private val read = HashMap<Int, List<PdfLink>>()

    /** How many pages the file has, or `null` when it cannot be read. */
    val pageCount: Int? get() = parsed()?.pages?.size

    /** The links on [page] (counted from 0), or `null` when the file cannot be read. */
    fun links(page: Int): List<PdfLink>? {
        val document = parsed() ?: return null
        val info = document.pages.getOrNull(page) ?: return emptyList()
        read[page]?.let { return it }
        val found = try {
            document.links(info)
        } catch (e: PdfError) {
            emptyList()
        } catch (e: RuntimeException) {
            emptyList()
        }
        read[page] = found
        return found
    }

    private fun parsed(): Parsed? {
        if (failed) return null
        document?.let { return it }
        return try {
            Parsed().also { document = it }
        } catch (e: PdfError) {
            failed = true
            null
        } catch (e: RuntimeException) {
            // A damaged file: an index out of range, a number too long. It is the platform's then.
            failed = true
            null
        }
    }

    // -----------------------------------------------------------------------------------------
    // The objects of a PDF
    // -----------------------------------------------------------------------------------------

    private data class Ref(val number: Int, val generation: Int)

    private data class Name(val name: String)

    private class Text(val bytes: ByteArray) {
        val latin1: String get() = CharArray(bytes.size) { (bytes[it].toInt() and 0xFF).toChar() }.concatToString()
    }

    /** A stream: its dictionary, and where its data starts in the file. */
    private class Stream(val dict: Map<String, Any?>, val start: Long)

    /** A word that is no object: `obj`, `stream`, `R`, `xref`, `trailer`. */
    private data class Keyword(val word: String)

    private class PdfError(message: String) : Exception(message)

    /** Bytes read one at a time from a position on: the file, or a stream's data in memory. */
    private abstract class Source {
        abstract fun at(position: Long): Int // -1 past the end
    }

    private class MemorySource(private val data: ByteArray) : Source() {
        override fun at(position: Long): Int = if (position < 0 || position >= data.size) -1 else data[position.toInt()].toInt() and 0xFF
    }

    // The file, read in blocks; the parser reads mostly forwards and near where it was.
    private inner class FileSource : Source() {
        private var block = ByteArray(0)
        private var blockStart = 0L

        override fun at(position: Long): Int {
            if (position < 0 || position >= bytes.size) return -1
            if (position < blockStart || position >= blockStart + block.size) {
                blockStart = position - (position % BLOCK)
                block = bytes.read(blockStart, BLOCK)
                if (position >= blockStart + block.size) return -1
            }
            return block[(position - blockStart).toInt()].toInt() and 0xFF
        }
    }

    private class Lexer(private val source: Source, var position: Long) {
        fun peek(): Int = source.at(position)

        fun next(): Int = source.at(position++)

        fun skipSpace() {
            while (true) {
                val c = peek()
                when {
                    c == '%'.code -> while (true) {
                        val d = peek()
                        if (d == -1 || d == '\n'.code || d == '\r'.code) break
                        position++
                    }
                    c != -1 && isSpace(c) -> position++
                    else -> return
                }
            }
        }

        /** One object, or a [Keyword]; an indirect reference `n g R` is read as a [Ref]. */
        fun value(depth: Int = 0): Any? {
            if (depth > MAX_DEPTH) throw PdfError("nested too deep")
            skipSpace()
            val c = peek()
            return when {
                c == -1 -> throw PdfError("ends early")
                c == '/'.code -> {
                    position++
                    Name(name())
                }
                c == '('.code -> {
                    position++
                    literal()
                }
                c == '<'.code -> {
                    position++
                    if (peek() == '<'.code) {
                        position++
                        dictionary(depth)
                    } else {
                        hex()
                    }
                }
                c == '['.code -> {
                    position++
                    array(depth)
                }
                c == '+'.code || c == '-'.code || c == '.'.code || isDigit(c) -> number()
                else -> {
                    val word = word()
                    if (word.isEmpty()) throw PdfError("unexpected character $c")
                    when (word) {
                        "true" -> true
                        "false" -> false
                        "null" -> null
                        else -> Keyword(word)
                    }
                }
            }
        }

        private fun array(depth: Int): List<Any?> {
            val items = ArrayList<Any?>()
            while (true) {
                skipSpace()
                if (peek() == ']'.code) {
                    position++
                    return items
                }
                items.add(value(depth + 1))
            }
        }

        fun dictionary(depth: Int): Map<String, Any?> {
            val entries = HashMap<String, Any?>()
            while (true) {
                skipSpace()
                val c = peek()
                if (c == '>'.code) {
                    position++
                    if (peek() == '>'.code) position++
                    return entries
                }
                val key = value(depth + 1) as? Name ?: throw PdfError("a dictionary's key is no name")
                skipSpace()
                // A key without its value, just before the end: some writers leave one.
                if (peek() == '>'.code) continue
                entries[key.name] = value(depth + 1)
            }
        }

        // An integer, or a real; "n g R" is a reference.
        private fun number(): Any? {
            val start = position
            val text = StringBuilder()
            while (true) {
                val c = peek()
                if (c == -1 || !(isDigit(c) || c == '.'.code || c == '-'.code || c == '+'.code)) break
                text.append(c.toChar())
                position++
            }
            val string = text.toString()
            val whole = string.toIntOrNull()
            if (whole != null && whole >= 0) {
                val after = position
                skipSpace()
                val generation = digits()
                if (generation != null) {
                    skipSpace()
                    if (peek() == 'R'.code) {
                        val next = source.at(position + 1)
                        if (next == -1 || isSpace(next) || isDelimiter(next)) {
                            position++
                            return Ref(whole, generation)
                        }
                    }
                }
                position = after
                return whole
            }
            if (string.isEmpty() || string == "-" || string == "+" || string == ".") {
                if (position == start) position++
                return 0
            }
            // A real; writers have left "--5" and "5-" behind, which count as what they hold.
            return string.toDoubleOrNull() ?: string.filter { isDigit(it.code) || it == '.' }.toDoubleOrNull() ?: 0.0
        }

        private fun digits(): Int? {
            val start = position
            var n = 0
            while (isDigit(peek())) {
                n = n * 10 + (next() - '0'.code)
                if (n > 65535) break
            }
            return if (position > start) n else null
        }

        /** A whole number, as the cross-reference table and the object headers write them. */
        fun integer(): Long {
            skipSpace()
            var n = 0L
            var any = false
            while (isDigit(peek())) {
                n = n * 10 + (next() - '0'.code)
                any = true
                if (n > Int.MAX_VALUE.toLong() * 16) throw PdfError("number too large")
            }
            if (!any) throw PdfError("no number")
            return n
        }

        fun word(): String {
            val text = StringBuilder()
            while (true) {
                val c = peek()
                if (c == -1 || isSpace(c) || isDelimiter(c)) break
                text.append(c.toChar())
                position++
                if (text.length > 64) break
            }
            return text.toString()
        }

        private fun name(): String {
            val text = StringBuilder()
            while (true) {
                val c = peek()
                if (c == -1 || isSpace(c) || isDelimiter(c)) break
                position++
                if (c == '#'.code) {
                    val high = hexValue(peek())
                    val low = hexValue(source.at(position + 1))
                    if (high >= 0 && low >= 0) {
                        position += 2
                        text.append((high * 16 + low).toChar())
                        continue
                    }
                }
                text.append(c.toChar())
            }
            return text.toString()
        }

        private fun literal(): Text {
            val out = ByteBuilder()
            var open = 1
            while (true) {
                val c = next()
                when (c) {
                    -1 -> return Text(out.bytes())
                    '('.code -> {
                        open++
                        out.add(c)
                    }
                    ')'.code -> {
                        open--
                        if (open == 0) return Text(out.bytes())
                        out.add(c)
                    }
                    '\\'.code -> {
                        when (val e = next()) {
                            'n'.code -> out.add('\n'.code)
                            'r'.code -> out.add('\r'.code)
                            't'.code -> out.add('\t'.code)
                            'b'.code -> out.add(8)
                            'f'.code -> out.add(12)
                            '\r'.code -> if (peek() == '\n'.code) position++
                            '\n'.code -> {}
                            -1 -> return Text(out.bytes())
                            else -> if (e in '0'.code..'7'.code) {
                                var n = e - '0'.code
                                repeat(2) {
                                    val d = peek()
                                    if (d in '0'.code..'7'.code) {
                                        n = n * 8 + (d - '0'.code)
                                        position++
                                    }
                                }
                                out.add(n and 0xFF)
                            } else {
                                out.add(e)
                            }
                        }
                    }
                    else -> out.add(c)
                }
            }
        }

        private fun hex(): Text {
            val out = ByteBuilder()
            var high = -1
            while (true) {
                val c = next()
                if (c == -1 || c == '>'.code) break
                val v = hexValue(c)
                if (v < 0) continue
                if (high < 0) {
                    high = v
                } else {
                    out.add(high * 16 + v)
                    high = -1
                }
            }
            if (high >= 0) out.add(high * 16)
            return Text(out.bytes())
        }
    }

    private class ByteBuilder {
        private var data = ByteArray(32)
        private var size = 0

        fun add(b: Int) {
            if (size == data.size) data = data.copyOf(size * 2)
            data[size++] = b.toByte()
        }

        fun bytes(): ByteArray = data.copyOf(size)
    }

    // -----------------------------------------------------------------------------------------
    // The document: its cross-references, pages and links
    // -----------------------------------------------------------------------------------------

    private class Page(val ref: Ref?, val dict: Map<String, Any?>, val box: FloatArray, val rotate: Int)

    private inner class Parsed {
        private val file = FileSource()
        private val offsets = HashMap<Int, Long>()
        private val packed = HashMap<Int, Pair<Int, Int>>() // object -> (object stream, index)
        private val cache = HashMap<Int, Any?>()
        private val objectStreams = HashMap<Int, Pair<ByteArray, IntArray>>()
        private val catalog: Map<String, Any?>
        val pages: List<Page>
        private val pageOf = HashMap<Int, Int>()

        init {
            // The newest trailer names the catalog; one written by a careless update may not.
            var trailer: Map<String, Any?>? = null
            var at: Long? = startOfCrossReferences()
            val seen = HashSet<Long>()
            while (at != null && seen.add(at) && seen.size <= MAX_SECTIONS) {
                val section = crossReferences(at)
                if (trailer == null || (trailer["Root"] == null && section["Root"] != null)) trailer = section
                at = (section["Prev"] as? Number)?.toLong()
            }
            val last = trailer ?: throw PdfError("no trailer")
            if (last["Encrypt"] != null) throw PdfError("encrypted")
            catalog = resolve(last["Root"]) as? Map<String, Any?> ?: throw PdfError("no catalog")
            val found = ArrayList<Page>()
            collectPages(catalog["Pages"], null, null, 0, 0, found, HashSet())
            pages = found
            for ((index, page) in found.withIndex()) page.ref?.let { pageOf.getOrPut(it.number) { index } }
        }

        // -------------------------------------------------------------------------------------
        // Cross-references
        // -------------------------------------------------------------------------------------

        private fun startOfCrossReferences(): Long {
            val tail = min(bytes.size, 2048L)
            val end = bytes.read(bytes.size - tail, tail.toInt())
            val text = CharArray(end.size) { (end[it].toInt() and 0xFF).toChar() }.concatToString()
            val at = text.lastIndexOf("startxref")
            if (at < 0) throw PdfError("no startxref")
            val lexer = Lexer(MemorySource(end), (at + "startxref".length).toLong())
            return lexer.integer()
        }

        // One section, table or stream; answers its trailer. Entries of a newer section win:
        // this is read before the older ones its /Prev leads to.
        private fun crossReferences(at: Long): Map<String, Any?> {
            val lexer = Lexer(file, at)
            lexer.skipSpace()
            val start = lexer.position
            if (lexer.word() == "xref") return table(lexer)
            lexer.position = start
            val stream = indirect(lexer, null) as? Stream ?: throw PdfError("no cross-references at $at")
            crossReferenceStream(stream)
            return stream.dict
        }

        private fun table(lexer: Lexer): Map<String, Any?> {
            while (true) {
                lexer.skipSpace()
                val mark = lexer.position
                if (lexer.word() == "trailer") break
                lexer.position = mark
                val first = lexer.integer()
                val count = lexer.integer()
                if (count > MAX_OBJECTS) throw PdfError("too many objects")
                for (i in 0L until count) {
                    val offset = lexer.integer()
                    lexer.integer()
                    lexer.skipSpace()
                    val kind = lexer.word()
                    val number = (first + i).toInt()
                    if (kind == "n" && number !in offsets && number !in packed) offsets[number] = offset
                }
            }
            val trailer = lexer.value() as? Map<String, Any?> ?: throw PdfError("no trailer")
            // A hybrid file keeps its compressed objects in a stream beside the table.
            (trailer["XRefStm"] as? Number)?.toLong()?.let { at ->
                (indirect(Lexer(file, at), null) as? Stream)?.let { crossReferenceStream(it) }
            }
            return trailer
        }

        private fun crossReferenceStream(stream: Stream) {
            val data = decode(stream) ?: throw PdfError("cross-references unreadable")
            val widths = (stream.dict["W"] as? List<*>)?.map { (it as? Number)?.toInt() ?: 0 } ?: throw PdfError("no /W")
            if (widths.size < 3 || widths.any { it < 0 || it > 8 }) throw PdfError("bad /W")
            val size = (stream.dict["Size"] as? Number)?.toInt() ?: 0
            val index = (stream.dict["Index"] as? List<*>)?.map { (it as? Number)?.toInt() ?: 0 } ?: listOf(0, size)
            val entry = widths[0] + widths[1] + widths[2]
            var at = 0
            fun field(width: Int): Long {
                var n = 0L
                repeat(width) { n = (n shl 8) or (data[at++].toLong() and 0xFF) }
                return n
            }
            var i = 0
            while (i + 1 < index.size) {
                val first = index[i]
                val count = index[i + 1]
                for (k in 0 until count) {
                    if (at + entry > data.size) return
                    val type = if (widths[0] == 0) 1L else field(widths[0])
                    val second = field(widths[1])
                    val third = field(widths[2])
                    val number = first + k
                    if (number in offsets || number in packed) continue
                    when (type) {
                        1L -> offsets[number] = second
                        2L -> packed[number] = second.toInt() to third.toInt()
                    }
                }
                i += 2
            }
        }

        // -------------------------------------------------------------------------------------
        // Objects
        // -------------------------------------------------------------------------------------

        /** `n g obj ... endobj` at the lexer: its value, or a [Stream]. */
        private fun indirect(lexer: Lexer, expected: Int?): Any? {
            val number = lexer.integer().toInt()
            if (expected != null && number != expected) throw PdfError("object $expected is not where the table says")
            lexer.integer()
            lexer.skipSpace()
            if (lexer.word() != "obj") throw PdfError("no obj")
            val value = lexer.value()
            lexer.skipSpace()
            val mark = lexer.position
            if (value is Map<*, *> && lexer.word() == "stream") {
                // The data starts after the line's end: CR LF or LF (a lone CR, by mistake).
                if (lexer.peek() == '\r'.code) lexer.position++
                if (lexer.peek() == '\n'.code) lexer.position++
                @Suppress("UNCHECKED_CAST")
                return Stream(value as Map<String, Any?>, lexer.position)
            }
            lexer.position = mark
            return value
        }

        private fun get(number: Int): Any? {
            if (cache.containsKey(number)) return cache[number]
            // Marked first, so that an object that leads to itself ends as nothing.
            cache[number] = null
            val value = try {
                val offset = offsets[number]
                val packedAt = packed[number]
                when {
                    offset != null -> indirect(Lexer(file, offset), number)
                    packedAt != null -> fromObjectStream(packedAt.first, packedAt.second)
                    else -> null
                }
            } catch (e: PdfError) {
                null
            }
            cache[number] = value
            return value
        }

        private fun fromObjectStream(streamNumber: Int, index: Int): Any? {
            val (data, starts) = objectStreams.getOrPut(streamNumber) {
                val stream = get(streamNumber) as? Stream ?: throw PdfError("no object stream $streamNumber")
                val decoded = decode(stream) ?: throw PdfError("object stream unreadable")
                val count = (resolve(stream.dict["N"]) as? Number)?.toInt() ?: 0
                val first = (resolve(stream.dict["First"]) as? Number)?.toInt() ?: 0
                val lexer = Lexer(MemorySource(decoded), 0)
                val at = IntArray(count.coerceIn(0, MAX_OBJECTS.toInt())) {
                    lexer.integer()
                    first + lexer.integer().toInt()
                }
                decoded to at
            }
            if (index !in starts.indices) return null
            return Lexer(MemorySource(data), starts[index].toLong()).value()
        }

        fun resolve(value: Any?): Any? {
            var v = value
            repeat(MAX_DEPTH) {
                if (v !is Ref) return v
                v = get((v as Ref).number)
            }
            return null
        }

        private fun decode(stream: Stream): ByteArray? {
            val length = (resolve(stream.dict["Length"]) as? Number)?.toLong() ?: return null
            if (length < 0 || length > MAX_STREAM) return null
            val raw = bytes.read(stream.start, length.toInt())
            val filters = when (val f = resolve(stream.dict["Filter"])) {
                null -> emptyList()
                is Name -> listOf(f.name)
                is List<*> -> f.map { (resolve(it) as? Name)?.name ?: return null }
                else -> return null
            }
            if (filters.isEmpty()) return raw
            if (filters.size != 1 || (filters[0] != "FlateDecode" && filters[0] != "Fl")) return null
            val inflated = inflate(raw) ?: return null
            val parms = when (val p = resolve(stream.dict["DecodeParms"])) {
                is Map<*, *> -> p
                is List<*> -> resolve(p.firstOrNull()) as? Map<*, *>
                else -> null
            }
            val predictor = (resolve(parms?.get("Predictor")) as? Number)?.toInt() ?: 1
            if (predictor < 10) return if (predictor == 1) inflated else null
            val colors = (resolve(parms?.get("Colors")) as? Number)?.toInt() ?: 1
            val bits = (resolve(parms?.get("BitsPerComponent")) as? Number)?.toInt() ?: 8
            val columns = (resolve(parms?.get("Columns")) as? Number)?.toInt() ?: 1
            return unpredict(inflated, max(1, colors * bits / 8), (columns * colors * bits + 7) / 8)
        }

        // PNG's row filters, which cross-reference streams use to make their columns compress.
        private fun unpredict(data: ByteArray, pixel: Int, row: Int): ByteArray? {
            if (row <= 0) return null
            val rows = data.size / (row + 1)
            val out = ByteArray(rows * row)
            for (r in 0 until rows) {
                val type = data[r * (row + 1)].toInt() and 0xFF
                val src = r * (row + 1) + 1
                val dst = r * row
                for (i in 0 until row) {
                    val x = data[src + i].toInt() and 0xFF
                    val left = if (i >= pixel) out[dst + i - pixel].toInt() and 0xFF else 0
                    val up = if (r > 0) out[dst - row + i].toInt() and 0xFF else 0
                    val upLeft = if (r > 0 && i >= pixel) out[dst - row + i - pixel].toInt() and 0xFF else 0
                    val v = when (type) {
                        0 -> x
                        1 -> x + left
                        2 -> x + up
                        3 -> x + (left + up) / 2
                        4 -> {
                            val p = left + up - upLeft
                            val pa = kotlin.math.abs(p - left)
                            val pb = kotlin.math.abs(p - up)
                            val pc = kotlin.math.abs(p - upLeft)
                            x + if (pa <= pb && pa <= pc) left else if (pb <= pc) up else upLeft
                        }
                        else -> return null
                    }
                    out[dst + i] = v.toByte()
                }
            }
            return out
        }

        // -------------------------------------------------------------------------------------
        // Pages
        // -------------------------------------------------------------------------------------

        // The page tree, depth first; a page takes its boxes and turn from the nodes above it.
        private fun collectPages(
            node: Any?,
            mediaBox: FloatArray?,
            cropBox: FloatArray?,
            rotate: Int,
            depth: Int,
            into: MutableList<Page>,
            visited: HashSet<Int>,
        ) {
            if (depth > MAX_DEPTH || into.size > MAX_OBJECTS) throw PdfError("page tree too deep")
            val ref = node as? Ref
            if (ref != null && !visited.add(ref.number)) return
            @Suppress("UNCHECKED_CAST")
            val dict = resolve(node) as? Map<String, Any?> ?: return
            val media = box(dict["MediaBox"]) ?: mediaBox
            val crop = box(dict["CropBox"]) ?: cropBox
            val turn = (resolve(dict["Rotate"]) as? Number)?.toInt() ?: rotate
            val kids = resolve(dict["Kids"]) as? List<*>
            val type = (resolve(dict["Type"]) as? Name)?.name
            if (type == "Pages" || (type != "Page" && kids != null)) {
                for (kid in kids.orEmpty()) collectPages(kid, media, crop, turn, depth + 1, into, visited)
                return
            }
            val shown = media ?: floatArrayOf(0f, 0f, 612f, 792f)
            val visible = crop?.let { intersect(it, shown) } ?: shown
            into.add(Page(ref, dict, visible, ((turn % 360) + 360) % 360))
        }

        private fun box(value: Any?): FloatArray? {
            val numbers = (resolve(value) as? List<*>)?.map { (resolve(it) as? Number)?.toFloat() ?: return null } ?: return null
            if (numbers.size != 4) return null
            return floatArrayOf(min(numbers[0], numbers[2]), min(numbers[1], numbers[3]), max(numbers[0], numbers[2]), max(numbers[1], numbers[3]))
        }

        private fun intersect(a: FloatArray, b: FloatArray): FloatArray {
            val box = floatArrayOf(max(a[0], b[0]), max(a[1], b[1]), min(a[2], b[2]), min(a[3], b[3]))
            return if (box[2] > box[0] && box[3] > box[1]) box else b
        }

        // -------------------------------------------------------------------------------------
        // Links
        // -------------------------------------------------------------------------------------

        fun links(page: Page): List<PdfLink> {
            val found = ArrayList<PdfLink>()
            val annotations = resolve(page.dict["Annots"]) as? List<*> ?: return found
            for (item in annotations.take(MAX_ANNOTATIONS)) {
                val annotation = resolve(item) as? Map<*, *> ?: continue
                if ((resolve(annotation["Subtype"]) as? Name)?.name != "Link") continue
                val rect = box(annotation["Rect"]) ?: continue
                val boxes = listOf(onPage(page, rect))
                val dest = annotation["Dest"]
                if (dest != null) {
                    target(dest, 0)?.let { found.add(PdfLink.ToPage(boxes, it)) }
                    continue
                }
                val action = resolve(annotation["A"]) as? Map<*, *> ?: continue
                when ((resolve(action["S"]) as? Name)?.name) {
                    "GoTo" -> target(action["D"], 0)?.let { found.add(PdfLink.ToPage(boxes, it)) }
                    "URI" -> (resolve(action["URI"]) as? Text)?.let { found.add(PdfLink.ToAddress(boxes, it.bytes.decodeToString().trim())) }
                }
            }
            return found
        }

        // A box in the page's space (points from the bottom left of the media) on the page as
        // shown: from the crop box's top left, turned clockwise by /Rotate.
        private fun onPage(page: Page, rect: FloatArray): Rect {
            val box = page.box
            val w = box[2] - box[0]
            val h = box[3] - box[1]
            val u0 = rect[0] - box[0]
            val u1 = rect[2] - box[0]
            val v0 = box[3] - rect[3]
            val v1 = box[3] - rect[1]
            return when (page.rotate) {
                90 -> Rect(h - v1, u0, v1 - v0, u1 - u0)
                180 -> Rect(w - u1, h - v1, u1 - u0, v1 - v0)
                270 -> Rect(v0, w - u1, v1 - v0, u1 - u0)
                else -> Rect(u0, v0, u1 - u0, v1 - v0)
            }
        }

        /** The page (from 0) a destination leads to: an array, a name, or a dictionary with one. */
        private fun target(value: Any?, depth: Int): Int? {
            if (depth > 8) return null
            return when (val v = resolve(value)) {
                is List<*> -> when (val first = v.firstOrNull()) {
                    is Ref -> pageOf[first.number]
                    // A page's number in place of a reference: meant for other documents, written
                    // for this one by some tools; PDF readers take it.
                    is Number -> first.toInt().takeIf { it in pages.indices }
                    else -> null
                }
                is Map<*, *> -> target(v["D"], depth + 1)
                is Name -> named(Text(v.name.encodeLatin1()))?.let { target(it, depth + 1) }
                is Text -> named(v)?.let { target(it, depth + 1) }
                else -> null
            }
        }

        // A named destination: in the /Dests name tree of the catalog's /Names (PDF 1.2 on), or
        // in the catalog's /Dests dictionary (PDF 1.1). Either kind of name is looked up in both.
        private fun named(key: Text): Any? {
            val names = resolve(catalog["Names"]) as? Map<*, *>
            val tree = names?.get("Dests")
            if (tree != null) {
                (lookUp(tree, key.bytes, 0, true, HashSet()) ?: lookUp(tree, key.bytes, 0, false, HashSet()))?.let { return it }
            }
            val dests = resolve(catalog["Dests"]) as? Map<*, *> ?: return null
            return dests[key.latin1]
        }

        // A name tree, guided by each node's /Limits; [guided] off reads every node, for trees
        // whose limits are wrong. A node is read once ([visited], by its object's number): one
        // that names itself as its kids, twice, would be read 2^64 times before the depth ends it.
        private fun lookUp(node: Any?, key: ByteArray, depth: Int, guided: Boolean, visited: HashSet<Int>): Any? {
            if (depth > MAX_DEPTH) return null
            if (node is Ref && !visited.add(node.number)) return null
            val dict = resolve(node) as? Map<*, *> ?: return null
            (resolve(dict["Names"]) as? List<*>)?.let { pairs ->
                var i = 0
                while (i + 1 < pairs.size) {
                    val name = resolve(pairs[i]) as? Text
                    if (name != null && name.bytes.contentEquals(key)) return pairs[i + 1]
                    i += 2
                }
            }
            val kids = resolve(dict["Kids"]) as? List<*> ?: return null
            for (kid in kids) {
                if (guided) {
                    val limits = (resolve(kid) as? Map<*, *>)?.let { resolve(it["Limits"]) as? List<*> }
                    val low = limits?.getOrNull(0)?.let { resolve(it) as? Text }
                    val high = limits?.getOrNull(1)?.let { resolve(it) as? Text }
                    if (low != null && high != null && (compare(key, low.bytes) < 0 || compare(key, high.bytes) > 0)) continue
                }
                lookUp(kid, key, depth + 1, guided, visited)?.let { return it }
            }
            return null
        }
    }

    private companion object {
        const val BLOCK = 64 * 1024
        const val MAX_DEPTH = 64
        const val MAX_SECTIONS = 256
        const val MAX_OBJECTS = 10_000_000L
        const val MAX_STREAM = 64L * 1024 * 1024
        const val MAX_ANNOTATIONS = 4000

        fun isSpace(c: Int): Boolean = c == 0 || c == 9 || c == 10 || c == 12 || c == 13 || c == 32

        fun isDelimiter(c: Int): Boolean =
            c == '('.code || c == ')'.code || c == '<'.code || c == '>'.code || c == '['.code || c == ']'.code ||
                c == '{'.code || c == '}'.code || c == '/'.code || c == '%'.code

        fun isDigit(c: Int): Boolean = c in '0'.code..'9'.code

        fun hexValue(c: Int): Int = when (c) {
            in '0'.code..'9'.code -> c - '0'.code
            in 'a'.code..'f'.code -> c - 'a'.code + 10
            in 'A'.code..'F'.code -> c - 'A'.code + 10
            else -> -1
        }

        fun compare(a: ByteArray, b: ByteArray): Int {
            for (i in 0 until min(a.size, b.size)) {
                val d = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
                if (d != 0) return d
            }
            return a.size - b.size
        }

        fun String.encodeLatin1(): ByteArray = ByteArray(length) { this[it].code.toByte() }
    }
}
