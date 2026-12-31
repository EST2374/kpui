package dev.kpui.examples.apps.files

import dev.kpui.*
import dev.kpui.examples.apps.titleHeight
import dev.kpui.examples.apps.FeedbackButton
import dev.kpui.examples.apps.HEADER
import dev.kpui.examples.apps.awayWhileTyping
import dev.kpui.examples.apps.counted
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.loadingBlock
import dev.kpui.examples.apps.loadingRows
import dev.kpui.examples.apps.kpuiThemes
import dev.kpui.examples.apps.listHalf
import dev.kpui.examples.apps.openRow
import dev.kpui.examples.apps.searchPill
import dev.kpui.examples.apps.sideBySide

/** The files app's light and dark theme, starting in [mode]: the default apps' look and green. */
fun filesThemes(mode: ThemeMode = ThemeMode.System): Themes = kpuiThemes(mode, snackbars = true)

/** The files' own icons, on the 24 unit grid of [AppIcons]. */
internal object FileIcons {
    const val Folder = "M3 6.5A1.5 1.5 0 0 1 4.5 5H9l2 2.5h8.5A1.5 1.5 0 0 1 21 9v9.5a1.5 1.5 0 0 1-1.5 1.5h-15A1.5 1.5 0 0 1 3 18.5z"
    const val File = "M6 3h8l4 4v14H6zM14 3v4h4"
    const val Image = "M4 5h16v14H4zM4 16l5-5 4 4 2.5-2.5L20 17M15.5 8.5a1 1 0 1 1 0 2 1 1 0 0 1 0-2z"
    const val Video = "M3 6h13v12H3zM16 10l5-3v10l-5-3"
    const val Audio = "M9 18V5l11-2v13M9 18a3 3 0 1 1-6 0 3 3 0 0 1 6 0zM20 16a3 3 0 1 1-6 0 3 3 0 0 1 6 0z"
    const val Document = "M6 3h8l4 4v14H6zM14 3v4h4M9 12h6M9 16h6"
    const val Archive = "M4 4h16v4H4zM5 8v12h14V8M10 12h4"
    const val Apk = "M7 9h10v9a1 1 0 0 1-1 1H8a1 1 0 0 1-1-1zM7 9a5 5 0 0 1 10 0M9 4.5 8 3M15 4.5 16 3M10 6.5v.5M14 6.5v.5"
    const val Download = "M12 4v11M7.5 10.5 12 15l4.5-4.5M5 20h14"
    const val Storage = "M4 6h16v5H4zM4 13h16v5H4zM7 8.5h.5M7 15.5h.5"
    const val Trash = "M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 11v6M14 11v6"
    const val Sort = "M7 4v16M4 17l3 3 3-3M13 6h8M13 11h6M13 16h4"
    const val Copy = "M8 8h12v12H8zM16 8V4H4v12h4"
    const val Move = "M4 6.5A1.5 1.5 0 0 1 5.5 5H9l2 2h7.5A1.5 1.5 0 0 1 20 8.5V18a1.5 1.5 0 0 1-1.5 1.5h-13A1.5 1.5 0 0 1 4 18zM9 13h7M13 10l3 3-3 3"
    const val Share = "M18 8a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM6 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM18 22a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM8.6 13.5l6.8 4M15.4 6.5l-6.8 4"
    const val Rename = "M4 20h4L19 9l-4-4L4 16zM13.5 6.5l4 4"
    const val SelectAll = "M4 4h16v16H4zM8 12l3 3 5-6"
    const val NewFolder = "M3 6.5A1.5 1.5 0 0 1 4.5 5H9l2 2.5h8.5A1.5 1.5 0 0 1 21 9v9.5a1.5 1.5 0 0 1-1.5 1.5h-15A1.5 1.5 0 0 1 3 18.5zM12 11v6M9 14h6"
    const val Chevron = "M9 5l7 7-7 7"
    const val Play = "M8 5.5v13l11-6.5z"
}

/** The icon and its colour for a [kind] of file. */
private fun iconOf(kind: FileKind): Pair<String, Color> = when (kind) {
    FileKind.Folder -> FileIcons.Folder to rgb(0xE0A43A)
    FileKind.Image -> FileIcons.Image to rgb(0x3F8FD8)
    FileKind.Video -> FileIcons.Video to rgb(0xD65A4F)
    FileKind.Audio -> FileIcons.Audio to rgb(0x9C5BD6)
    FileKind.Document -> FileIcons.Document to rgb(0x2E8B57)
    FileKind.Archive -> FileIcons.Archive to rgb(0x9A7B55)
    FileKind.Apk -> FileIcons.Apk to rgb(0x5FA33A)
    FileKind.Other -> FileIcons.File to rgb(0x7D8590)
}

/** How many files a row of the grid holds: three, as a gallery shows them on a phone. */
private const val GRID_COLUMNS = 3

// The bar of a list and of the trash, the row of the path under it and the search field's row
// under that: together what stays at the top while the list runs under it.
private const val BAR = 64f
private const val PATH_ROW = 36f
private const val SEARCH_ROW = 52f

/** The side of a file's picture in the grid. */
private const val GRID_TILE = 88f

/** The folder that the phone keeps downloads in. */
private const val DOWNLOADS = "Download"

// How high a card of the recent files is: a picture, a name in one line and the day. Every card has this
// height, and so has what stands in for them while the storage is read, so that nothing below moves.
private const val RECENT_CARD = 150f

