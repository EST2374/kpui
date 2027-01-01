package dev.kpui.examples.apps.pdf

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.HEADER
import dev.kpui.examples.apps.FeedbackButton
import dev.kpui.examples.apps.kpuiThemes
import dev.kpui.examples.apps.searchPill
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** The reader's accent: the red a PDF's icon has everywhere. */
private val pdfAccent = rgb(0xBF473D)

/** The reader's light and dark theme, starting in [mode]. The pages stay as their paper is. */
fun pdfThemes(mode: ThemeMode = ThemeMode.System): Themes =
    kpuiThemes(mode, accentLight = pdfAccent, accentDark = rgb(0xE5766C), onAccentDark = rgb(0x2A0906))

/** The reader's own icons, outlines on the 24 unit grid of [AppIcons]. */
internal object PdfIcons {
    const val Document = "M6 3h8l4 4v14H6zM14 3v4h4M9 12h6M9 16h6"
    const val Pages = "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z"
    const val Open = "M3 6.5A1.5 1.5 0 0 1 4.5 5H9l2 2.5h8.5A1.5 1.5 0 0 1 21 9v9.5a1.5 1.5 0 0 1-1.5 1.5h-15A1.5 1.5 0 0 1 3 18.5z"
    const val Up = AppIcons.ChevronUp
    const val Down = AppIcons.ChevronDown
    const val Forward = AppIcons.Chevron
}

/** Where a page of [page]'s shape lies in a box [width] × [height]: as large as fits, in its middle. */
internal fun fitted(page: PdfPage, width: Float, height: Float): Rect {
    if (page.width <= 0f || page.height <= 0f || width <= 0f || height <= 0f) return Rect(0f, 0f, 0f, 0f)
    val scale = min(width / page.width, height / page.height)
    val w = page.width * scale
    val h = page.height * scale
    return Rect((width - w) / 2f, (height - h) / 2f, w, h)
}

/**
 * The PDF reader (APPS-ROADMAP.md, W7): the pages side by side in a pager, each one zoomed
 * with two fingers or a double tap, a bar that says where one is and jumps to a page, all
 * pages small to choose from, and a search that marks what it found on the pages.
 *
 * With [onClose] the reader shows inside another app, which opened a document of its own in it:
 * its bar begins with the way back there.
 */
class PdfView(val model: PdfModel, val themes: Themes = pdfThemes(), private val onClose: (() -> Unit)? = null) : View() {
    // Wishes and bugs, as an issue of the project (Feedback.kt).
    private val feedback = FeedbackButton("PDF reader")

    // How the pages zoomed into are tiled, by page: a grid of pictures as sharp as the zoom
    // over the page's own. Only the pages around the one shown are kept.
    private var details: Map<Int, Tiling> by state(emptyMap())

    // Each page's stage as it was last laid out, which is its size without the zoom: the tiles
    // are laid out on it. Read when a zoom settles, which comes after the page has been
    // painted, and not by `render`.
    private val stages = HashMap<Int, Size>()

    private var password by state("")
    private val overview = ListHandle()

    /**
     * Page [index] settled at [zoom]: lays tiles over it for that zoom, in whole steps so that a
     * little more zoom does not cut the page again. Each tile is drawn at the size it is shown
     * at, so a page is as sharp as the zoom up to [MAX_ZOOM].
     */
    internal fun sharpen(index: Int, zoom: Float) {
        // A hair over a whole zoom is that zoom: fingers that end at 4 end at 4.0000005, where
        // tiles for 5 would be too small to be drawn.
        val detail = if (zoom < 1.2f) 1 else ceil(zoom - 0.01f).toInt().coerceIn(2, MAX_DETAIL)
        val stage = stages[index]
        val tiling = if (detail > 1 && stage != null) Tiling(detail, stage.width, stage.height) else null
        if (details[index] == tiling) return
        val kept = details.filterKeys { it != index && it in model.page - 1..model.page + 1 }
        details = if (tiling != null) kept + (index to tiling) else kept
    }

    /** How a page zoomed into is tiled: for the zoom's whole step [detail], on a stage [width] × [height]. */
    internal data class Tiling(val detail: Int, val width: Float, val height: Float)

    override fun render(): Element = surface(themes) {
        col(); bg(theme.palette.window)
        // A file's first PDF, or what else was dropped, which then says that it is none.
        if (model.takesFiles) onFileDrop { event ->
            (event.files.firstOrNull { it.name.endsWith(".pdf", ignoreCase = true) } ?: event.files.firstOrNull())?.let(model::openFile)
        }
        navHost(model.nav, back = model::back) { screen ->
            when (screen) {
                PdfScreen.Reader -> reader()
                PdfScreen.Pages -> pages()
            }
        }
        jumpDialog()
        leaveDialog()
    }

