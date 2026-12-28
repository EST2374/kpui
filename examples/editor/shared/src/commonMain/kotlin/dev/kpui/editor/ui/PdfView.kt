package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.WebAddresses
import dev.kpui.editor.model.fileSize
import dev.kpui.editor.pdf.PdfDocument
import dev.kpui.editor.pdf.PdfText
import dev.kpui.editor.pdf.Pdfs
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** A PDF file that was read, for a [PdfView]. */
internal class PdfFile private constructor(val document: PdfDocument, private val bytes: Int, private val mark: Int) {
    /** How many pages it has and how large it is. */
    val facts: String get() = (if (document.pages.size == 1) "1 page" else "${document.pages.size} pages") + " · ${fileSize(bytes.toLong())}"

    /** Whether [other] was read from a file with the same in it. */
    fun isSameAs(other: PdfFile): Boolean = bytes == other.bytes && mark == other.mark

    companion object {
        /**
         * Reads the file at [path]; `null` when it is text in spite of its name, as one is that
         * Git LFS has not fetched. Throws with what the user is told when it cannot be shown.
         */
        suspend fun read(files: ProjectFs, path: String, pdfs: Pdfs?): PdfFile? {
            val bytes = files.readBytes(path, Pdfs.MAX_BYTES)
            if (bytes.size < SHORTEST && 0.toByte() !in bytes && !bytes.decodeToString().contains("%PDF-")) return null
            if (pdfs == null) throw IllegalStateException("PDF files cannot be shown here.")
            val document = pdfs.open(bytes)
            if (document.pages.isEmpty()) {
                document.close()
                throw IllegalStateException("The file has no pages.")
            }
            return PdfFile(document, bytes.size, bytes.contentHashCode())
        }

        // What Git LFS writes in a file's place is shorter, and no PDF is.
        private const val SHORTEST = 1024
    }
}

/**
 * The pages of a PDF file under each other, in place of a file's code. They are drawn when they
 * come into view and in the size they are shown in, at first as wide as the view. The buttons
 * over them, Ctrl with the wheel, two fingers and the keys `+`, `-` and `0` make them larger and
 * smaller.
 */
internal class PdfView : View() {
    private var file: PdfFile? by state(null)
    private var name: String by state("")

    // How large a point is shown, or null for as large as lets the pages be seen in their width.
    private var chosen: Float? by state(null)
    private var width: Float by state(0f)
    private var height = 0f
    private val list = ListHandle()
    private val sideways = ScrollHandle()

    /** Whether the keyboard is in the pages, and what puts it there. */
    val focus = FocusHandle()

    /** Called when it comes there. */
    var onFocus: (() -> Unit)? = null

    /** Shows [next], the file [name]. One that is made anew stays at the page that was looked at. */
    fun show(next: PdfFile, name: String) {
        if (this.name != name) {
            chosen = null
            list.scrollToTop()
        }
        val isAnew = this.name == name
        file?.document?.close()
        forgetText()
        file = next
        this.name = name
        if (findOpen && next.document.tellsText) search(jump = !isAnew) else findOpen = false
    }

    /** Lets go of the file. */
    fun letGo() {
        file?.document?.close()
        forgetText()
        findOpen = false
        file = null
    }

    // -----------------------------------------------------------------------------------------
    // What the pages say
    // -----------------------------------------------------------------------------------------

    /** Opens a web address in the text, or `null` where nothing can. */
    var onOpenUrl: ((url: String) -> Unit)? = null

    // The text of the pages that were asked for so far, and the reading of others, by the number
    // of their dozen.
    private val texts = HashMap<Int, PdfText>()
    private val readings = HashMap<Int, Job>()

    // How many pages were read, for what is marked on them.
    private var known by state(0)

    /** A place in the text: an offset in that of a page. */
    private data class Spot(val page: Int, val offset: Int) : Comparable<Spot> {
        override fun compareTo(other: Spot): Int = compareValuesBy(this, other, Spot::page, Spot::offset)
    }

    // What is selected, from where the button was pressed to where it is; a double click takes words.
    private var anchor: Spot? by state(null)
    private var head: Spot? by state(null)
    private var pressed: Point? = null
    private var selecting: Job? = null