// How wide one is: two and the start of a third on a phone, which says that there are more to the side.
private const val RECENT_WIDTH = 152f

// How many letters of a name fit a card of that width in one line, digits being the widest, and
// how many of the name's end stay before its ending when it is longer ([shortName]).
private const val NAME_FITS = 16
private const val NAME_TAIL = 3

/** A square with the kind's icon on its colour, as rows and cards show a file. */
private fun ParentElement.kindTile(kind: FileKind, side: Float) = div {
    val (path, color) = iconOf(kind)
    size(side.px); flexNone(); row(); center(); drop(side * 0.3f); bg(color.withAlpha(0.16f))
    icon(path) { size((side * 0.55f).px); stroke(1.8f); color(color) }
}

/**
 * [item] as a square of [side]: its picture where it has one ([FilesModel.preview]), a video
 * with a play mark on it, otherwise its kind's icon. The icon stays under the picture until it
 * has loaded, and stays where it cannot be read.
 */
private fun ParentElement.fileTile(item: FileItem, preview: ImageRequest?, side: Float) = div {
    size(side.px); flexNone(); relative()
    kindTile(item.kind, side)
    if (preview != null) {
        img(preview) { absolute(); inset(0.px); fit(ObjectFit.Cover); drop(side * 0.3f) }
        if (item.kind == FileKind.Video) {
            val mark = (side * 0.42f).coerceAtLeast(14f)
            div {
                absolute(); left(((side - mark) / 2).px); top(((side - mark) / 2).px); size(mark.px)
                roundedFull(); row(); center(); bg(Color.Black.withAlpha(0.45f))
                icon(FileIcons.Play) { size((mark * 0.55f).px); color(Color.White) }
            }
        }
    }
}

/**
 * The files app (APPS-ROADMAP.md, W4): the start with the storage, the categories and the
 * recent files; folders with a path bar, sorting and a selection; and the trash. On a tablet the
 * storage, the categories and the trash stay beside them, and it starts with the recent files.
 */
class FilesView(val model: FilesModel, val themes: Themes = filesThemes()) : View() {
    // Wishes and bugs, as an issue of the project (Feedback.kt).
    private val feedback = FeedbackButton("Files")

    // What a delete asks before it happens.
    private var asking: Confirmation? by state(null)

    // Which dialog is open: renaming a file, or a new folder in the folder shown.
    private var renaming by state<FileItem?>(null)
    private var naming by state(false)
    private var nameText by state("")
    private var sortOpen by state(false)
    private var moreOpen by state(false)

    override fun render(): Element = surface(themes) {
        col(); bg(theme.palette.window)
        when (model.access) {
            null -> {}
            false -> accessScreen()
            // The bars at the bottom are placed in a box of their own: placed absolutely in the
            // surface itself, they would sit in its padding, under the system's bars
            // (FEEDBACK.md, apps 87).
            true -> div {
                val beside = sideBySide()
                row(); flex1(); minH(0.px)
                if (beside) listHalf { placesBeside() }
                div {
                    col(); flex1(); minW(0.px); relative()
                    navHost(model.nav, back = model::back) { screen ->
                        when (screen) {
                            FilesScreen.Home -> if (beside) startBeside() else homeScreen()
                            FilesScreen.Trash -> trashScreen()
                            else -> listScreen(screen)
                        }
                        // Back ends a selection before anything else, on the start too, where the app would be
                        // left otherwise. The element painted last is asked first, before the search and the
                        // host, whose page would follow the finger although it stays.
                        if (screen == model.nav.top && model.selected.isNotEmpty()) div { absolute(); onBack { model.clearSelection() } }
                    }
                    bottomBars()
                }
            }
        }
        dialogs()
        confirmDialog(asking, onClose = { asking = null })
    }

    // -----------------------------------------------------------------------------------------
    // Access
    // -----------------------------------------------------------------------------------------

    private fun Div.accessScreen() = div {
        val palette = theme.palette
        id("files-access"); col(); flex1(); center(); gap(14.px); p(32.px)
        kindTile(FileKind.Folder, 64f)
        text("See your files") { size(20.px); weight(FontWeight.Medium); textCenter() }
        text("To show, copy, move and delete the files on this phone, Files needs access to all of them. Android asks this on a page of its own.") {
            size(14.px); color(palette.textMuted); textCenter(); maxW(360.px)
        }
        button("Allow access", ButtonVariant.Primary) { id("allow-access"); mt(6.px); onClick { model.askAccess() } }
    }

    // -----------------------------------------------------------------------------------------
    // The start
    // -----------------------------------------------------------------------------------------

    private fun Div.homeScreen() {
        // The title and the search stay at the top, what is below runs on under them and the
        // status bar (docs/LOOK.md, "The top is the page's").
        // What the search found is selected here as in any list.
        val selecting = model.selected.isNotEmpty()
        val title = if (selecting) HEADER else titleHeight()
        underTop(height = (title + SEARCH_ROW).px, bar = {
            if (selecting) selectionBar(FilesScreen.Home, title) else div {
                // The default apps' header (docs/LOOK.md): 60 px, a 24 px title in Medium.
                row(); itemsCenter(); h(title.px); px(12.px); gap(6.px); flexNone(); awayWhileTyping()
                topTitle("Files")
                topActions {
                    child(feedback)
                    moreButton(null)
                }
            }
            searchField("Search all files") {
                // Without words the start shows its cards again, and nothing of what was selected.
                if (it.isBlank()) model.clearSelection()
            }
        }) { room -> homePage(room) }
    }