    // -----------------------------------------------------------------------------------------
    // The reader
    // -----------------------------------------------------------------------------------------

    private fun Div.reader() {
        val status = model.status
        // The page of a document stands still below the bar, which so has no line and no ground
        // (docs/LOOK.md, "The top is the page's"): the paper stands out by itself.
        underTop(bar = {
            val document = (status as? PdfStatus.Open)?.document
            if (document == null) readerBar(null) else themed(forAName(theme)) { readerBar(document) }
        }) { room ->
            pt(room)
            document(status)
        }
    }

    // The last theme [forAName] was asked with, and what it made of it: a new one would be another theme.
    private var named: Pair<Theme, Theme>? = null

    /** [theme] for a bar with a file's name, which is longer than an app's and wanted whole beside the buttons. */
    private fun forAName(theme: Theme): Theme {
        named?.let { (from, made) -> if (from === theme) return made }
        return theme.styled { rule("topbar.title") { textSize(16.px) } }.also { named = theme to it }
    }

    private fun Div.document(status: PdfStatus) {
        when (status) {
            PdfStatus.Empty -> notice(
                "No document open",
                "Open a PDF from Files or from any other app, and it shows here.",
            )
            PdfStatus.Opening -> div {
                id("opening"); col(); flex1(); center()
                text("Opening…") { color(theme.palette.textMuted) }
            }
            is PdfStatus.Locked -> locked(status)
            is PdfStatus.Failed -> notice("This document cannot be opened", status.reason)
            is PdfStatus.Open -> {
                if (model.searching) searchBar(status.document)
                val document = status.document
                pager(
                    count = document.pages.size,
                    page = model.page,
                    onPageChange = { model.show(it) },
                    key = { "${document.id}/$it" },
                    block = { id("pager"); flex1(); minH(0.px) },
                ) { index -> pageStage(document, index) }
                bottomBar(document)
            }
        }
    }

    private fun Div.readerBar(document: PdfDocument?) = topBar(document?.name ?: "PDF reader", onBack = onClose) {
        if (document != null) {
            barButton("search", AppIcons.Search, "Search") { if (model.searching) model.closeSearch() else model.openSearch() }
            barButton("all-pages", PdfIcons.Pages, "All pages") {
                // The list opens where the reader stands: asked once, here, and carried out
                // when the list is first laid out.
                overview.scrollToItem(model.page / COLUMNS)
                model.openPages()
            }
        }
        if (model.canPick) barButton("open", PdfIcons.Open, "Open a PDF") { model.pick() }
        child(feedback)
    }

    private fun ParentElement.barButton(key: String, path: String, name: String, enabled: Boolean = true, onTap: () -> Unit) = div {
        val palette = theme.palette
        id(key); size(44.px); flexNone(); row(); center(); roundedFull()
        role(Role.Button); label(name)
        if (enabled) {
            cursorPointer()
            active { bg(palette.surfacePressed) }
            onClick { onTap() }
        } else {
            opacity(0.35f)
        }
        icon(path) { size(22.px); stroke(1.8f); color(palette.text) }
    }

    // A status that is a sentence or two: nothing open, or nothing that can be opened.
    private fun Div.notice(title: String, detail: String) = div {
        val palette = theme.palette
        id("notice"); col(); flex1(); center(); gap(14.px); p(32.px)
        div {
            size(64.px); roundedFull(); row(); center(); bg(palette.accent.withAlpha(0.14f))
            icon(PdfIcons.Document) { size(30.px); stroke(1.8f); color(palette.accent) }
        }
        text(title) { size(20.px); weight(FontWeight.Medium); textCenter() }
        text(detail) { size(14.px); color(palette.textMuted); textCenter(); maxW(360.px) }
        if (model.canPick) {
            button("Open a PDF", ButtonVariant.Primary) { id("pick"); mt(6.px); onClick { model.pick() } }
        }
    }

