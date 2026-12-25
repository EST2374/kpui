package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.ColumnAlign
import dev.kpui.editor.model.MarkdownTokenizer
import dev.kpui.editor.model.NoteKind
import dev.kpui.editor.model.PageBlock
import dev.kpui.editor.model.PagePicture
import dev.kpui.editor.model.PageStyle
import dev.kpui.editor.model.PageText
import dev.kpui.editor.model.PathText
import dev.kpui.editor.model.PictureFile
import dev.kpui.editor.model.PlainTokenizer
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.TextPage
import dev.kpui.editor.model.TokenKind
import dev.kpui.editor.model.Tokens
import dev.kpui.editor.model.onlyPictures
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

/**
 * A [TextPage] as it is read: Markdown and AsciiDoc without their marks, in a column as wide as
 * reads well. A link leads to its heading, its file ([onOpenFile]) or the web ([onOpenUrl]), a
 * task is ticked in the text ([onTick]), and pictures are read from the project; those of the
 * web stay their description, since nothing is loaded from there unasked.
 */
internal class TextPageView(private val fs: ProjectFs?) : View() {
    /** What is shown; `null` shows nothing. */
    var page: TextPage? by state(null)

    /** The path of the file the page is of, which its links and pictures start from. */
    var path: String? = null
        set(value) {
            if (field == value) return
            field = value
            pictures.clear()
            folded.clear()
        }

    /** The size of the running text; headings and code go with it. */
    var fontSize: Float by state(15f)

    /** Opens a file of the project that a link leads to, at the place named behind its `#`, if any. */
    var onOpenFile: ((path: String, anchor: String?) -> Unit)? by state(null)

    /** Opens an address of the web; without it such links are only text. */
    var onOpenUrl: ((url: String) -> Unit)? by state(null)

    /** Ticks the task on a line of the file or takes the tick away; without it the boxes only show. */
    var onTick: ((line: Int) -> Unit)? by state(null)

    /** The keyboard on the page, which scrolls it. */
    val focus = FocusHandle()

    /** Called when it comes there. */
    var onFocus: (() -> Unit)? = null

    /** What a screen reader calls the page. */
    var name: String by state("")

    private val list = ListHandle()
    private var width: Float by state(0f)
    private var height = 0f

    // The pictures that were read, by their path; `null` for one that cannot be shown.
    private val pictures = HashMap<String, Picture?>()
    private var picturesRead: Int by state(0)

    // The large tables that are shown to their end.
    private val folded = HashSet<Int>()
    private val tokens = Tokens()

    /** Puts what line [line] of the file became to the top. */
    fun showLine(line: Int) {
        val shown = page ?: return
        list.scrollToItem(shown.blockAt(line))
    }

    /** Scrolls only as far as it takes to see what line [line] became. */
    fun revealLine(line: Int) {
        val shown = page ?: return
        list.revealItem(shown.blockAt(line))
    }

    /** Scrolls to the end. */
    fun showEnd() = list.scrollToEnd()

    /** Goes to the heading that links name [anchor]; false where there is none. */
    fun showAnchor(anchor: String): Boolean {
        val at = page?.find(decoded(anchor)) ?: return false
        list.scrollToItem(at)
        return true
    }

    /** Reads the pictures again when they are shown next, since one of their files changed. */
    fun forgetPictures() {
        if (pictures.isEmpty()) return
        pictures.clear()
        picturesRead++
    }