    private fun Div.homePage(room: Px) {
        val palette = theme.palette
        if (model.query.isNotBlank()) {
            fileList(FilesScreen.Home, empty = "No file is called like that.", top = room)
            return
        }
        div {
            id("home-page"); col(); flex1(); minH(0.px); overflowYScroll(); pt(room); pb(24.px); scrollPadding(top = room)
            sectionTitle("Recent files", "recent-all") { model.openRecent() }
            val recent = model.recent(8)
            if (model.index == null) {
                // Cards of the size the recent files have, so that the categories below stay where they are.
                div {
                    id("recent-loading"); row(); gap(10.px); px(16.px); py(4.px); overflowHidden()
                    role(Role.Image); label("Looking through the storage")
                    repeat(3) { loadingBlock { w(RECENT_WIDTH.px); h(RECENT_CARD.px); drop(16f) } }
                }
            } else if (recent.isEmpty()) {
                text("No files yet. Photos, downloads and documents show up here.") { px(24.px); py(12.px); size(14.px); color(palette.textMuted) }
            } else {
                div {
                    row(); gap(10.px); px(16.px); py(4.px); overflowXScroll()
                    for (item in recent) recentCard(item)
                }
            }
            places()
        }
    }

    private fun Div.places() {
        sectionTitle("Categories", null) {}
        val tiles = listOf(FileKind.Image, FileKind.Video, FileKind.Audio, FileKind.Document, null, FileKind.Apk, FileKind.Archive)
            .filter { it != null || model.downloads != null }
        div {
            row(); wrap(); px(12.px); gap(0.px)
            // Two beside each other; the last of an odd number takes its whole row instead of
            // leaving a hole beside it.
            tiles.forEachIndexed { index, kind -> categoryTile(kind, wide = index == tiles.lastIndex && tiles.size % 2 == 1) }
        }
        sectionTitle("Storage", null) {}
        storageRow()
        if (!model.readOnly) navRow("open-trash", FileIcons.Trash, rgb(0x7D8590), "Trash", model.trash.size.let { if (it == 0) "Empty" else if (it == 1) "1 item" else "$it items" }, open = placeOpen() == FilesScreen.Trash) {
            model.openPlace(FilesScreen.Trash)
        }
        for (place in model.places) navRow("place-${place.name}", FileIcons.Folder, rgb(0xE0A43A), place.name, place.about) { model.open(place) }
    }

    /** The places, on the left of a tablet. The search and the menu are with the lists. */
    private fun Div.placesBeside() = underTop(height = BAR.px, bar = {
        div {
            row(); itemsCenter(); h(BAR.px); px(12.px); gap(6.px); flexNone()
            topTitle("Files")
            topActions { child(feedback) }
        }
    }) { room ->
        div {
            id("places"); col(); flex1(); minH(0.px); overflowYScroll(); pt(room); pb(24.px); scrollPadding(top = room)
            navRow("place-recent", AppIcons.Clock, rgb(0x3F8FD8), "Recent files", "The newest of all folders", open = placeOpen() == FilesScreen.Home) {
                model.openPlace(FilesScreen.Home)
            }
            places()
        }
    }

    /** What a tablet starts with beside the places: the recent files, and the search for all of them. */
    private fun Div.startBeside() {
        val screen = if (model.query.isBlank()) FilesScreen.Recent else FilesScreen.Home
        underTop(height = (BAR + SEARCH_ROW).px, bar = {
            if (model.selected.isNotEmpty()) selectionBar(screen) else div {
                row(); itemsCenter(); h(BAR.px); px(12.px); gap(6.px); flexNone()
                topTitle("Recent files")
                topActions { moreButton(null) }
            }
            searchField("Search all files")
        }) { room ->
            fileList(screen, empty = if (model.query.isBlank()) "No files yet." else "No file is called like that.", top = room)
        }
    }

    // The place whose list is open beside the places: the start, a category, the downloads, the
    // storage (any other folder) or the trash; `null` where the places are a page of their own.
    private fun placeOpen(): FilesScreen? {
        if (!sideBySide()) return null
        return when (val top = model.nav.top) {
            is FilesScreen.Folder -> FilesScreen.Folder(model.downloads?.takeIf { top.path.substringBefore('/') == it } ?: "")
            FilesScreen.Recent -> FilesScreen.Home
            else -> top
        }
    }

    private fun ParentElement.sectionTitle(title: String, key: String?, onMore: () -> Unit) = div {
        val palette = theme.palette
        row(); itemsCenter(); px(24.px); pt(18.px); pb(6.px)
        text(title) { flex1(); size(15.px); weight(FontWeight.Medium) }
        if (key != null) {
            div {
                id(key); h(36.px); px(10.px); row(); center(); cursorPointer(); drop(12f)
                active { bg(palette.surfacePressed) }
                onClick { onMore() }
                text("See all") { size(13.px); weight(FontWeight.Medium); color(palette.accent) }
            }
        }
    }