    private fun Div.locked(status: PdfStatus.Locked) = div {
        val palette = theme.palette
        id("locked"); col(); flex1(); center(); gap(14.px); p(32.px)
        div {
            size(64.px); roundedFull(); row(); center(); bg(palette.accent.withAlpha(0.14f))
            icon(AppIcons.Lock) { size(30.px); stroke(1.8f); color(palette.accent) }
        }
        text("This document is locked") { size(20.px); weight(FontWeight.Medium); textCenter() }
        text(if (status.wrong) "That password did not open it." else "It opens with its password.") {
            size(14.px); color(if (status.wrong) palette.danger else palette.textMuted); textCenter()
        }
        div {
            row(); gap(8.px); itemsCenter(); w(100.percent); maxW(320.px)
            textField(password, placeholder = "Password", style = {
                password(); flex1(); minW(0.px)
                onSubmit { unlock() }
            }) { password = it }
            button("Open", ButtonVariant.Primary, enabled = password.isNotEmpty()) { id("unlock"); onClick { unlock() } }
        }
    }

    private fun unlock() {
        val typed = password
        password = ""
        model.unlock(typed)
    }

    // -----------------------------------------------------------------------------------------
    // A page
    // -----------------------------------------------------------------------------------------

    private fun Div.pageStage(document: PdfDocument, index: Int) {
        val page = document.pages[index]
        val marks = model.matchesOn(index)
        val current = model.match
        val tiling = details[index]
        val mark = theme.palette.accent
        zoomPan(maxZoom = MAX_ZOOM, onZoomChange = { zoom -> sharpen(index, zoom) }, block = { flex1() }) {
            stage({ width, height -> if (stages[index]?.let { it.width == width && it.height == height } != true) stages[index] = Size(width, height) }) {
                flex1(); relative(); m(8.px)
                // The paper, there before the page's picture has come, and under a page that
                // leaves its background out.
                canvas(block = { absolute(); inset(0.px) }) {
                    quad(fitted(page, width, height), Color.White)
                }
                img(PagePicture(document.picture(index), document.pages[index])) { absolute(); inset(0.px); fit(ObjectFit.Contain) }
                if (tiling != null) tiles(document, index, page, tiling)
                val links = model.linksOn(index)
                if (links.isNotEmpty()) {
                    // A tap on a link follows it; anywhere else it is the page's (a double tap zooms).
                    div {
                        id("links"); absolute(); inset(0.px)
                        // Not a button: it would be one without a name, as large as the page.
                        role(Role.None)
                        onClick { event ->
                            val paper = fitted(page, event.bounds.width, event.bounds.height)
                            val x = (event.localPosition.x - paper.x) / paper.width * page.width
                            val y = (event.localPosition.y - paper.y) / paper.height * page.height
                            val link = if (event.clickCount == 1) links.firstOrNull { it.contains(x, y) } else null
                            if (link != null) model.follow(link) else event.propagate()
                        }
                    }
                }
                if (marks.isNotEmpty()) {
                    canvas(block = { absolute(); inset(0.px) }) {
                        val paper = fitted(page, width, height)
                        val scale = paper.width / page.width
                        for (match in marks) {
                            val fill = mark.withAlpha(if (match === current) 0.45f else 0.2f)
                            for (box in match.boxes) {
                                quad(Rect(paper.x + box.x * scale, paper.y + box.y * scale, box.width * scale, box.height * scale), fill, radius = 2f)
                            }
                        }
                    }
                }
            }
        }
    }

    // A page zoomed into: tiles over its picture, each a part of the paper as large as TILE is
    // at the zoom, so that one stays a few hundred pixels wide however far the page is zoomed.
    private fun Div.tiles(document: PdfDocument, index: Int, page: PdfPage, tiling: Tiling) {
        val paper = fitted(page, tiling.width, tiling.height)
        if (paper.width <= 0f) return
        val columns = ceil(paper.width * tiling.detail / TILE).toInt().coerceAtLeast(1)
        val rows = ceil(paper.height * tiling.detail / TILE).toInt().coerceAtLeast(1)
        val layer = TileLayer(tiling.width, tiling.height)
        layer.apply {
            id("tiles"); absolute(); inset(0.px)
            for (row in 0 until rows) {
                val y0 = paper.y + paper.height * row / rows
                val y1 = paper.y + paper.height * (row + 1) / rows
                for (column in 0 until columns) {
                    val x0 = paper.x + paper.width * column / columns
                    val x1 = paper.x + paper.width * (column + 1) / columns
                    val region = Rect(column.toFloat() / columns, row.toFloat() / rows, 1f / columns, 1f / rows)
                    val tile = Tile(least = tiling.detail - 1f)
                    tile.apply {
                        absolute(); left(x0.px); top(y0.px); w((x1 - x0).px); h((y1 - y0).px)
                        img(document.tile(index, region)) { absolute(); inset(0.px); fit(ObjectFit.Fill) }
                    }
                    add(tile)
                }
            }
        }
        add(layer)
    }

