package dev.kpui.examples.apps.pdf

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.FeedbackButton
import kotlin.math.ceil
import kotlin.math.min

/** The reader's accent: the red a PDF's icon has everywhere. */
private val pdfAccent = rgb(0xC0483E)

/** The reader's light and dark theme, starting in [mode]. The pages stay as their paper is. */
fun pdfThemes(mode: ThemeMode = ThemeMode.System): Themes = Themes(
    light = Theme.light().withAccent(pdfAccent, onAccent = Color.White).let {
        it.copy(palette = it.palette.copy(window = rgb(0xE9E9E6), surface = Color.White, text = rgb(0x111111)))
    },
    dark = Theme.dark().withAccent(rgb(0xE5766C), onAccent = rgb(0x2A0906)).let {
        it.copy(palette = it.palette.copy(window = rgb(0x0C0C0C), surface = rgb(0x1F1F1F)))
    },
    mode = mode,
)

/** The reader's own icons, outlines on the 24 unit grid of [AppIcons]. */
internal object PdfIcons {
    const val Document = "M6 3h8l4 4v14H6zM14 3v4h4M9 12h6M9 16h6"
    const val Pages = "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z"
    const val Open = "M3 6.5A1.5 1.5 0 0 1 4.5 5H9l2 2.5h8.5A1.5 1.5 0 0 1 21 9v9.5a1.5 1.5 0 0 1-1.5 1.5h-15A1.5 1.5 0 0 1 3 18.5z"
    const val Up = "M5 15l7-7 7 7"
    const val Down = "M5 9l7 7 7-7"
    const val Forward = "M9 5l7 7-7 7"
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
 */
class PdfView(val model: PdfModel, val themes: Themes = pdfThemes()) : View() {
    // Wishes and bugs, as an issue of the project (Feedback.kt).
    private val feedback = FeedbackButton("PDF reader")

    // How much sharper than the screen a page is asked for, by page: a page zoomed into gets a
    // second picture drawn for the zoom. Only the pages around the one shown are kept.
    private var details: Map<Int, Int> by state(emptyMap())

    private var password by state("")
    private val overview = ListHandle()

    /**
     * Page [index] settled at [zoom]: asks for its picture that much sharper, in whole steps
     * so that a little more zoom does not draw the page again.
     */
    internal fun sharpen(index: Int, zoom: Float) {
        val detail = if (zoom < 1.2f) 1 else ceil(zoom).toInt().coerceIn(2, MAX_DETAIL)
        if ((details[index] ?: 1) == detail) return
        details = (details.filterKeys { it != index && it in model.page - 1..model.page + 1 } + (index to detail)).filterValues { it > 1 }
    }

    override fun render(): Element = surface(themes) {
        col(); bg(theme.palette.window)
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
        topBar((status as? PdfStatus.Open)?.document)
        when (status) {
            PdfStatus.Empty -> notice(
                "No document open",
                "Open a PDF from Files or from any other app, and it shows here.",
            )
            PdfStatus.Opening -> div {
                id("opening"); col(); flex1(); center()
                text("Opening...") { color(theme.palette.textMuted) }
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

    private fun Div.topBar(document: PdfDocument?) = div {
        val palette = theme.palette
        row(); itemsCenter(); h(56.px); pl(20.px); pr(8.px); gap(2.px); flexNone()
        text(document?.name ?: "PDF reader") { flex1(); size(if (document == null) 22.px else 16.px); weight(FontWeight.Medium); ellipsis() }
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
        // The bar's line shows only over pages, which may be as light as the bar.
        if (document != null) {
            borderB(1.px); borderColor(palette.border)
        }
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
                password(); flex1(); minW(0.px); h(44.px)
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
        val detail = details[index] ?: 1
        val mark = theme.palette.accent
        zoomPan(maxZoom = MAX_ZOOM, onZoomChange = { zoom -> sharpen(index, zoom) }, block = { flex1() }) {
            div {
                flex1(); relative(); m(8.px)
                // The paper, there before the page's picture has come, and under a page that
                // leaves its background out.
                canvas(block = { absolute(); inset(0.px) }) { quad(fitted(page, width, height), Color.White) }
                img(document.picture(index)) { absolute(); inset(0.px); fit(ObjectFit.Contain) }
                if (detail > 1) img(document.picture(index, detail)) { absolute(); inset(0.px); fit(ObjectFit.Contain) }
                val links = model.linksOn(index)
                if (links.isNotEmpty()) {
                    // A tap on a link follows it; anywhere else it is the page's (a double tap zooms).
                    div {
                        id("links"); absolute(); inset(0.px)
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

    private fun Div.bottomBar(document: PdfDocument) = div {
        val palette = theme.palette
        val count = document.pages.size
        row(); itemsCenter(); justifyBetween(); h(52.px); px(8.px); flexNone()
        borderT(1.px); borderColor(palette.border)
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
        val address = model.leaving
        dialog(address != null, onClose = { model.stay() }, title = "Open this link?") {
            text(address.orEmpty()) { size(14.px); color(theme.palette.textMuted) }
            div {
                row(); gap(8.px); justifyEnd()
                button("Cancel") { id("link-stay"); onClick { model.stay() } }
                button("Open", ButtonVariant.Primary) { id("link-open"); onClick { model.leave() } }
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Search
    // -----------------------------------------------------------------------------------------

    private fun Div.searchBar(document: PdfDocument) = div {
        val palette = theme.palette
        id("search-bar"); row(); itemsCenter(); gap(2.px); h(52.px); pl(12.px); pr(8.px); flexNone()
        borderB(1.px); borderColor(palette.border)
        if (!document.searchable) {
            text("Searching the text needs Android 15.") { flex1(); size(13.px); color(palette.textMuted) }
            barButton("search-close", AppIcons.Close, "Close the search") { model.closeSearch() }
            return@div
        }
        textField(model.query, placeholder = "Search the document", style = {
            includeComposition(); autoFocus(); flex1(); minW(0.px); h(40.px); px(14.px); roundedFull()
            border(0.px, Color.Transparent)
            onSubmit { model.stepMatch(1) }
        }) { model.search(it) }
        val matches = model.matches
        val counted = when {
            model.query.isBlank() -> ""
            matches == null -> "..."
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

    private fun Div.pages() {
        val palette = theme.palette
        val document = model.document
        div {
            row(); itemsCenter(); h(56.px); pl(4.px); pr(8.px); gap(4.px); flexNone()
            barButton("pages-back", AppIcons.Back, "Back") { model.back() }
            text("Pages") { flex1(); size(20.px); weight(FontWeight.Medium) }
        }
        if (document == null) return
        val count = document.pages.size
        val rows = (count + COLUMNS - 1) / COLUMNS
        list(count = rows, estimatedHeight = TILE_HEIGHT.px, handle = overview, block = { id("page-list"); flex1(); minH(0.px) }) { row ->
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
                        img(document.picture(index)) { absolute(); inset(0.px); fit(ObjectFit.Contain) }
                    }
                    text("${index + 1}") {
                        size(12.px); textCenter(); weight(if (shown) FontWeight.SemiBold else FontWeight.Normal)
                        color(if (shown) palette.accent else palette.textMuted)
                    }
                }
            }
        }
    }

    internal companion object {
        /** How far a page zooms. */
        const val MAX_ZOOM = 6f

        /** The sharpest picture asked for, as a multiple of the screen's; the platform caps its pixels. */
        const val MAX_DETAIL = 4

        const val COLUMNS = 3
        const val TILE_HEIGHT = 190f
    }
}