    private fun forgetText() {
        searching?.cancel()
        selecting?.cancel()
        for (reading in readings.values) reading.cancel()
        readings.clear()
        texts.clear()
        matches.clear()
        current = -1
        anchor = null
        head = null
    }

    // The text of [page], which is read with that of the pages around it.
    private suspend fun textOf(page: Int): PdfText? {
        texts[page]?.let { return it }
        val document = file?.document ?: return null
        val dozen = page / DOZEN
        readings.getOrPut(dozen) {
            launch {
                val pages = dozen * DOZEN..min(document.pages.size - 1, dozen * DOZEN + DOZEN - 1)
                val read = withContext(Dispatchers.Default) { document.text(pages) }
                if (file?.document === document) for ((i, text) in read.withIndex()) texts[pages.first + i] = text
                known = texts.size
            }
        }.join()
        return texts[page]
    }

    // Where on which page a point of the view is, the nearest page to it.
    private fun pageAt(x: Float, y: Float): Pair<Int, Point>? {
        val pages = file?.document?.pages ?: return null
        val at = zoom
        var page = list.firstVisibleIndex
        var below = y + list.firstVisibleOffset
        while (page > 0 && below < 0f) below += pages[--page].height * at + MARGIN
        while (page < pages.size - 1 && below > pages[page].height * at + MARGIN) below -= pages[page++].height * at + MARGIN
        val wide = max(width, pages.maxOf { it.width } * at + 2 * MARGIN)
        val left = (wide - pages[page].width * at) / 2f - sideways.scrollX
        return page to Point((x - left) / at, (below - MARGIN) / at)
    }

    private fun press(event: MouseEvent) {
        val (page, point) = pageAt(event.position.x - event.bounds.x, event.position.y - event.bounds.y) ?: return
        pressed = event.position
        selecting?.cancel()
        selecting = launch {
            val text = textOf(page) ?: return@launch
            if (event.clickCount >= 2) {
                val word = text.wordAt(point.x, point.y) ?: return@launch
                anchor = Spot(page, word.first)
                head = Spot(page, word.last + 1)
                return@launch
            }
            val offset = max(0, text.offsetAt(point.x, point.y))
            if (!event.modifiers.shift || anchor == null) anchor = Spot(page, offset)
            head = Spot(page, offset)
        }
    }

    private fun drag(event: MouseEvent) {
        val from = pressed ?: return
        if (event.clickCount >= 2 || abs(event.position.x - from.x) + abs(event.position.y - from.y) < SLOP) return
        val y = event.position.y - event.bounds.y
        // Beyond the upper or the lower edge the pages come along.
        if (y < 0f) scroll(y) else if (y > height) scroll(y - height)
        val (page, point) = pageAt(event.position.x - event.bounds.x, y) ?: return
        val before = selecting
        selecting = launch {
            // Where it began is known first.
            before?.join()
            val text = textOf(page) ?: return@launch
            if (anchor != null) head = Spot(page, max(0, text.offsetAt(point.x, point.y)))
        }
    }

    // A click that selected nothing opens the web address it is on.
    private fun release(event: MouseEvent) {
        val from = pressed ?: return
        pressed = null
        val open = onOpenUrl ?: return
        if (event.clickCount != 1 || abs(event.position.x - from.x) + abs(event.position.y - from.y) >= SLOP) return
        val (page, point) = pageAt(event.position.x - event.bounds.x, event.position.y - event.bounds.y) ?: return
        launch {
            val text = textOf(page) ?: return@launch
            val word = text.wordAt(point.x, point.y) ?: return@launch
            WebAddresses.find(text.text.substring(word)).firstOrNull()?.let { open(it.url) }
        }
    }

    // What is selected, from the front to the back, or null.
    private fun selected(): Pair<Spot, Spot>? {
        val a = anchor ?: return null
        val b = head ?: return null
        return if (a == b) null else if (a < b) a to b else b to a
    }

    private fun copy(window: Window) {
        val (from, to) = selected() ?: return
        launch {
            // Of the pages in between nobody may have read any.
            val parts = (from.page..to.page).map { page ->
                val text = textOf(page)?.text.orEmpty()
                text.substring(if (page == from.page) min(from.offset, text.length) else 0, if (page == to.page) min(to.offset, text.length) else text.length)
            }
            window.clipboardText = parts.joinToString("\n\n")
        }
    }