    private fun ParentElement.recentCard(item: FileItem) = div {
        val palette = theme.palette
        id("recent-${item.path}"); col(); gap(8.px); w(RECENT_WIDTH.px); h(RECENT_CARD.px); flexNone(); p(12.px); cursorPointer(); drop(16f); bg(palette.surface)
        active { opacity(0.7f) }
        onClick { model.tap(item) }
        val preview = model.preview(item)
        if (preview != null) {
            // A picture or a video shows itself, wide, as in Samsung's recent files.
            div {
                h(84.px); flexNone(); relative(); mx((-4).px); mt((-4).px); drop(10f); bg(iconOf(item.kind).second.withAlpha(0.16f))
                img(preview) { absolute(); inset(0.px); fit(ObjectFit.Cover); drop(10f) }
                if (item.kind == FileKind.Video) {
                    div {
                        absolute(); left(0.px); right(0.px); top(0.px); bottom(0.px); row(); center()
                        div {
                            size(30.px); roundedFull(); row(); center(); bg(Color.Black.withAlpha(0.45f))
                            icon(FileIcons.Play) { size(16.px); color(Color.White) }
                        }
                    }
                }
            }
        } else {
            kindTile(item.kind, 40f)
        }
        // The name takes what is left, so that the day is at the card's foot: in one line across the cards,
        // whatever stands above it.
        div {
            col(); flex1(); minH(0.px)
            fileName(item.name)
        }
        text(whenText(item.modified)) { size(11.px); color(palette.textMuted) }
        // Read as one name, not as the two halves it is shown in.
        label("${item.name}, ${whenText(item.modified)}")
    }

    // The name in one line. Wrapped into two, it broke wherever the card ended, in the middle of a number.
    private fun ParentElement.fileName(name: String) = text(shortName(name, NAME_FITS)) { size(13.px); ellipsis() }

    // A category, or the downloads (null), which is a folder rather than a kind.
    private fun ParentElement.categoryTile(kind: FileKind?, wide: Boolean = false) = div {
        val palette = theme.palette
        w((if (wide) 100 else 50).percent); p(4.px)
        val open = placeOpen() == if (kind == null) FilesScreen.Folder(model.downloads.orEmpty()) else FilesScreen.Category(kind)
        div {
            id(if (kind == null) "downloads" else "category-${kind.name}")
            row(); itemsCenter(); gap(12.px); p(12.px); cursorPointer(); drop(16f); bg(if (open) openRow() else palette.surface)
            active { opacity(0.7f) }
            if (kind == null) {
                onClick { model.downloads?.let { model.goTo(it) } }
                div {
                    size(40.px); flexNone(); row(); center(); drop(12f); bg(rgb(0x2E8B57).withAlpha(0.16f))
                    icon(FileIcons.Download) { size(22.px); stroke(1.8f); color(rgb(0x2E8B57)) }
                }
            } else {
                onClick { model.openCategory(kind) }
                kindTile(kind, 40f)
            }
            div {
                col(); flex1(); minW(0.px)
                text(kind?.label ?: "Downloads") { size(14.px); ellipsis() }
                val count = kind?.let { model.categoryOf(it) }
                val sub = when {
                    kind == null -> "Folder"
                    count == null -> " "
                    else -> "${count.first} · ${formatSize(count.second)}"
                }
                text(sub) { size(12.px); color(palette.textMuted); ellipsis() }
            }
        }
    }

    private fun ParentElement.storageRow() = div {
        val palette = theme.palette
        val space = model.space
        val bar = space != null && space.total > 0
        // More room under the bar than over the row: the bar is the card's last thing and lay close to its edge.
        id("storage"); col(); gap(12.px); mx(16.px); px(16.px); pt(16.px); pb(if (bar) 20.px else 16.px); cursorPointer(); drop(16f)
        bg(if (placeOpen() == FilesScreen.Folder("")) openRow() else palette.surface)
        active { opacity(0.7f) }
        onClick { model.goTo("") }
        div {
            row(); itemsCenter(); gap(12.px)
            div {
                size(40.px); flexNone(); row(); center(); drop(12f); bg(palette.accent.withAlpha(0.16f))
                icon(FileIcons.Storage) { size(22.px); stroke(1.8f); color(palette.accent) }
            }
            div {
                col(); flex1()
                text(model.storageName) { size(15.px) }
                val files = model.index
                text(when {
                    space != null -> "${formatSize(space.used)} of ${formatSize(space.total)} used"
                    model.knowsSpace || files == null -> " "
                    else -> listOfNotNull(counted(files.size, "file"), formatSize(files.sumOf { it.size }), "read only".takeIf { model.readOnly }).joinToString(" · ")
                }) { size(12.px); color(palette.textMuted) }
            }
            icon(FileIcons.Chevron) { size(18.px); stroke(1.8f); color(palette.textMuted) }
        }
        if (space != null && bar) {
            div {
                h(6.px); roundedFull(); bg(palette.track); overflowHidden()
                div { h(6.px); roundedFull(); bg(palette.accent); w((space.used * 100f / space.total).percent) }
            }
        }
    }

    private fun ParentElement.navRow(key: String, path: String, color: Color, title: String, sub: String, open: Boolean = false, onTap: () -> Unit) = div {
        val palette = theme.palette
        id(key); row(); itemsCenter(); gap(12.px); mx(16.px); mt(10.px); p(16.px); cursorPointer(); drop(16f); bg(if (open) openRow() else palette.surface)
        active { opacity(0.7f) }
        onClick { onTap() }
        div {
            size(40.px); flexNone(); row(); center(); drop(12f); bg(color.withAlpha(0.16f))
            icon(path) { size(22.px); stroke(1.8f); color(color) }
        }
        div {
            col(); flex1()
            text(title) { size(15.px) }
            text(sub) { size(12.px); color(palette.textMuted) }
        }
        icon(FileIcons.Chevron) { size(18.px); stroke(1.8f); color(palette.textMuted) }
    }