    private fun Div.bottomBar(document: PdfDocument) = div {
        val palette = theme.palette
        val count = document.pages.size
        row(); itemsCenter(); justifyBetween(); h(52.px); px(8.px); flexNone()
        barButton("previous-page", AppIcons.Back, "Previous page", enabled = model.page > 0) { model.step(-1) }
        div {
            id("page-number"); row(); center(); h(36.px); px(16.px); roundedFull(); cursorPointer(); bg(palette.surface)
            role(Role.Button); label("Go to page")
            active { bg(palette.surfacePressed) }
            onClick { model.openJump() }
            text("${model.page + 1} / $count") { size(14.px); weight(FontWeight.Medium) }
        }
        barButton("next-page", PdfIcons.Forward, "Next page", enabled = model.page < count - 1) { model.step(1) }
    }

    private fun Div.jumpDialog() {
        val count = model.document?.pages?.size ?: 0
        dialog(model.jumping, onClose = { model.closeJump() }, title = "Go to page") {
            textField(model.jumpText, placeholder = "1 to $count", style = {
                autoFocus()
                onSubmit { model.jump() }
            }) { typed -> model.jumpText = typed.filter { it.isDigit() }.take(6) }
            if (model.jumpText.isNotEmpty() && model.jumpTarget == null) {
                text("This document has $count pages.") { size(13.px); color(theme.palette.danger) }
            }
            div {
                row(); gap(8.px); justifyEnd()
                button("Cancel") { onClick { model.closeJump() } }
                button("Go", ButtonVariant.Primary, enabled = model.jumpTarget != null) { id("jump"); onClick { model.jump() } }
            }
        }
    }

    // A link out of the document says where it goes before it goes there.
    private fun Div.leaveDialog() {
        val question = model.leaving?.let { address ->
            Confirmation("Open this link?", address, "Open", danger = false) { model.leave(address) }
        }
        confirmDialog(question, onClose = { model.stay() })
    }

    // -----------------------------------------------------------------------------------------
    // Search
    // -----------------------------------------------------------------------------------------

    private fun Div.searchBar(document: PdfDocument) = div {
        val palette = theme.palette
        id("search-bar"); row(); itemsCenter(); gap(2.px); h(52.px); pl(12.px); pr(8.px); flexNone()
        // The reader is the first screen, where the `navHost` leaves back to the system: without
        // a handler here, back would close the document instead of the search.
        onBack { model.back() }
        if (!document.searchable) {
            text("Searching the text needs Android 15.") { flex1(); size(13.px); color(palette.textMuted) }
            barButton("search-close", AppIcons.Close, "Close the search") { model.closeSearch() }
            return@div
        }
        searchPill(
            model.query, "Search the document", "document-search", onSubmit = { model.stepMatch(1) }, backEmpties = false,
            style = { flex1(); minW(0.px) }, field = { autoFocus() },
        ) { model.search(it) }
        val matches = model.matches
        val counted = when {
            model.query.isBlank() -> ""
            matches == null -> "…"
            matches.isEmpty() -> "None"
            else -> "${model.found + 1} of ${matches.size}"
        }
        text(counted) { size(13.px); color(palette.textMuted); px(8.px) }
        val some = !matches.isNullOrEmpty()
        barButton("match-previous", PdfIcons.Up, "Previous match", enabled = some) { model.stepMatch(-1) }
        barButton("match-next", PdfIcons.Down, "Next match", enabled = some) { model.stepMatch(1) }
        barButton("search-close", AppIcons.Close, "Close the search") { model.closeSearch() }
    }

    // -----------------------------------------------------------------------------------------
    // All pages
    // -----------------------------------------------------------------------------------------

    // The pages run on under the bar and the status bar (docs/LOOK.md, "The top is the page's").
    private fun Div.pages() = underTop(height = HEADER.px, bar = {
        div {
            row(); itemsCenter(); h(HEADER.px); px(12.px); gap(6.px); flexNone()
            topHeading(back = { barButton("pages-back", AppIcons.Back, "Back") { model.back() } }) { text("Pages") }
        }
    }) { room -> pageTiles(room) }