    // -----------------------------------------------------------------------------------------
    // Finding
    // -----------------------------------------------------------------------------------------

    /** Whether the field to search in is open. */
    var findOpen: Boolean by state(false)
        private set

    private var findText by state("")

    private class Match(val page: Int, val range: IntRange)

    // What was found, in the order of the pages, and the one that is shown.
    private val matches = ArrayList<Match>()
    private var current by state(-1)
    private var found by state(0)
    private var isSearching by state(false)
    private var searching: Job? = null

    private val findField = FocusHandle()

    /** Opens the field, with the selected text to look for. */
    fun openFind() {
        if (file?.document?.tellsText != true) return
        val (from, to) = selected() ?: (null to null)
        if (from != null && to != null && from.page == to.page) {
            val text = texts[from.page]?.text?.substring(from.offset, to.offset).orEmpty()
            if (text.length <= LONGEST_SEARCH) findText = text.replace('\n', ' ')
        }
        if (findOpen) findField.focusAnew()
        findOpen = true
        search()
    }

    private fun closeFind() {
        findOpen = false
        searching?.cancel()
        matches.clear()
        found = 0
        current = -1
        focus.focus()
    }

    // Reads the pages from the one that is looked at, then those before it, and goes to the first
    // place it finds unless [jump] is false.
    private fun search(jump: Boolean = true) {
        searching?.cancel()
        matches.clear()
        found = 0
        current = -1
        val asked = findText
        val count = file?.document?.pages?.size ?: return
        isSearching = asked.isNotBlank()
        if (!isSearching) return
        val first = list.firstVisibleIndex.coerceIn(0, count - 1)
        searching = launch {
            // The next letter is on its way.
            delay(SEARCH_WAITS)
            for (step in 0 until count) {
                val page = (first + step) % count
                val text = textOf(page) ?: break
                val here = if (text.text.isEmpty()) emptyList() else withContext(Dispatchers.Default) { text.find(asked) }
                if (here.isEmpty()) continue
                // The pages before the first one go in front of the others.
                val at = if (page >= first) matches.size else matches.indexOfFirst { it.page > page }.let { if (it < 0) matches.size else it }
                matches.addAll(at, here.map { Match(page, it) })
                if (current >= at) current += here.size
                found = matches.size
                if (current < 0) {
                    current = at
                    if (jump) reveal(matches[at])
                }
                if (found >= MOST_MATCHES) break
            }
            isSearching = false
        }
    }

    private fun findNext(forward: Boolean) {
        if (matches.isEmpty()) return
        current = (current + if (forward) 1 else matches.size - 1) % matches.size
        reveal(matches[current])
    }

    // Brings [match] into view, a third of the way down, unless it is there.
    private fun reveal(match: Match) {
        val pages = file?.document?.pages ?: return
        val place = texts[match.page]?.places(match.range.first, match.range.last + 1)?.firstOrNull() ?: return
        val at = zoom
        var y = MARGIN + place.y * at - list.firstVisibleOffset
        val firstPage = list.firstVisibleIndex
        for (page in min(firstPage, match.page) until max(firstPage, match.page)) y += (pages[page].height * at + MARGIN) * if (match.page > firstPage) 1f else -1f
        if (y < UNDER_FIND || y + place.height * at > height) {
            var page = match.page
            var offset = MARGIN + place.y * at - height / 3f
            while (offset < 0f && page > 0) offset += pages[--page].height * at + MARGIN
            list.scrollToItem(page, max(0f, offset))
        }
        val wide = max(width, pages.maxOf { it.width } * at + 2 * MARGIN)
        val left = (wide - pages[match.page].width * at) / 2f + place.x * at
        if (left < sideways.scrollX || left + place.width * at > sideways.scrollX + width) sideways.scrollTo(max(0f, left - width / 3f), 0f)
    }