    // -----------------------------------------------------------------------------------------
    // Lists: a folder, a category, the recent files
    // -----------------------------------------------------------------------------------------

    private fun Div.listScreen(screen: FilesScreen) {
        val path = if (screen is FilesScreen.Folder) PATH_ROW else 0f
        underTop(height = (BAR + path + SEARCH_ROW).px, bar = {
            if (model.selected.isNotEmpty()) selectionBar(screen) else listBar(screen)
            if (screen is FilesScreen.Folder) pathBar(screen.path)
            searchField(when (screen) {
                is FilesScreen.Folder -> "Search in this folder"
                else -> "Search"
            })
        }) { room ->
            fileList(screen, empty = when {
                model.query.isNotBlank() -> "Nothing matches."
                screen is FilesScreen.Folder -> model.unreadable[screen.path] ?: "This folder is empty."
                else -> "No files of this kind."
            }, top = room)
        }
    }

    private fun titleOf(screen: FilesScreen): String = when (screen) {
        is FilesScreen.Folder -> if (screen.path.isEmpty()) model.storageName else screen.path.substringAfterLast('/')
        is FilesScreen.Category -> screen.kind.label
        FilesScreen.Recent -> "Recent files"
        FilesScreen.Home -> "Files"
        FilesScreen.Trash -> "Trash"
    }

    private fun Div.listBar(screen: FilesScreen) = div {
        row(); itemsCenter(); h(BAR.px); px(12.px); gap(6.px); flexNone()
        // Beside the places only a folder in another has a way back, up into that one.
        val back = !sideBySide() || screen is FilesScreen.Folder && screen.path.isNotEmpty()
        topHeading(back = if (back) ({ iconButton("list-back", AppIcons.Back, "Back") { model.back() } }) else null) { text(titleOf(screen)) { size(22.px); ellipsis() } }
        topActions {
            iconButton("sort", FileIcons.Sort, "Sort").apply {
                onClick { sortOpen = !sortOpen }
                menu(sortOpen, onClose = { sortOpen = false }, placement = Placement.BelowEnd) {
                    for (by in FileSort.entries) {
                        val mark = if (model.sort == by) (if (model.descending) "  ↓" else "  ↑") else ""
                        item(by.label + mark) { model.sortBy(by) }
                    }
                }
            }
            moreButton(screen)
        }
    }

    private fun ParentElement.moreButton(screen: FilesScreen?) = iconButton("more", AppIcons.MoreVertical, "More", filled = true).apply {
        onClick { moreOpen = !moreOpen }
        menu(moreOpen, onClose = { moreOpen = false }, placement = Placement.BelowEnd) {
            if (screen is FilesScreen.Folder && !model.readOnly) item("New folder") { nameText = ""; naming = true }
            if (screen != null && screen != FilesScreen.Home) {
                item("Select all") { model.selectAll(screen) }
                item(if (model.grid) "Show as list" else "Show as grid") { model.toggleGrid() }
            }
            item(if (model.showHidden) "Hide hidden files" else "Show hidden files") { model.toggleHidden() }
            if (!model.readOnly) item("Trash") { if (sideBySide()) model.openPlace(FilesScreen.Trash) else model.openTrash() }
            if (screen == null) for (place in model.places) item(place.name) { model.open(place) }
        }
    }

    private fun Div.selectionBar(screen: FilesScreen, height: Float = BAR) = div {
        row(); itemsCenter(); h(height.px); px(12.px); gap(6.px); flexNone()
        val n = model.selected.size
        topHeading(back = { iconButton("end-selection", AppIcons.Close, "End selection") { model.clearSelection() } }) { text("$n selected") { size(18.px); ellipsis() } }
        topActions {
            iconButton("select-all", FileIcons.SelectAll, "Select all") { model.selectAll(screen) }
            if (model.canShare) iconButton("share", FileIcons.Share, "Share") { model.shareSelection() }
            if (!model.readOnly) iconButton("delete", FileIcons.Trash, "Delete") {
                val count = model.selectedItems().size
                asking = Confirmation("Move ${counted(count, "item")} to the trash?", "Files in the trash are deleted for good after ${FilesModel.TRASH_DAYS} days.", "Move to trash") { model.deleteSelection() }
            }
            // Only the details of one file are left where nothing can be changed.
            if (!model.readOnly || n == 1) iconButton("selection-more", AppIcons.MoreVertical, "More", filled = true).apply {
                onClick { moreOpen = !moreOpen }
                menu(moreOpen, onClose = { moreOpen = false }, placement = Placement.BelowEnd) {
                    if (!model.readOnly) {
                        item("Copy") { model.takeSelection(move = false) }
                        item("Move") { model.takeSelection(move = true) }
                        item("Compress") { model.compressSelection() }
                    }
                    val one = if (n == 1) model.selected.single().let { path -> model.itemsOf(screen)?.firstOrNull { it.path == path } } else null
                    if (one != null && model.canExtract(one)) item("Extract") { model.extract(one) }
                    if (n == 1) {
                        item("Details") {
                            val path = model.selected.single()
                            model.itemsOf(screen)?.firstOrNull { it.path == path }?.let { model.showDetails(it) }
                        }
                        if (!model.readOnly) item("Rename") {
                            val path = model.selected.single()
                            val item = model.itemsOf(screen)?.firstOrNull { it.path == path }
                            if (item != null) {
                                nameText = item.name
                                renaming = item
                            }
                        }
                    }
                }
            }
        }
    }