    private fun Div.pageTiles(room: Px) {
        val palette = theme.palette
        val document = model.document
        if (document == null) return
        val count = document.pages.size
        val rows = (count + COLUMNS - 1) / COLUMNS
        list(count = rows, estimatedHeight = TILE_HEIGHT.px, handle = overview, block = { id("page-list"); flex1(); minH(0.px); pt(room); scrollPadding(top = room) }) { row ->
            row(); gap(8.px); px(12.px); pb(8.px)
            for (column in 0 until COLUMNS) {
                val index = row * COLUMNS + column
                if (index >= count) {
                    div { flex1() }
                    continue
                }
                val page = document.pages[index]
                val shown = index == model.page
                div {
                    id("tile-$index"); col(); flex1(); minW(0.px); gap(4.px); p(6.px); cursorPointer(); rounded(10.px)
                    role(Role.Button); label("Page ${index + 1}")
                    if (shown) bg(palette.accent.withAlpha(0.16f))
                    active { bg(palette.surfacePressed) }
                    onClick { model.choose(index) }
                    div {
                        h((TILE_HEIGHT - 40f).px); relative()
                        canvas(block = { absolute(); inset(0.px) }) { quad(fitted(page, width, height), Color.White) }
                        img(PagePicture(document.picture(index), document.pages[index])) { absolute(); inset(0.px); fit(ObjectFit.Contain) }
                    }
                    text("${index + 1}") {
                        size(12.px); textCenter(); weight(if (shown) FontWeight.SemiBold else FontWeight.Normal)
                        // The ground of the chosen page is the accent, thinned: the accent itself is not read on it.
                        color(if (shown) palette.text else palette.textMuted)
                    }
                }
            }
        }
    }

    internal companion object {
        /** How far a page zooms. */
        const val MAX_ZOOM = 6f

        /** The highest zoom step tiles are cut for: as far as a page zooms. */
        const val MAX_DETAIL = 6

        /** How wide and high a tile is at its zoom step, in logical pixels. */
        const val TILE = 256f

        const val COLUMNS = 3
        const val TILE_HEIGHT = 190f
    }
}

/**
 * A page's [picture], asked for at the size the page has in the box it is shown in, not the
 * box's: on a phone on its side the box is wide and the page narrow, and a picture that covered
 * the box came several times too large. Shown that much smaller (upright again) its letters
 * broke up, as a picture drawn smaller than half its size does.
 */
private class PagePicture(private val picture: ImageRequest, private val page: PdfPage) : ImageRequest() {
    override val key: Any get() = picture.key

    override suspend fun load(width: Int, height: Int): Image? {
        val paper = fitted(page, width.toFloat(), height.toFloat())
        return picture.load(max(1, ceil(paper.width).toInt()), max(1, ceil(paper.height).toInt()))
    }
}

/**
 * A page's stage, which tells [laidOut] its size whenever it is painted: the size it has
 * without the zoom, while what is painted on it is as large as the zoom makes it. A zoom of two
 * fingers ends on a page painted large, and tiles cut for that size would lie nowhere.
 */
private class Stage(private val laidOut: (Float, Float) -> Unit) : Div() {
    override fun paint(origin: Point, cx: Window) {
        laidOut(node.width, node.height)
        super.paint(origin, cx)
    }
}

private fun ParentElement.stage(laidOut: (Float, Float) -> Unit, block: Stage.() -> Unit): Stage = add(Stage(laidOut).apply(block))

/**
 * The tiles of a page zoomed into. They lie where the paper was on a stage of [width] ×
 * [height]; on a stage of another size (the window changed) they are not drawn, and the page's
 * own picture shows until the next zoom tiles it again.
 */
private class TileLayer(private val width: Float, private val height: Float) : Div() {
    override fun paint(origin: Point, cx: Window) {
        if (abs(node.width - width) > 0.5f || abs(node.height - height) > 0.5f) return
        super.paint(origin, cx)
    }
}

/**
 * A tile, drawn only while some of it is in the window and the page is zoomed past [least].
 * Its picture is asked for only when it is drawn, so a page zoomed six times loads the few
 * tiles in view, not the whole page that sharp; a tile panned out of view gives up its load;
 * and while a zoom still glides towards its step, or a pinch takes it back below, the page's
 * own picture shows instead of every tile asked for at once and small.
 */
private class Tile(private val least: Float) : Div() {
    override fun paint(origin: Point, cx: Window) {
        val bounds = boundsAt(origin, cx)
        if (node.width <= 0f || bounds.width / node.width <= least) return
        if (bounds.x >= cx.width || bounds.y >= cx.height || bounds.x + bounds.width <= 0f || bounds.y + bounds.height <= 0f) return
        super.paint(origin, cx)
    }
}