    override fun render(): Element {
        val shown = page ?: return div { flex1() }
        picturesRead
        val blocks = shown.blocks
        val room = min(width, WIDEST) - 2 * MARGIN
        return div {
            id("page")
            col(); flex1(); minH(0.px); minW(0.px); bg(theme.palette.window)
            trackFocus(focus)
            label("$name as a page")
            onFocusChange { if (it) onFocus?.invoke() }
            onSizeChange { width = it.width; height = it.height }
            onMouseDown { event -> focus.focus(); event.propagate() }
            onKeyDown { event ->
                val m = event.modifiers
                when (event.key.takeIf { !m.primary && !m.alt }) {
                    "down" -> scroll(40f)
                    "up" -> scroll(-40f)
                    "pagedown" -> scroll(height * 0.9f)
                    "pageup" -> scroll(-height * 0.9f)
                    " ", "space" -> scroll(if (m.shift) -height * 0.9f else height * 0.9f)
                    "home" -> list.scrollToTop()
                    "end" -> list.scrollToEnd()
                    else -> event.propagate()
                }
            }
            if (blocks.isEmpty()) {
                div { col(); flex1(); center(); text("Nothing to show yet") { textColor(theme.palette.textMuted) } }
                return@div
            }
            // Its own width is not known before the first frame.
            if (width <= 0f) return@div
            list(blocks.size, estimatedHeight = 60.px, handle = list, block = { flex1(); minH(0.px) }) { index ->
                row(); justifyCenter()
                div {
                    col(); w(min(width, WIDEST).px); px(MARGIN.px)
                    pt((if (index == 0) MARGIN else gap(blocks[index - 1], blocks[index])).px)
                    if (index == blocks.size - 1) pb((MARGIN * 2).px)
                    block(this, blocks[index], room, theme.palette.text)
                }
            }
        }
    }

    private fun scroll(by: Float) = list.scrollToItem(list.firstVisibleIndex, list.firstVisibleOffset + by)

    // The room between two blocks: a heading belongs to what comes behind it, items to each other.
    private fun gap(before: PageBlock, block: PageBlock): Float = fontSize * when {
        block is PageBlock.Heading -> if (before is PageBlock.Heading) 0.9f else 1.5f
        // Bullets behind numbers are another list.
        block is PageBlock.Item && before is PageBlock.Item -> if ((block.marker == "•") == (before.marker == "•")) 0.25f else 0.8f
        before is PageBlock.Caption -> 0.35f
        else -> 0.8f
    }

    private fun blocks(box: Div, all: List<PageBlock>, room: Float, color: Color, inItem: Boolean = false) {
        for ((i, block) in all.withIndex()) {
            box.div {
                col()
                // A list in an item is as close to its words as its items are to each other.
                if (i > 0) pt(if (inItem && block is PageBlock.Item && all[i - 1] is PageBlock.Paragraph) (fontSize * 0.25f).px else gap(all[i - 1], block).px)
                block(this, block, room, color)
            }
        }
    }

    private fun block(box: Div, block: PageBlock, room: Float, color: Color) {
        val palette = theme.palette
        when (block) {
            is PageBlock.Heading -> box.div {
                col()
                val size = fontSize * HEADINGS[block.level - 1]
                words(this, block.text, size, if (block.level > 5) palette.textMuted else color, heading = true)
                if (block.level <= 2) div { mt((fontSize * 0.35f).px); h(1.px); bg(palette.border) }
            }
            is PageBlock.Paragraph -> words(box, block.text, fontSize, color, centered = block.centered)
            is PageBlock.Caption -> words(box, block.text, fontSize * 0.9f, palette.textMuted)
            is PageBlock.Rule -> box.div { my((fontSize * 0.4f).px); h(1.px); bg(palette.borderStrong) }
            is PageBlock.Item -> item(box, block, room, color)
            is PageBlock.Term -> box.div {
                col(); gap((fontSize * 0.2f).px)
                words(this, block.text, fontSize, color, heading = true)
                if (block.blocks.isNotEmpty()) div { col(); pl((fontSize * 1.6f).px); blocks(this, block.blocks, room - fontSize * 1.6f, color) }
            }
            is PageBlock.Quote -> box.div {
                col(); pl(fontSize.px); borderL(2.px); borderColor(palette.borderStrong)
                blocks(this, block.blocks, room - fontSize - 2f, palette.textMuted)
                if (!block.by.isBlank) div { col(); pt((fontSize * 0.4f).px); words(this, block.by.copy(text = block.by.text), fontSize * 0.9f, palette.textMuted) }
            }
            is PageBlock.Note -> note(box, block, room, color)
            is PageBlock.Box -> box.div {
                col(); p((fontSize * 0.9f).px); rounded(6.px); bg(palette.surface); border(1.px, palette.border)
                blocks(this, block.blocks, room - 1.8f * fontSize - 2f, color)
            }
            is PageBlock.Code -> code(box, block)
            is PageBlock.Table -> table(box, block, room, color)
            is PageBlock.Pictures -> box.div {
                row(); wrap(); gap((fontSize * 0.4f).px); itemsEnd()
                if (block.centered) justifyCenter()
                for (picture in block.pictures) picture(this, picture, room)
            }
        }
    }