    // Over the paper of a page: what is selected and what was found.
    private fun marks(box: Div, page: Int, at: Float) {
        val chosen = selected()?.takeIf { page in it.first.page..it.second.page }
        val first = matches.binarySearchBy(page) { it.page }
        if (chosen == null && first < 0) return
        val text = texts[page]
        if (text == null) {
            // Between the two ends of what is selected; `known` changes when it is there.
            if (known >= 0) launch { textOf(page) }
            return
        }
        val places = ArrayList<Pair<Rect, Color>>()
        if (first >= 0) {
            var i = first
            while (i > 0 && matches[i - 1].page == page) i--
            while (i < matches.size && matches[i].page == page) {
                val range = matches[i].range
                for (place in text.places(range.first, range.last + 1)) places += place to if (i == current) CURRENT else MATCH
                i++
            }
        }
        if (chosen != null) {
            val (from, to) = chosen
            for (place in text.places(if (page == from.page) from.offset else 0, if (page == to.page) to.offset else text.text.length)) places += place to SELECTED
        }
        box.canvas({ absolute(); inset(0.px) }) {
            for ((place, color) in places) quad(Rect(place.x * at - 1f, place.y * at - 1f, place.width * at + 2f, place.height * at + 2f), color, 2f)
        }
    }

    private fun findBar(box: Div) {
        val palette = theme.palette
        box.apply {
            id("pdfFind")
            row(); itemsCenter(); gap(4.px); p(6.px); mr(12.px)
            bg(palette.surface); border(1.px); borderColor(palette.border); rounded(8.px); shadowMd()
            onKeyDown { event ->
                when (event.key) {
                    Keys.Escape -> closeFind()
                    "f3" -> findNext(!event.modifiers.shift)
                    else -> event.propagate()
                }
            }
            textInput(findText, { findText = it; search() }) {
                includeComposition(); trackFocus(findField); selectAllOnFocus(); id("pdf-find-text"); w(180.px); placeholder("Find")
                onSubmit { findNext(forward = true) }
            }
            val count = when {
                findText.isBlank() -> ""
                found == 0 -> if (isSearching) "Searching…" else "No results"
                else -> "${current + 1} of $found" + if (isSearching || found >= MOST_MATCHES) "+" else ""
            }
            text(count) { w(92.px); textCenter(); color(palette.textMuted) }
            button("↑", ButtonVariant.Ghost) { h(26.px); label("Previous"); onClick { findNext(forward = false) } }
            button("↓", ButtonVariant.Ghost) { h(26.px); label("Next"); onClick { findNext(forward = true) } }
            button("×", ButtonVariant.Ghost) { h(26.px); label("Close"); onClick { closeFind() } }
        }
    }

    /** How large a point is shown, 1 for a pixel of the window's. */
    val zoom: Float get() = chosen ?: whole()

    private fun whole(): Float {
        val widest = file?.document?.pages?.maxOf { it.width } ?: return 1f
        // As wide as the view, but no larger than anybody reads.
        return min((width - 2 * MARGIN) / widest, LARGEST_FIT).coerceAtLeast(LEAST)
    }

    // Where it is to be scrolled to with the next paint: a wheel can turn more than once before.
    private var goingTo = -1
    private var goingOffset = 0f
    private var goingX = 0f

    /** Shows the pages [to] times as large as they are, and keeps what is at ([x], [y]) in the view there. */
    private fun zoomTo(to: Float, x: Float = width / 2f, y: Float = height / 2f) {
        val from = zoom
        chosen = to.coerceIn(min(LEAST, from), max(from, most()))
        keep(from, x, y)
    }

    private fun most(): Float = min(MOST, LARGEST / (file?.document?.pages?.maxOf { max(it.width, it.height) } ?: 1f))

    private fun fit() {
        val from = zoom
        chosen = null
        keep(from, width / 2f, 0f)
    }

    // The view has another size, and with it the pages, unless someone chose theirs.
    private fun resized(size: Size) {
        val from = zoom
        val first = width <= 0f
        width = size.width
        height = size.height
        if (!first && zoom != from) keep(from, width / 2f, 0f)
    }