    /** Where the folder is: the storage and each folder above, each a tap away. */
    private fun Div.pathBar(path: String) = div {
        val palette = theme.palette
        h(PATH_ROW.px); px(12.px); row(); flexNone()
        topHeading {
            id("path-bar"); minH(0.px); h(32.px); px(6.px); overflowXScroll(); scrollbars(false)
            val parts = path.split('/').filter { it.isNotEmpty() }
            val crumbs = listOf("" to model.storageName) + parts.indices.map { i -> parts.take(i + 1).joinToString("/") to parts[i] }
            crumbs.forEachIndexed { i, (at, label) ->
                if (i > 0) icon(FileIcons.Chevron) { size(14.px); stroke(1.8f); color(palette.textMuted); flexNone() }
                val last = i == crumbs.lastIndex
                div {
                    id("crumb-$i"); h(32.px); px(6.px); row(); center(); flexNone(); drop(10f)
                    if (!last) {
                        cursorPointer()
                        active { bg(palette.surfacePressed) }
                        onClick { model.goTo(at) }
                    }
                    text(label) { size(13.px); weight(if (last) FontWeight.Medium else FontWeight.Normal); color(if (last) palette.text else palette.textMuted) }
                }
            }
        }
    }

    private fun Div.searchField(placeholder: String, onSearch: (String) -> Unit = {}) = div {
        px(12.px); pb(8.px); flexNone()
        searchPill(model.query, placeholder, "file-search") {
            model.query = it
            onSearch(it)
        }
    }

    private fun Div.fileList(screen: FilesScreen, empty: String, top: Px = 0.px) {
        val palette = theme.palette
        val items = model.itemsOf(screen)
        when {
            // What is being read has the place of its rows or tiles already.
            items == null && model.grid -> div {
                id("loading"); col(); flexNone(); pt(top)
                role(Role.Image); label("Reading")
                repeat(2) {
                    div {
                        row(); gap(8.px); px(12.px); pb(8.px)
                        repeat(GRID_COLUMNS) {
                            div {
                                col(); itemsCenter(); flex1(); minW(0.px); p(6.px)
                                loadingBlock { size(GRID_TILE.px); drop(GRID_TILE * 0.3f) }
                            }
                        }
                    }
                }
            }
            items == null -> div { col(); flexNone(); pt(top); loadingRows("Reading", rows = 6, lead = 40.px) { gap(12.px); mx(8.px); px(12.px); h(64.px) } }
            items.isEmpty() -> div {
                col(); flex1(); center(); px(32.px); pt(top)
                text(empty) { color(palette.textMuted); textCenter() }
            }
            model.grid -> {
                // Rows of tiles, so that the list still lays out only what is on the screen.
                val rows = (items.size + GRID_COLUMNS - 1) / GRID_COLUMNS
                list(
                    count = rows,
                    key = { "g-${items[it * GRID_COLUMNS].path}" },
                    estimatedHeight = 150.px,
                    block = { flex1(); pt(top); pb(96.px); scrollPadding(top = top) },
                ) { index ->
                    row(); gap(8.px); px(12.px); pb(8.px)
                    for (i in index * GRID_COLUMNS until minOf(items.size, (index + 1) * GRID_COLUMNS)) gridTile(items[i])
                    // The last row keeps the columns' width.
                    for (i in items.size until (index + 1) * GRID_COLUMNS) div { flex1() }
                }
            }
            else -> list(
                count = items.size,
                key = { "f-${items[it].path}" },
                estimatedHeight = 64.px,
                block = { flex1(); pt(top); pb(96.px); scrollPadding(top = top) },
            ) { index -> fileRow(items[index], showFolder = screen !is FilesScreen.Folder) }
        }
    }

    /** One file in the grid: its picture large, its name under it; taps work as on a row. */
    private fun ParentElement.gridTile(item: FileItem) = div {
        val palette = theme.palette
        val picked = item.path in model.selected
        id("tile-${item.path}"); col(); itemsCenter(); gap(6.px); flex1(); minW(0.px); p(6.px); cursorPointer(); drop(14f)
        if (picked) bg(palette.accent.withAlpha(0.14f))
        active { bg(palette.surfacePressed) }
        label(item.name)
        onClick { model.tap(item) }
        onLongPress { model.toggle(item.path) }
        // A mouse has no long press: its right button picks.
        onContextMenu { model.toggle(item.path) }
        div {
            relative()
            fileTile(item, model.preview(item), GRID_TILE)
            if (picked) {
                div {
                    absolute(); right((-4).px); bottom((-4).px); size(22.px); roundedFull(); row(); center(); bg(palette.accent)
                    icon(AppIcons.Check) { size(15.px); stroke(2.4f); color(palette.onAccent) }
                }
            }
        }
        text(item.name) { size(13.px); textCenter(); wFull(); ellipsis(); if (item.hidden) color(palette.textMuted) }
    }