    private fun item(box: Div, item: PageBlock.Item, room: Float, color: Color) {
        val palette = theme.palette
        val bullet = item.marker == "•"
        // Long numbers take the room they need, short ones line up.
        val side = max(1.6f, if (bullet) 0f else 0.62f * item.marker.length + 0.5f) * fontSize
        box.div {
            row(); itemsStart()
            val checked = item.checked
            val high = fontSize * LINE
            if (checked != null) {
                val tick = onTick
                div {
                    w(side.px); h(high.px); shrink0(); row(); itemsCenter()
                    checkbox(checked, enabled = tick != null, style = { id("tick:${item.line}"); label(if (checked) "Done" else "Not done") }) { tick?.invoke(item.line) }
                }
            } else if (bullet) div {
                w(side.px); h(high.px); shrink0(); row(); itemsCenter(); pl((fontSize * 0.45f).px)
                div { w((fontSize * 0.36f).px); h((fontSize * 0.36f).px); roundedFull(); bg(palette.textMuted) }
            } else div {
                w(side.px); shrink0(); pr((fontSize * 0.5f).px)
                text(item.marker) { singleLine(); textEnd(); textSize(fontSize.px); lineHeight(LINE); textColor(palette.textMuted) }
            }
            div { col(); flex1(); minW(0.px); blocks(this, item.blocks, room - side, color, inItem = true) }
        }
    }

    private fun note(box: Div, note: PageBlock.Note, room: Float, color: Color) {
        val hue = noteColor(note.kind, CodeColors.forTheme(theme))
        box.div {
            col(); gap((fontSize * 0.35f).px); px((fontSize * 0.9f).px); py((fontSize * 0.7f).px); rounded(6.px)
            bg(hue.withAlpha(0.1f))
            words(this, note.title ?: PageText(note.kind.name), fontSize, hue, heading = true)
            if (note.blocks.isNotEmpty()) div { col(); blocks(this, note.blocks, room - 1.8f * fontSize, color) }
        }
    }

    private fun noteColor(kind: NoteKind, colors: CodeColors): Color = when (kind) {
        NoteKind.Note -> theme.palette.accent
        NoteKind.Tip -> colors.addedName
        NoteKind.Important -> colors.keyword
        NoteKind.Warning -> colors.warning
        NoteKind.Caution -> colors.error
    }

    private fun code(box: Div, code: PageBlock.Code) {
        val palette = theme.palette
        val colors = CodeColors.forTheme(theme)
        val language = MarkdownTokenizer.languageNamed(code.language)
        box.div {
            id("code:${code.line}")
            // Long lines scroll sideways, as in the editor.
            col(); itemsStart(); overflowXScroll(); px((fontSize * 0.9f).px); py((fontSize * 0.7f).px); rounded(6.px); bg(palette.surface)
            fontFamily("monospace"); textSize((fontSize * 0.88f).px); textColor(colors.text)
            var state = 0
            var at = 0
            var lines = 0
            val text = code.text
            while (at <= text.length) {
                if (language === PlainTokenizer || lines == MOST_LINES) {
                    text(text.substring(at).ifEmpty { " " }) { lineHeight(LINE) }
                    break
                }
                val end = text.indexOf('\n', at).let { if (it < 0) text.length else it }
                val line = text.substring(at, end)
                state = language.tokenize(line, state, tokens)
                text(line.ifEmpty { " " }) {
                    singleLine(); lineHeight(LINE)
                    for (i in 0 until tokens.count) {
                        val kind = tokens.kind(i)
                        if (kind == TokenKind.Whitespace) continue
                        val color = colors.of(kind)
                        if (color != colors.text) span(tokens.start(i), tokens.end(i)) { textColor(color) }
                    }
                }
                at = end + 1
                lines++
            }
        }
    }