    // After the pages were shown [from] times as large as they are: what was at (x, y) goes there again.
    private fun keep(from: Float, x: Float, y: Float) {
        val pages = file?.document?.pages ?: return
        val next = zoom
        // The page there, and how far down in it that is.
        var at = if (goingTo >= 0) goingTo else list.firstVisibleIndex
        var below = y + if (goingTo >= 0) goingOffset else list.firstVisibleOffset
        while (at < pages.size - 1 && below > pages[at].height * from + MARGIN) below -= pages[at++].height * from + MARGIN
        // The room over a page does not grow with it.
        var offset = (if (below > MARGIN) (below - MARGIN) / from * next + MARGIN else below) - y
        while (offset < 0f && at > 0) offset += pages[--at].height * next + MARGIN
        val widest = pages.maxOf { it.width }
        fun left(scale: Float) = max(MARGIN, (width - widest * scale) / 2f)
        val seenX = x + if (goingTo >= 0) goingX else sideways.scrollX
        goingX = max(0f, (seenX - left(from)) / from * next + left(next) - x)
        goingTo = at
        goingOffset = max(0f, offset)
        list.scrollToItem(at, goingOffset)
        sideways.scrollTo(goingX, 0f)
    }

    private fun step(larger: Boolean) {
        val now = zoom
        zoomTo(if (larger) STEPS.firstOrNull { it > now * 1.01f } ?: most() else STEPS.lastOrNull { it < now * 0.99f } ?: LEAST)
    }

    private fun scroll(by: Float) = list.scrollToItem(list.firstVisibleIndex, list.firstVisibleOffset + by)

    // A part of a page: all of it, as sharp as it is shown or roughly, or a tile of one that is shown very large.
    private data class PartKey(val document: PdfDocument, val page: Int, val part: Rect, val isRough: Boolean)

    private class PartRequest(override val key: PartKey, private val isTile: Boolean = false) : ImageRequest() {
        override suspend fun load(width: Int, height: Int): Image? {
            // The next turn of the wheel makes other tiles of the page.
            if (isTile) delay(TILE_WAITS)
            val part = key.part
            var w = width
            var h = height
            if (!isTile) {
                // In the page's own shape, however the pixels were rounded.
                val scale = min(max(width / part.width, height / part.height), sqrt((if (key.isRough) ROUGH else MOST_PIXELS) / (part.width * part.height)))
                w = ceil(part.width * scale).toInt().coerceIn(1, MOST_SIDE)
                h = ceil(part.height * scale).toInt().coerceIn(1, MOST_SIDE)
            }
            return withContext(Dispatchers.Default) { key.document.draw(key.page, part, w, h) }
        }
    }

    // Painted, and with that loaded, only where it is seen or [near] that. The list has rows ready
    // beyond its edges, and all of them sharp would push each other out of the memory for pictures.
    private class Seen(private val near: Float) : Div() {
        override fun paint(origin: Point, cx: Window) {
            val bounds = boundsAt(origin, cx)
            if (bounds.x - near < cx.width && bounds.y - near < cx.height && bounds.x + bounds.width + near > 0f && bounds.y + bounds.height + near > 0f) super.paint(origin, cx)
        }
    }

    // The paper of a page, shown [at] times as large as it is.
    private fun paper(box: Div, document: PdfDocument, index: Int, at: Float) {
        val page = document.pages[index]
        val whole = Rect(0f, 0f, page.width, page.height)
        val fine = PartRequest(PartKey(document, index, whole, isRough = false))
        val rough = PartRequest(PartKey(document, index, whole, isRough = true))
        val wide = page.width * at
        val high = page.height * at
        // As it would be on a screen with two pixels for one.
        val isTiled = wide * high * 4f > MOST_PIXELS
        box.div {
            id("page:$index"); role(Role.Image); label("Page ${index + 1}")
            // Paper is white, whatever the editor looks like.
            relative(); w(wide.px); h(high.px); shrink0(); overflowHidden(); bg(Color.White)
            val first = if (isTiled) rough else fine
            val other = if (isTiled) fine else rough
            add(Seen(NEAR).apply {
                absolute(); inset(0.px)
                img(first) {
                    sizeFull(); fit(ObjectFit.Fill)
                    // What was there before a zoom, until this one is.
                    if (Kpui.images.cached(other.key) != null) placeholder(other)
                }
            })
            if (!isTiled) return@div marks(this, index, at)
            var y = 0f
            while (y < high) {
                val tall = min(TILE, high - y)
                var x = 0f
                while (x < wide) {
                    val across = min(TILE, wide - x)
                    add(Seen(0f).apply {
                        absolute(); left(x.px); top(y.px); w(across.px); h(tall.px)
                        img(PartRequest(PartKey(document, index, Rect(x / at, y / at, across / at, tall / at), isRough = false), isTile = true)) { sizeFull(); fit(ObjectFit.Fill) }
                    })
                    x += TILE
                }
                y += TILE
            }
            marks(this, index, at)
        }
    }