    private fun Div.fileRow(item: FileItem, showFolder: Boolean) {
        val palette = theme.palette
        val picked = item.path in model.selected
        id("row-${item.path}"); row(); itemsCenter(); gap(12.px); mx(8.px); px(12.px); h(64.px); cursorPointer(); drop(14f)
        if (picked) bg(palette.accent.withAlpha(0.14f))
        active { bg(palette.surfacePressed) }
        label(item.name)
        onClick { model.tap(item) }
        onLongPress { model.toggle(item.path) }
        // A mouse has no long press: its right button picks.
        onContextMenu { model.toggle(item.path) }
        div {
            relative()
            fileTile(item, model.preview(item), 40f)
            if (picked) {
                div {
                    absolute(); right((-4).px); bottom((-4).px); size(18.px); roundedFull(); row(); center(); bg(palette.accent)
                    icon(AppIcons.Check) { size(13.px); stroke(2.4f); color(palette.onAccent) }
                }
            }
        }
        div {
            col(); flex1(); minW(0.px); gap(2.px)
            text(item.name) { size(15.px); ellipsis(); if (item.hidden) color(palette.textMuted) }
            val size = if (item.folder) (if (item.size == 1L) "1 item" else "${item.size} items") else formatSize(item.size)
            val where = if (showFolder) " · " + item.parent.ifEmpty { model.storageName }.substringAfterLast('/') else ""
            val time = if (item.modified == 0L) "" else whenText(item.modified) + " · "
            text("$time$size$where") { size(12.px); color(palette.textMuted); ellipsis() }
        }
    }

    // -----------------------------------------------------------------------------------------
    // The trash
    // -----------------------------------------------------------------------------------------

    private fun Div.trashScreen() = underTop(height = BAR.px, bar = { trashBar() }) { room -> trashList(room) }

    private fun Div.trashBar() {
        val palette = theme.palette
        div {
            row(); itemsCenter(); h(BAR.px); px(12.px); flexNone(); gap(6.px)
            topHeading(back = if (!sideBySide()) ({ iconButton("trash-back", AppIcons.Back, "Back") { model.back() } }) else null) { text("Trash") { size(22.px) } }
            if (model.trash.isNotEmpty()) topActions {
                div {
                    id("empty-trash"); h(44.px); px(18.px); row(); center(); cursorPointer(); drop(20f)
                    active { bg(palette.surfacePressed) }
                    onClick {
                        asking = Confirmation(
                            "Empty the trash?", "${model.trash.size} ${if (model.trash.size == 1) "item is" else "items are"} deleted for good.", "Delete",
                        ) { model.emptyTrash() }
                    }
                    text("Empty") { size(14.px); weight(FontWeight.Medium); color(palette.danger) }
                }
            }
        }
    }