    private fun table(box: Div, table: PageBlock.Table, room: Float, color: Color) {
        val palette = theme.palette
        val count = max(table.header.size, table.rows.maxOfOrNull { it.size } ?: 0)
        if (count == 0) return
        // Each column is as wide as its longest cell up to a limit, and gives way down to a
        // word's width: the same numbers in every row, so that they stay under each other.
        val longest = IntArray(count)
        val looked = min(table.rows.size, MOST_ROWS)
        for (r in -1 until looked) (if (r < 0) table.header else table.rows[r]).forEachIndexed { c, cell -> longest[c] = max(longest[c], cell.text.length) }
        val pad = fontSize * 1.4f
        // Pictures share the room there is.
        val seen = BooleanArray(count)
        for (r in 0 until looked) table.rows[r].forEachIndexed { c, cell -> if (onlyPictures(cell) != null) seen[c] = true }
        val each = room / count
        val wide = FloatArray(count) { if (seen[it]) max(each, 80f) else longest[it].coerceIn(2, 48) * fontSize * 0.56f + pad }
        val narrow = FloatArray(count) { longest[it].coerceIn(2, 12) * fontSize * 0.56f + pad }
        val whole = table.line in folded
        val rows = if (whole) table.rows.size else looked
        box.div {
            id("table:${table.line}")
            col(); itemsStart(); overflowXScroll()
            div {
                col(); shrink0(); maxW(max(room, narrow.sum() + 2f).px); rounded(6.px); border(1.px, palette.border); overflowHidden()
                for (r in -1 until rows) {
                    val cells = if (r < 0) table.header else table.rows[r]
                    if (cells.isEmpty()) continue
                    div {
                        row()
                        if (r < 0) bg(palette.surface) else if (r > 0 || table.header.isNotEmpty()) { borderT(1.px); borderColor(palette.border) }
                        for (c in 0 until count) div {
                            col(); w(wide[c].px); minW(narrow[c].px); px((pad / 2f).px); py((fontSize * 0.35f).px)
                            val pictures = if (seen[c]) onlyPictures(cells.getOrElse(c) { PageText.Empty }) else null
                            if (pictures != null) for (picture in pictures) picture(this, picture, wide[c] - pad)
                            else words(this, cells.getOrElse(c) { PageText.Empty }, fontSize * 0.95f, color, heading = r < 0, align = table.align.getOrElse(c) { ColumnAlign.Start })
                        }
                    }
                }
            }
            if (rows < table.rows.size) button("Show ${table.rows.size - rows} more rows", ButtonVariant.Ghost) {
                id("rows:${table.line}")
                onClick {
                    folded += table.line
                    this@TextPageView.notify()
                }
            }
        }
    }

    private fun picture(box: Div, picture: PagePicture, room: Float) {
        val palette = theme.palette
        val address = picture.link ?: picture.source
        val at = placeOf(picture.source)
        val shown = if (at == null) null else pictureAt(at)
        box.div {
            col(); shrink0(); maxW(room.px)
            if (picture.link != null || shown == null) links(this, address)
            if (shown != null) {
                var wide = (picture.width ?: shown.width).toFloat()
                if (wide > room) wide = max(room, 1f)
                role(Role.Image); label(picture.alt)
                shown.addTo(this, wide, wide * shown.height / shown.width)
            } else {
                // What it shows, in place of what cannot be shown.
                px((fontSize * 0.5f).px); py((fontSize * 0.15f).px); rounded(4.px); border(1.px, palette.border)
                text(picture.alt.ifBlank { picture.source.substringAfterLast('/') }) { textSize((fontSize * 0.85f).px); lineHeight(LINE); textColor(palette.textMuted); maxLines(1); ellipsis() }
            }
        }
    }

    private fun links(box: Div, address: String) {
        val open = opener(address) ?: return
        box.cursorPointer()
        box.tooltip(address)
        box.onClick { open() }
    }