    override fun render(): Element {
        val shown = file ?: return div { flex1() }
        val palette = theme.palette
        val pages = shown.document.pages
        val at = zoom
        return div {
            id("pdf")
            col(); flex1(); minH(0.px); minW(0.px); relative()
            trackFocus(focus)
            label("$name, ${shown.facts}")
            onFocusChange { if (it) onFocus?.invoke() }
            onMouseDown { event -> focus.focus(); event.propagate() }
            onKeyDown { event ->
                val m = event.modifiers
                if (m.primary && event.key == "c" && selected() != null) return@onKeyDown copy(event.window)
                if (event.key == "f3" && findOpen) return@onKeyDown findNext(!m.shift)
                if (event.key == Keys.Escape && (findOpen || selected() != null)) {
                    anchor = null
                    if (findOpen) closeFind()
                    return@onKeyDown
                }
                when (event.key.takeIf { !m.primary && !m.alt }) {
                    "+", "=" -> step(larger = true)
                    "-" -> step(larger = false)
                    "0" -> fit()
                    "down" -> scroll(60f)
                    "up" -> scroll(-60f)
                    "pagedown", " ", "space" -> scroll(if (m.shift) -height * 0.9f else height * 0.9f)
                    "pageup" -> scroll(-height * 0.9f)
                    "right" -> list.scrollToItem(min(list.firstVisibleIndex + 1, pages.size - 1))
                    "left" -> list.scrollToItem(if (list.firstVisibleOffset > 1f) list.firstVisibleIndex else max(0, list.firstVisibleIndex - 1))
                    "home" -> list.scrollToTop()
                    "end" -> list.scrollToEnd()
                    else -> event.propagate()
                }
            }
            bar(this, shown)
            div {
                id("pdfPages")
                col(); flex1(); minH(0.px); minW(0.px); overflowXScroll(); bg(palette.window)
                onSizeChange { resized(it) }
                trackScroll(sideways)
                onPinch { event ->
                    if (event.phase == GesturePhase.Move) zoomTo(zoom * event.scale, event.position.x - event.bounds.x, event.position.y - event.bounds.y)
                }
                // A finger scrolls.
                if (shown.document.tellsText) {
                    cursor(Cursor.Text)
                    onMouseDown { event ->
                        if (event.button == MouseButton.Left && event.pointer != PointerKind.Touch) press(event)
                        event.propagate()
                    }
                    onMouseMove { event -> if (event.isDragging && pressed != null) drag(event) else event.propagate() }
                    onMouseUp { event ->
                        release(event)
                        event.propagate()
                    }
                }
                // Its own width is not known before the first frame.
                if (width <= 0f) return@div
                val wide = max(width, pages.maxOf { it.width } * at + 2 * MARGIN)
                // In another size it is another row: the list would go by the height it had.
                val sized = at.toRawBits().toLong() shl 32
                list(pages.size, key = { sized or it.toLong() }, estimatedHeight = (pages[0].height * at + MARGIN).px, handle = list, block = {
                    flex1(); minH(0.px); w(wide.px); shrink0()
                    // Before the list scrolls with it.
                    onScrollWheel(fingers = false) { event ->
                        if (!event.modifiers.primary) return@onScrollWheel event.propagate()
                        zoomTo(zoom * WHEEL.pow(-event.deltaY), event.position.x - event.bounds.x - sideways.scrollX, event.position.y - event.bounds.y)
                    }
                }) { index ->
                    row(); justifyCenter(); pt(MARGIN.px)
                    if (index == pages.size - 1) pb(MARGIN.px)
                    paper(this, shown.document, index, at)
                }
            }
            place(this, pages.size)
        }
    }