    private fun Div.trashList(room: Px) {
        val palette = theme.palette
        text("Files are deleted ${FilesModel.TRASH_DAYS} days after they were moved here.") {
            px(24.px); pt(room); pb(8.px); size(13.px); color(palette.textMuted)
        }
        val trash = model.trash
        if (trash.isEmpty()) {
            div {
                col(); flex1(); center()
                text("The trash is empty.") { color(palette.textMuted) }
            }
            return
        }
        list(count = trash.size, key = { "t-${trash[it].id}" }, estimatedHeight = 110.px, block = { flex1(); pb(96.px) }) { index ->
            val file = trash[index]
            col(); gap(8.px); mx(16.px); my(5.px); p(14.px); drop(18f); bg(palette.surface)
            div {
                row(); itemsCenter(); gap(12.px)
                kindTile(if (file.folder) FileKind.Folder else FileKind.of(file.name), 36f)
                div {
                    col(); flex1(); minW(0.px)
                    text(file.name) { size(15.px); ellipsis() }
                    val from = file.from.substringBeforeLast('/', "").ifEmpty { model.storageName }
                    text("From $from · ${formatSize(file.size)}") { size(12.px); color(palette.textMuted); ellipsis() }
                }
            }
            div {
                row(); itemsCenter(); gap(8.px)
                val days = model.daysLeft(file)
                text(if (days == 1) "1 day left" else "$days days left") { flex1(); size(12.px); color(palette.textMuted) }
                smallButton("restore-${file.id}", "Restore", palette.accent) { model.restore(file) }
                smallButton("forget-${file.id}", "Delete", palette.danger) {
                    asking = Confirmation("Delete ${file.name} for good?", "This cannot be undone.", "Delete") { model.deleteForever(file) }
                }
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Bars at the bottom and dialogs
    // -----------------------------------------------------------------------------------------

    private fun Div.bottomBars() {
        val palette = theme.palette
        val clip = model.clip
        val message = model.message
        if (clip == null && message == null) return
        // Clear of the system's bars and of the keyboard, wherever the screens are.
        floating {
            left(12.px); right(12.px); bottom(16.px); col(); gap(8.px)
            if (message != null) {
                snackbar(
                    message,
                    action = if (model.undoable) "Undo" else null,
                    onAction = model::undo,
                    floating = false,
                    style = { id("message-bar") },
                )
            }
            if (clip != null) {
                val top = model.nav.top
                div {
                    id("paste-bar"); row(); itemsCenter(); gap(8.px); p(8.px); pl(16.px); drop(18f); bg(palette.surface)
                    shadow(rgba(0, 0, 0, 0.2f), 12.px)
                    val n = if (clip.items.size == 1) "1 item" else "${clip.items.size} items"
                    val what = if (clip.move) "Move" else "Copy"
                    text(if (top is FilesScreen.Folder) "$what $n here?" else "$what $n: open a folder") { flex1(); size(14.px); ellipsis() }
                    button("Cancel", ButtonVariant.Ghost) { id("cancel-paste"); onClick { model.cancelClip() } }
                    if (top is FilesScreen.Folder) {
                        button(if (clip.move) "Move here" else "Copy here", ButtonVariant.Primary, enabled = !model.busy) {
                            id("paste"); onClick { model.paste(top.path) }
                        }
                    }
                }
            }
        }
    }

    private fun Div.dialogs() {
        val palette = theme.palette
        val item = renaming
        dialog(item != null || naming, onClose = { renaming = null; naming = false }, title = if (item != null) "Rename" else "New folder") {
            textField(nameText, placeholder = "Name", style = { id("name-field"); includeComposition(); autoFocus() }) { nameText = it }
            div {
                row(); gap(8.px); justifyEnd()
                button("Cancel") { onClick { renaming = null; naming = false } }
                button(if (item != null) "Rename" else "Make", ButtonVariant.Primary, enabled = nameText.isNotBlank()) {
                    id("confirm-name")
                    onClick {
                        val top = model.nav.top
                        if (item != null) model.rename(item, nameText)
                        else if (top is FilesScreen.Folder) model.makeFolder(top.path, nameText)
                        renaming = null
                        naming = false
                    }
                }
            }
        }
        val shown = model.details
        dialog(shown != null, onClose = { model.closeDetails() }, title = "Details") {
            if (shown != null) {
                id("details")
                val rows = buildList {
                    add("Name" to shown.name)
                    add("Kind" to if (shown.folder) "Folder" else kindName(shown))
                    if (shown.folder) {
                        val size = model.detailsSize
                        add("Contains" to if (size == null) "Counting…" else "${size.files} ${if (size.files == 1) "file" else "files"}, ${formatSize(size.bytes)}")
                    } else {
                        add("Size" to "${formatSize(shown.size)} (${grouped(shown.size)} bytes)")
                    }
                    add("Location" to listOf(model.storageName, shown.parent).filter { it.isNotEmpty() }.joinToString("/"))
                    if (shown.modified != 0L) {
                        val day = model.dates.day(shown.modified)
                        add("Modified" to "${model.dates.shortDate(day)}, ${model.dates.time(shown.modified)}")
                    }
                }
                for ((name, value) in rows) {
                    div {
                        col(); gap(2.px)
                        text(name) { size(12.px); color(palette.textMuted) }
                        text(value) { size(15.px) }
                    }
                }
                div {
                    row(); justifyEnd()
                    button("Close") { id("close-details"); onClick { model.closeDetails() } }
                }
            }
        }
    }

    private fun ParentElement.smallButton(key: String, label: String, color: Color, onTap: () -> Unit) = div {
        val palette = theme.palette
        id(key); h(36.px); px(12.px); row(); center(); cursorPointer(); drop(12f)
        active { bg(palette.surfacePressed) }
        onClick { onTap() }
        text(label) { size(14.px); weight(FontWeight.Medium); color(color) }
    }

    /** A file's kind in the singular, with its type: "Image (JPG)". */
    private fun kindName(item: FileItem): String {
        val kind = when (item.kind) {
            FileKind.Image -> "Image"
            FileKind.Video -> "Video"
            FileKind.Audio -> "Audio"
            FileKind.Document -> "Document"
            FileKind.Archive -> "Archive"
            FileKind.Apk -> "APK file"
            else -> "File"
        }
        val ext = item.name.substringAfterLast('.', "")
        return if (ext.isEmpty() || ext == item.name.removePrefix(".")) kind else "$kind (${ext.uppercase()})"
    }

    /** A number with its thousands apart: "1,234,567". */
    private fun grouped(n: Long): String = n.toString().reversed().chunked(3).joinToString(",").reversed()

    /** When a file was changed, short: the time today, the day before. */
    private fun whenText(millis: Long): String {
        val dates = model.dates
        val day = dates.day(millis)
        return if (day == dates.day(dates.now())) dates.time(millis) else dates.shortDate(day)
    }
}

/** The components' icon button at the size of the other apps' bars: 48 pixels, a 24 pixel icon. */
/**
 * [name] in at most [fits] letters, cut in its middle where it is longer: what tells files of one
 * kind apart is at a name's start and at its end, and the ending says what it is
 * (`20261206…512.jpg`). A view cannot measure a text, so the letters are counted.
 */
internal fun shortName(name: String, fits: Int): String {
    if (name.length <= fits) return name
    val dot = name.lastIndexOf('.').takeIf { it > 0 && name.length - it <= 6 } ?: name.length
    val tail = name.substring(maxOf(0, dot - NAME_TAIL))
    val head = fits - 1 - tail.length
    // An ending too long to keep: the start says more than a cut on both sides.
    return if (head < NAME_TAIL) name.take(fits - 1) + "…" else name.take(head) + "…" + tail
}

private fun ParentElement.iconButton(key: String, path: String, label: String, filled: Boolean = false, onTap: (() -> Unit)? = null): Div =
    add(dev.kpui.iconButton(path, label, filled = filled) {
        id(key); size(48.px); p(12.px); keepFocus()
        if (onTap != null) onClick { onTap() }
    })