    // Reads the picture at [at] the first time it is asked for, and shows the page again once it is there.
    private fun pictureAt(at: String): Picture? {
        if (at in pictures) return pictures[at]
        val files = fs ?: return null
        pictures[at] = null
        launch {
            val read = try {
                withContext(Dispatchers.Default) { Picture.read(files, at) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                null
            }
            if (read != null) {
                pictures[at] = read
                picturesRead++
            }
        }
        return null
    }

    // Where a picture or a file that the page names is; `null` for the web and for one that nothing tells the place of.
    private fun placeOf(source: String): String? {
        val here = path ?: return null
        if (source.isEmpty() || SCHEME.containsMatchIn(source)) return null
        val bare = decoded(source.substringBefore('#').substringBefore('?'))
        if (bare.isEmpty() || !PathText.isAbsolute(here)) return null
        if (PathText.isAbsolute(bare)) return PathText.normalize(bare)
        return PathText.normalize(PathText.child(PathText.parent(here) ?: return null, bare))
    }

    // What a click on a link to [address] does, or null where it leads nowhere.
    private fun opener(address: String): (() -> Unit)? {
        if (address.startsWith("#")) return { showAnchor(address.drop(1)) }
        if (SCHEME.containsMatchIn(address)) {
            // Nothing else is handed to the system: a file could hold any command there.
            val browse = onOpenUrl ?: return null
            val known = address.startsWith("https://", ignoreCase = true) || address.startsWith("http://", ignoreCase = true) || address.startsWith("mailto:", ignoreCase = true)
            return if (known) { { browse(address) } } else null
        }
        val open = onOpenFile ?: return null
        val place = placeOf(address) ?: return null
        val anchor = address.substringAfter('#', "").ifEmpty { null }
        if (place == path && anchor != null) return { showAnchor(anchor) }
        return { open(place, anchor) }
    }

    private fun words(
        box: Div, text: PageText, size: Float, color: Color, heading: Boolean = false, centered: Boolean = false, align: ColumnAlign = ColumnAlign.Start,
    ) {
        val palette = theme.palette
        box.text(text.text.ifEmpty { " " }) {
            textSize(size.px); lineHeight(if (heading) 1.3f else LINE); textColor(color)
            if (heading) semibold()
            if (centered || align == ColumnAlign.Center) textCenter() else if (align == ColumnAlign.End) textEnd()
            for ((index, span) in text.spans.withIndex()) {
                if (span.end > text.text.length) continue
                span(span.start, span.end) {
                    when (span.style) {
                        PageStyle.Bold -> semibold()
                        PageStyle.Italic -> italic()
                        PageStyle.Strike -> lineThrough()
                        PageStyle.Highlight -> bg(palette.accent.withAlpha(0.2f))
                        PageStyle.Code -> { fontFamily("monospace"); bg(palette.text.withAlpha(0.08f)) }
                        PageStyle.Link, PageStyle.Picture -> {
                            val target = span.target.orEmpty()
                            val open = opener(target)
                            // One that leads nowhere here looks like the text it is.
                            if (open != null) {
                                textColor(palette.accent)
                                id("link$index:$target")
                                hover { underline() }
                                onClick { open() }
                            }
                        }
                    }
                }
            }
        }
    }

    private companion object {
        /** How wide the column is at most: longer lines are hard to follow back to their start. */
        const val WIDEST = 820f
        const val MARGIN = 24f
        const val LINE = 1.5f

        /** How many lines of a piece of code are coloured, and how many rows a table shows at first: they are built whole when they come into view. */
        const val MOST_LINES = 600
        const val MOST_ROWS = 200

        val HEADINGS = floatArrayOf(1.9f, 1.5f, 1.25f, 1.1f, 1f, 0.95f)

        // `https:`, `mailto:`, `data:`; a single letter is a drive.
        val SCHEME = Regex("^(?:[A-Za-z][A-Za-z0-9+.-]+:|//)")

        // `%20` and the like as the characters they stand for.
        fun decoded(text: String): String {
            if ('%' !in text) return text
            val bytes = ArrayList<Byte>()
            var i = 0
            while (i < text.length) {
                val code = if (text[i] == '%' && i + 2 < text.length) text.substring(i + 1, i + 3).toIntOrNull(16) else null
                if (code != null) { bytes.add(code.toByte()); i += 3 } else {
                    val end = if (text[i].isHighSurrogate() && i + 1 < text.length) i + 2 else i + 1
                    for (byte in text.substring(i, end).encodeToByteArray()) bytes.add(byte)
                    i = end
                }
            }
            return bytes.toByteArray().decodeToString()
        }
    }
}