    // Which page is looked at. It is painted behind the list and with every scroll, for which nothing is rendered.
    private fun place(box: Div, count: Int) {
        val palette = theme.palette
        val room = this
        box.canvas({ absolute(); right(20.px); bottom(14.px); w((28f + 16f * "$count".length).px); h(24.px); textSize(12.px); textColor(palette.textMuted) }) {
            goingTo = -1
            val pages = file?.document?.pages.orEmpty()
            if (count < 2 || pages.size != count) return@canvas
            // The one in the middle of the view.
            var at = list.firstVisibleIndex
            var below = room.height / 2f + list.firstVisibleOffset
            while (at < count - 1 && below > pages[at].height * zoom + MARGIN) below -= pages[at++].height * zoom + MARGIN
            quad(Rect(0f, 0f, width, height), palette.surface, 12f, 1f, palette.border)
            val says = "${at + 1} / $count"
            val layout = layout(says)
            text(says, (width - layout.width) / 2f, (height - layout.height) / 2f)
        }
    }

    private fun bar(box: Div, shown: PdfFile) {
        val palette = theme.palette
        val phone = windowSizeClass() == SizeClass.Compact
        box.div {
            id("pdfBar")
            row(); itemsCenter(); gap(2.px); h(if (phone) 48.px else 32.px); pl(12.px); pr(6.px); shrink0()
            bg(palette.surface); borderB(1.px); borderColor(palette.border); textSize(12.px)
            text(shown.facts) { flex1(); minW(0.px); maxLines(1); ellipsis(); textColor(palette.textMuted) }
            fun act(key: String, name: String, says: String, on: Boolean = false, press: () -> Unit) = button(name, ButtonVariant.Ghost) {
                id(key); h(if (phone) 44.px else 24.px); minW(if (phone) 44.px else 28.px); px(8.px); shrink0(); label(says); tooltip(says); keepFocus()
                if (on) bg(palette.selection)
                onClick { press() }
            }
            if (shown.document.tellsText) act("find", "Find", "Find in the pages (Ctrl+F)", on = findOpen) { if (findOpen) closeFind() else openFind() }
            act("smaller", "−", "Smaller") { step(larger = false) }
            text("${(zoom * 100f).roundToInt()}%") { w(44.px); shrink0(); textCenter() }
            act("larger", "+", "Larger") { step(larger = true) }
            act("whole", "Fit", "As wide as there is room", on = chosen == null) { fit() }
            popover(findOpen, onClose = { closeFind() }, placement = Placement.BelowEnd, takesFocus = true, dismissible = false, gap = 4f) { findBar(this) }
        }
    }

    private companion object {
        const val MARGIN = 12f
        const val LEAST = 0.1f
        const val MOST = 8f
        const val LARGEST_FIT = 1.6f

        /** How large a side of a page gets. */
        const val LARGEST = 12_000f

        /** How many pixels a page has that is drawn in one piece, and one that shows until its tiles are there. */
        const val MOST_PIXELS = 3_500_000f
        const val ROUGH = 1_000_000f
        const val MOST_SIDE = 8000

        /** How wide and high a tile is, and how many milliseconds it waits before it is drawn. */
        const val TILE = 512f
        const val TILE_WAITS = 60L

        /** How far outside the view a page is drawn already. */
        const val NEAR = 300f

        /** How many pages are read together. */
        const val DOZEN = 12
        const val SLOP = 4f
        const val SEARCH_WAITS = 150L

        /** How much of the pages the field to search in covers. */
        const val UNDER_FIND = 48f
        const val MOST_MATCHES = 5_000
        const val LONGEST_SEARCH = 200

        // On white paper in every theme.
        val SELECTED = Color(0x553B82F6)
        val MATCH = Color(0x66FACC15)
        val CURRENT = Color(0x99FB923C.toInt())
        val STEPS = floatArrayOf(0.1f, 0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f, 4f, 6f, 8f)

        /** How much larger a pixel of the wheel's way makes the pages; a notch is about a fifth. */
        const val WHEEL = 1.002f
    }
}
