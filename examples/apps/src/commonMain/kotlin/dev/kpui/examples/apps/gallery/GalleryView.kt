package dev.kpui.examples.apps.gallery

import dev.kpui.*
import dev.kpui.examples.apps.accessRoom
import dev.kpui.examples.apps.topNotices
import dev.kpui.examples.apps.AppThemes
import dev.kpui.examples.apps.FeedbackButton
import dev.kpui.examples.apps.discardChanges
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.withAppNavigation
import dev.kpui.examples.apps.withAppSnackbars
import dev.kpui.examples.apps.accessGate
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.emptyPage
import dev.kpui.examples.apps.heldSideways
import dev.kpui.examples.apps.moving
import dev.kpui.examples.apps.navigationBeside
import dev.kpui.examples.apps.navigationFrame
import dev.kpui.examples.apps.pageWidth
import dev.kpui.examples.apps.whatsNew
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/** The gallery's light and dark theme, starting in [mode]: the phone's own gallery is plain. */
fun galleryThemes(mode: ThemeMode = ThemeMode.System): Themes = AppThemes(
    light = Theme.light().withAccent(rgb(0x3B6FE0)).withAppNavigation().withAppSnackbars(),
    dark = Theme.dark().withAccent(rgb(0x8AB4F8), onAccent = rgb(0x0B1E3F)).withAppNavigation().withAppSnackbars(),
    mode = mode,
)

/** The space between cells, as thin as the phone's gallery has it. */
// The title row of the library and the bar that takes its place while photos are selected.
private const val TITLE_BAR = 60f
private const val SELECTION_BAR = 56f
private const val ALBUM_BAR = 64f

/** The albums that a search found, under its field, and the line that counts what it found. */
private const val CHIPS_ROW = 46f
private const val COUNT_ROW = 22f
private const val COUNT_TEXT = 12f

private const val GAP = 2f

/** The narrowest a cell gets before the grid takes another column; a phone has four. */
private const val MIN_CELL = 110f

// The key of the box the grids and albums are in.
private const val LIBRARY = "library"

/**
 * The gallery's screen (APPS-ROADMAP.md, G1): the photos and videos as a grid, newest first,
 * under a header for each day. Until it may read them it explains why it needs them.
 */
class GalleryView(val model: GalleryModel, val themes: Themes = galleryThemes()) : View() {
    // Wishes and bugs, as an issue of the project (Feedback.kt).
    private val feedback = FeedbackButton("Photos")

    // What a delete asks before it happens: the phone's gallery asks too.
    private var asking: Confirmation? by state(null)

    // The album whose menu is open and where. The album stays while the menu fades out.
    private var arranging: Album? by state(null)
    private var arrangingAt: Point? by state(null)

    private fun ask(title: String, detail: String, action: String = "Delete", run: () -> Unit) {
        asking = Confirmation(title, detail, action, run = run)
    }

    // What goes into an album once the user says into which; kept while the dialog fades out.
    private var adding: List<MediaItem> by state(emptyList())
    private var addingOpen by state(false)

    // The name asked for: of a new album, which gets [adding], or a new one for [renaming].
    private var renaming: Album? by state(null)
    private var namingOpen by state(false)
    private var albumName by state("")

    private fun addToAlbum(items: List<MediaItem>) {
        adding = items
        // Without an album of one's own there is nothing to choose from yet.
        if (model.ownAlbums.isEmpty()) nameAlbum(null) else addingOpen = true
    }

    private fun nameAlbum(album: Album?) {
        renaming = album
        albumName = album?.name.orEmpty()
        namingOpen = true
    }

    private fun askDelete(album: Album) =
        ask("Delete the album \"${album.name}\"?", "Only the album goes. Its photos and videos stay ${if (model.source.folderName == null) "on the phone" else "where they are"}.", "Delete album") { model.deleteAlbum(album) }

    override fun render(): Element = surface(themes) {
        val shown = model.viewing
        val editor = model.editor
        if (shown != null && editor != null) {
            col()
            // The editor takes the grids' place. Their box stays, empty and hidden, and keeps
            // where each was scrolled to: a list that is in no frame begins at its top again.
            div { id(LIBRARY); hidden() }
            div { editorScreen(editor) }
            return@surface
        }
        col(); relative(); bg(theme.palette.window)
        div { id(LIBRARY); col(); flex1(); minH(0.px); library() }
        // The viewer lies over the grid, which stays as it was: the photo grows from its cell
        // and goes back into it, and the grid keeps where it was scrolled to.
        if (shown != null) child(viewerView)
        model.notice?.let { said ->
            // Just over the bar at the bottom, the tabs' or the viewer's, which keep clear of it.
            snackbar(said.text, action = if (said.undo != null) "Undo" else null, onAction = model::undoNotice,
                style = { id("album-notice"); bottom(8.px) })
        }
        chooseAlbumDialog()
        nameDialog()
        confirmDialog(asking, onClose = { asking = null })
    }

    /** The tabs, the grid and the albums, or the trash or an album open over them (U4). */
    private fun Div.library() {
        // A photo another app opened lies over its album, but back returns to that app: the
        // stack below must not take it (the viewer takes it while it has details to close).
        navHost(model.nav, back = model::back, takesBack = model.nav.canPop && !(model.external && model.viewing != null)) { screen ->
            when (screen) {
                GalleryScreen.Library -> tabsScreen()
                is GalleryScreen.OpenAlbum -> model.albumOf(screen.key)?.let { albumScreen(it) }
                GalleryScreen.Trash -> trashScreen()
                GalleryScreen.Search -> searchScreen()
                is GalleryScreen.Pick -> model.albumOf(screen.key)?.let { pickScreen(it) }
            }
        }
    }

    // Whether the rail beside the tabs' pages shows its labels beside the icons.
    private var railExpanded by state(false)

    /** The tabs: the photos by day, or the albums. */
    private fun Div.tabsScreen() = navigationFrame(
        railExpanded, onWide = { railExpanded = it }, tabs = { tabs() },
        // What is done with the chosen photos takes the place of the bar.
        showsBar = !model.selecting, bar = { id("gallery-tabs"); justifyCenter(); gap(8.px); py(6.px) },
    ) { width ->
        // The title stays at the top, the photos and albums run on under it and the status bar
        // (docs/LOOK.md, "The top is the page's").
        underTop(height = (if (model.selecting) SELECTION_BAR else TITLE_BAR).px, bar = { tabsBar() }) { room -> tabsBody(room, width) }
        if (model.selecting) selectionActions()
    }

    private fun Div.tabsBar() {
        if (model.selecting) selectionBar() else {
            div {
                // The default apps' header (docs/LOOK.md): 60 px, a 24 px title in Medium.
                row(); itemsCenter(); h(60.px); px(12.px); gap(6.px); flexNone()
                topTitle(if (model.tab == GalleryTab.Albums) "Albums" else model.source.folderName ?: "Photos")
                topActions {
                    child(feedback)
                    if (model.access.allowed) {
                        div {
                            id("open-search")
                            size(44.px); center(); flexNone(); cursorPointer()
                            role(Role.Button); label("Search")
                            onClick { model.openSearch() }
                            icon(AppIcons.Search) { size(22.px); stroke(1.8f); color(theme.palette.text) }
                        }
                    }
                    if (model.tab == GalleryTab.Albums && model.access.allowed) {
                        headerButton("new-album", GalleryIcons.Plus, "New album") {
                            adding = emptyList()
                            nameAlbum(null)
                        }
                    }
                    // The trash is under the albums, as the phone's gallery keeps it in its menu.
                    if (model.tab == GalleryTab.Albums && model.source.canTrash) {
                        div {
                            id("open-trash")
                            size(44.px); center(); flexNone(); cursorPointer()
                            role(Role.Button); label("Trash")
                            onClick { model.openTrash() }
                            icon(GalleryIcons.Trash) { size(22.px); stroke(1.8f); color(theme.palette.text) }
                        }
                    }
                    val others = model.source.others
                    if (others.isNotEmpty()) div {
                        flexNone()
                        headerButton("photos-more", GalleryIcons.More, "More") { othersOpen = !othersOpen }
                        menu(othersOpen, onClose = { othersOpen = false }, placement = Placement.BelowEnd) {
                            for (place in others) item(place.name) { model.open(place) }
                        }
                    }
                }
            }
        }
    }

    private fun Div.tabsBody(room: Px, width: Float) {
        val notices = topNotices(room) {
            if (!model.selecting) {
                whatsNew { mx(12.px); mb(8.px) }
                moving { mx(12.px); mb(8.px) }
            }
        }
        accessGate(
            model.access,
            title = "Your photos and videos",
            why = "The app shows the photos and videos on this phone. Nothing leaves the phone.",
            icon = AppIcons.Photo,
            top = notices,
        ) {
            val top = accessRoom(model.access, notices)
            // Each tab's page keeps its place while the other one shows, as Samsung's Gallery
            // does: the page not shown is an empty hidden box under its id, which holds the
            // element state of what was in it (the lists' scroll positions).
            val albums = model.tab == GalleryTab.Albums
            div {
                id("page-photos")
                if (albums) hidden() else { col(); flex1(); minH(0.px); grid(top, width) }
            }
            div {
                id("page-albums")
                if (!albums) hidden() else { col(); flex1(); minH(0.px); albumList(top, width) }
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Selection (G7): a long press selects, a drag goes on selecting, taps add and remove.

    private fun ParentElement.selectionBar() = div {
        id("selection-bar")
        row(); itemsCenter(); gap(6.px); h(SELECTION_BAR.px); px(12.px); flexNone()
        onBack { model.clearSelection() }
        topHeading(back = { headerButton("selection-close", GalleryIcons.Close, "End selecting") { model.clearSelection() } }) { text("${model.selected.size} selected") { size(20.px); weight(FontWeight.Medium); ellipsis() } }
        topActions {
            div {
                id("select-all")
                h(44.px); px(18.px); center(); flexNone(); cursorPointer()
                role(Role.Button); label("Select all")
                onClick { model.toggleAll() }
                text("All") { size(14.px); weight(FontWeight.Medium); color(theme.palette.accent) }
            }
        }
    }

    private fun ParentElement.selectionActions() = div {
        id("selection-actions")
        row(); justifyCenter(); gap(8.px); h(60.px); flexNone(); py(6.px)
        // In place of the tabs while photos are chosen: what was done with them floats above it.
        keepClear()
        val allFavourite = model.selection.all { it.favorite }
        if (model.canChange) {
            action("selection-share", GalleryIcons.Share, "Share") { model.shareSelected() }
            action("selection-favourite", AppIcons.Heart, if (allFavourite) "Unfavourite" else "Favourite") { model.favoriteSelected() }
        }
        action("selection-album", GalleryIcons.AddToAlbum, "Album", "Add to an album") { addToAlbum(model.selection) }
        if (model.album?.own == true) {
            // Out of the album and not deleted, so nothing asks before it: the line that says so has an Undo.
            action("selection-remove", GalleryIcons.TakeOut, "Take out", "Take out of the album") { model.removeFromAlbum(model.selection) }
        }
        if (model.source.canTrash) action("selection-trash", GalleryIcons.Trash, "Delete") {
            val items = model.selection
            ask("Move ${countedMedia(items)} to the trash?", "They stay there for 30 days, then they are deleted for good.", "Move to trash") { model.trashSelected() }
        }
    }

    // Up to five share the width of a phone; [says] is for a screen reader where [label] is short.
    private fun ParentElement.action(key: String, path: String, label: String, says: String = label, onTap: () -> Unit) = div {
        id(key); flex1(); minW(0.px); maxW(96.px); col(); center(); gap(3.px); cursorPointer()
        role(Role.Button); label(says)
        onClick { onTap() }
        icon(path) { size(22.px); stroke(1.8f); color(theme.palette.text) }
        text(label) { size(11.px); weight(FontWeight.Medium); color(theme.palette.text) }
    }

    // The two pages, as the phone's gallery has them at the bottom.
    private fun ParentElement.tabs() {
        tab("tab-photos", AppIcons.Photo, "Photos", GalleryTab.Photos)
        tab("tab-albums", GalleryIcons.Albums, "Albums", GalleryTab.Albums)
    }

    // Two tabs do not share the bar: they stand in its middle, 96 pixels each. In a rail they are as any.
    private fun ParentElement.tab(key: String, path: String, label: String, page: GalleryTab) =
        navigationItem(label, path, selected = model.tab == page, style = { id(key); if (!navigationBeside()) { flexNone(); basis(96.px); gap(3.px) } }) {
            model.show(page)
        }

    // -----------------------------------------------------------------------------------------
    // The albums (G4): a card for each, its newest photo as the cover, two a row on a phone.

    private fun Div.albumList(top: Px, width: Float) {
        val albums = model.shownAlbums
        val hidden = model.hiddenAlbums
        val columns = maxOf(2, ((width - 2 * ALBUM_PAD) / MIN_ALBUM).toInt())
        val side = (width - 2 * ALBUM_PAD - ALBUM_GAP * (columns - 1)) / columns
        val rows = (albums.size + columns - 1) / columns
        // Under the albums a line that opens the hidden ones, and those once it is open.
        val line = if (hidden.isEmpty()) 0 else 1
        val hiddenRows = if (model.showsHidden) (hidden.size + columns - 1) / columns else 0
        list(count = rows + line + hiddenRows, key = { if (it < rows) "albums$it" else "hidden${it - rows}" },
            estimatedHeight = (side + 56f).px, block = { id("albums"); flex1(); fadeFoot(); pt(top); scrollPadding(top = top) }) { index ->
            if (line == 1 && index == rows) {
                hiddenLine(hidden.size)
                return@list
            }
            row(); gap(ALBUM_GAP.px); px(ALBUM_PAD.px); pb(18.px)
            val from = if (index < rows) albums else hidden
            val at = if (index < rows) index else index - rows - line
            for (i in at * columns until minOf(from.size, (at + 1) * columns)) albumCard(from[i], side)
        }
        albumMenu()
    }

    private fun Div.hiddenLine(count: Int) {
        val open = model.showsHidden
        div {
            id("albums-hidden")
            row(); flex1(); itemsCenter(); gap(8.px); px(ALBUM_PAD.px); h(48.px); mb(8.px)
            cursorPointer(); role(Role.Button); label(if (open) "Put the hidden albums away" else "Show the hidden albums")
            onClick { model.toggleHidden() }
            text("Hidden albums") { size(14.px); color(theme.palette.textMuted) }
            text("$count") { flex1(); size(14.px); color(theme.palette.textMuted) }
            icon(if (open) GalleryIcons.Up else GalleryIcons.Down) { size(20.px); stroke(1.8f); color(theme.palette.textMuted) }
        }
    }

    // What a long press or a right click on an album offers.
    private fun Div.albumMenu() {
        val album = arranging
        contextMenu(arrangingAt, onClose = { arrangingAt = null }, style = { minW(190.px) }) {
            if (album == null) return@contextMenu
            val order = model.albumOrder
            section(album.name)
            if (album.key in order.pinned) {
                item("Unpin") { model.pinAlbum(album, false) }
            } else {
                item("Pin to the top") { model.pinAlbum(album, true) }
            }
            if (album.key in order.hidden) {
                item("Show again") { model.hideAlbum(album, false) }
            } else {
                item("Hide album") { model.hideAlbum(album, true) }
            }
            if (album.own) ownAlbumItems(album)
        }
    }

    // What an own album's menu has besides: on its card and in the album itself.
    private fun MenuScope.ownAlbumItems(album: Album) {
        item("Rename") { nameAlbum(album) }
        item("Delete album") { askDelete(album) }
    }

    private fun Div.albumCard(album: Album, side: Float) {
        val palette = theme.palette
        div {
            id("album-${album.key}")
            col(); w(side.px); flexNone(); gap(2.px)
            role(Role.Button); label("${album.name}, ${albumCount(album)}")
            if (album.items.isNotEmpty() || album.own) {
                cursorPointer()
                onClick { model.openAlbum(album) }
            }
            if (album.arrangeable) {
                onContextMenu { arrange(album, it) }
                onLongPress { arrange(album, it) }
            }
            div {
                size(side.px); flexNone(); overflowHidden(); mb(6.px)
                drop(palette.surface, 18f)
                val cover = model.coverOf(album)
                if (cover != null) {
                    img(model.source.thumbnail(cover)) { size(side.px); bg(palette.surfacePressed) }
                } else {
                    // The favourites before the first one: where they will be. Or an own album still empty.
                    div { size(side.px); center(); icon(if (album.own) GalleryIcons.Albums else AppIcons.Heart) { size(36.px); stroke(1.6f); color(palette.textMuted) } }
                }
            }
            div {
                row(); itemsCenter(); gap(4.px)
                if (album.key in model.albumOrder.pinned) {
                    icon(GalleryIcons.Pin) { size(14.px); flexNone(); stroke(1.8f); color(palette.textMuted) }
                }
                text(album.name) { size(15.px); weight(FontWeight.Medium); minW(0.px); ellipsis() }
            }
            text(albumCount(album)) { size(12.px); color(palette.textMuted); ellipsis() }
        }
    }

    private fun arrange(album: Album, event: MouseEvent) {
        arranging = album
        arrangingAt = event.position
    }

    // The trash (G5): what was deleted, the days each has left, and emptying it.
    private fun Div.trashScreen() {
        id("trash")
        underTop(height = ALBUM_BAR.px, bar = { trashBar() }) { room -> trashGrid(room) }
    }

    private fun Div.trashBar() {
        val palette = theme.palette
        val items = model.trashed
        div {
            row(); itemsCenter(); gap(6.px); h(ALBUM_BAR.px); px(12.px); flexNone()
            topHeading(back = { headerButton("trash-back", GalleryIcons.Back, "Back") { model.back() } }) {
                div {
                    col(); minW(0.px)
                    text("Trash") { size(20.px); weight(FontWeight.Medium) }
                    text(if (items.isEmpty()) "Empty" else albumCount(Album("trash", "Trash", items))) { size(12.px); color(palette.textMuted) }
                }
            }
            if (items.isNotEmpty()) topActions {
                div {
                    id("trash-empty")
                    h(44.px); px(18.px); center(); cursorPointer(); flexNone()
                    role(Role.Button); label("Empty the trash")
                    onClick {
                        ask("Empty the trash?", "${countedMedia(items)} ${if (items.size == 1) "is" else "are"} deleted for good. This cannot be undone.") { model.emptyTrash() }
                    }
                    text("Empty") { size(14.px); weight(FontWeight.Medium); color(palette.danger) }
                }
            }
        }
    }

    private fun Div.trashGrid(room: Px) {
        val palette = theme.palette
        val items = model.trashed
        // In the grid and not over it, so that the pictures run on under the bar.
        fun ParentElement.rule() = text("Items are deleted for good after 30 days." + if (model.source.folderName == null) " The phone's own gallery may keep a trash of its own, which is not shown here." else "") {
            px(16.px); pb(10.px); size(12.px); color(palette.textMuted); flexNone()
        }
        if (items.isEmpty()) {
            div { col(); flexNone(); pt(room); rule() }
            div {
                col(); flex1(); center(); gap(10.px)
                icon(GalleryIcons.Trash) { size(40.px); stroke(1.4f); color(palette.textMuted) }
                text("Nothing in the trash.") { color(palette.textMuted) }
            }
            return
        }
        val width = pageWidth()
        val columns = maxOf(4, (width / MIN_CELL).toInt())
        val side = (width - GAP * (columns - 1)) / columns
        val rows = (items.size + columns - 1) / columns
        list(count = rows + 1, key = { if (it == 0) "trash-rule" else "trash${it - 1}" }, estimatedHeight = side.px,
            block = { id("trash-grid"); flex1(); fadeFoot(); pt(room); scrollPadding(top = room) }) { index ->
            if (index == 0) {
                rule()
                return@list
            }
            row(); gap(GAP.px); h((side + GAP).px); pb(GAP.px)
            for (i in (index - 1) * columns until minOf(items.size, index * columns)) {
                val item = items[i]
                cell(item, side)
            }
        }
    }

    // An album open: its name and counts over its media, without day headers.
    private fun Div.albumScreen(album: Album) {
        id("album")
        // The album's photos run on under its bar and the status bar (docs/LOOK.md, "The top is the page's").
        underTop(height = (if (model.selecting) SELECTION_BAR else ALBUM_BAR).px, bar = { albumBar(album) }) { room -> albumBody(album, room) }
        if (model.selecting) selectionActions()
    }

    private fun Div.albumBar(album: Album) {
        if (model.selecting) selectionBar() else div {
            row(); itemsCenter(); gap(6.px); h(ALBUM_BAR.px); px(12.px); flexNone()
            topHeading(back = { headerButton("album-back", GalleryIcons.Back, "Back") { model.back() } }) {
                div {
                    col(); minW(0.px)
                    text(album.name) { size(20.px); weight(FontWeight.Medium); ellipsis() }
                    text(albumCount(album)) { size(12.px); color(theme.palette.textMuted) }
                }
            }
            if (album.own) topActions {
                headerButton("album-add", GalleryIcons.Plus, "Add photos") { model.pickFor(album) }
                div {
                    flexNone()
                    headerButton("album-more", GalleryIcons.More, "More") { albumMenuOpen = !albumMenuOpen }
                    menu(albumMenuOpen, onClose = { albumMenuOpen = false }, placement = Placement.BelowEnd) { ownAlbumItems(album) }
                }
            }
        }
    }

    private fun Div.albumBody(album: Album, room: Px) {
        if (album.items.isEmpty()) {
            div {
                col(); flex1(); center(); gap(14.px); px(32.px); pt(room)
                icon(GalleryIcons.Albums) { size(40.px); stroke(1.4f); color(theme.palette.textMuted) }
                text("Nothing in this album yet.") { color(theme.palette.textMuted); textCenter() }
                button("Add photos", ButtonVariant.Primary) { id("album-fill"); onClick { model.pickFor(album) } }
            }
            return
        }
        mediaGrid("album-grid", albumGridList, room) { model.albumRows(it) }
    }

    // Whether the menu with the other places for photos is open.
    private var othersOpen by state(false)

    // Whether the menu of the own album open is.
    private var albumMenuOpen by state(false)

    private fun ParentElement.headerButton(key: String, path: String, label: String, onTap: () -> Unit) = div {
        id(key)
        size(44.px); center(); flexNone(); cursorPointer()
        role(Role.Button); label(label)
        onClick { onTap() }
        icon(path) { size(22.px); stroke(1.8f); color(theme.palette.text) }
    }

    // -----------------------------------------------------------------------------------------
    // The user's own albums (G4): choosing photos for one, choosing one for photos, its name.

    // All photos that are not in [album] yet, by day; taps select from the start.
    private fun Div.pickScreen(album: Album) {
        id("pick")
        underTop(height = ALBUM_BAR.px, bar = { pickBar(album) }) { room -> pickGrid(album, room) }
    }

    private fun Div.pickBar(album: Album) {
        val palette = theme.palette
        val count = model.selected.size
        div {
            row(); itemsCenter(); gap(6.px); h(ALBUM_BAR.px); px(12.px); flexNone()
            topHeading(back = { headerButton("pick-close", GalleryIcons.Close, "Cancel") { model.back() } }) {
                div {
                    col(); minW(0.px)
                    text(if (count == 0) "Choose photos" else "$count selected") { size(20.px); weight(FontWeight.Medium); ellipsis() }
                    text("For ${album.name}") { size(12.px); color(palette.textMuted); ellipsis() }
                }
            }
            button("Add", ButtonVariant.Primary, enabled = count > 0) { id("pick-add"); flexNone(); onClick { model.addPicked() } }
        }
    }

    private fun Div.pickGrid(album: Album, room: Px) {
        val palette = theme.palette
        if (album.items.size == model.media.size) {
            div {
                col(); flex1(); center(); px(32.px); pt(room)
                text("All photos are in this album.") { color(palette.textMuted); textCenter() }
            }
            return
        }
        mediaGrid("pick-grid", pickGridList, room) { model.pickRows(album, it) }
    }

    private fun Div.chooseAlbumDialog() {
        dialog(addingOpen, onClose = { addingOpen = false }, title = "Add to an album") {
            val palette = theme.palette
            div {
                id("choose-album"); col(); mx((-8).px); maxH(320.px); overflowYScroll()
                albumRow("choose-new", "New album", null, null) {
                    addingOpen = false
                    nameAlbum(null)
                }
                for (album in model.ownAlbums) {
                    albumRow("choose-${album.key}", album.name, albumCount(album), model.coverOf(album)) {
                        addingOpen = false
                        model.addToAlbum(album, adding)
                    }
                }
            }
            div {
                row(); justifyEnd()
                button("Cancel") { id("choose-cancel"); onClick { addingOpen = false } }
            }
        }
    }

    private fun Div.albumRow(key: String, name: String, count: String?, cover: MediaItem?, onTap: () -> Unit) = div {
        val palette = theme.palette
        id(key); row(); itemsCenter(); gap(12.px); px(8.px); py(6.px); flexNone(); rounded(12.px); cursorPointer()
        role(Role.Button); label(if (count == null) name else "$name, $count")
        hover { bg(palette.surfacePressed.withAlpha(0.5f)) }
        active { bg(palette.surfacePressed) }
        onClick { onTap() }
        div {
            size(44.px); flexNone(); center(); overflowHidden(); rounded(10.px); bg(palette.surfacePressed)
            if (cover != null) {
                img(model.source.thumbnail(cover)) { size(44.px) }
            } else {
                icon(if (count == null) GalleryIcons.Plus else GalleryIcons.Albums) { size(20.px); stroke(1.8f); color(palette.textMuted) }
            }
        }
        div {
            col(); flex1(); minW(0.px)
            text(name) { size(15.px); weight(FontWeight.Medium); ellipsis() }
            if (count != null) text(count) { size(12.px); color(palette.textMuted); ellipsis() }
        }
    }

    private fun Div.nameDialog() {
        val album = renaming
        dialog(namingOpen, onClose = { namingOpen = false }, title = if (album == null) "New album" else "Rename the album") {
            val problem = model.nameProblem(albumName, album)
            val done = {
                if (album != null) {
                    if (model.renameAlbum(album, albumName)) namingOpen = false
                } else {
                    val made = model.createAlbum(albumName, adding)
                    if (made != null) {
                        namingOpen = false
                        // Made to be filled: it opens with the way to its photos.
                        if (adding.isEmpty()) model.openAlbum(made)
                    }
                }
            }
            if (album == null && adding.isEmpty()) {
                text("An album is a list of photos. They stay in their folders, and one can be in several albums.") { size(13.px); color(theme.palette.textMuted) }
            }
            textField(albumName, placeholder = "Name", style = {
                id("album-name"); includeComposition(); w(100.percent); autoFocus(); selectAllOnFocus()
                onSubmit { done() }
            }) { albumName = it }
            if (problem != null) text(problem) { size(13.px); color(theme.palette.danger) }
            div {
                row(); gap(8.px); justifyEnd()
                button("Cancel") { id("name-cancel"); onClick { namingOpen = false } }
                button(if (album == null) "Create" else "Rename", ButtonVariant.Primary, enabled = albumName.isNotBlank() && problem == null) {
                    id("name-done"); onClick { done() }
                }
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // The search (G8): the places while the query is empty, else what it finds.

    private fun Div.searchScreen() {
        id("search")
        val asked = model.query.isNotBlank()
        val counted = asked && model.found.isNotEmpty()
        val chips = asked && model.foundAlbums.isNotEmpty()
        // What was found stays at the top with the field, and the photos run on under both.
        val height = (if (model.selecting) SELECTION_BAR else ALBUM_BAR) + (if (chips) CHIPS_ROW else 0f) + (if (counted) countRow() else 0f)
        underTop(height = height.px, bar = {
            searchBar()
            if (chips) foundAlbums()
            if (counted) div {
                row(); h(countRow().px); px(12.px); flexNone()
                topHeading {
                    minH(0.px); px(8.px)
                    text(albumCount(Album("found", "Found", model.found))) { size(COUNT_TEXT.px); color(theme.palette.textMuted) }
                }
            }
        }) { room -> searchBody(room) }
        if (counted && model.selecting) selectionActions()
    }

    // As high as the line in it with the phone's text size.
    private fun countRow(): Float = COUNT_ROW - COUNT_TEXT + SystemAppearance.fontScale.scale(COUNT_TEXT)

    private fun Div.searchBar() {
        val palette = theme.palette
        if (model.selecting) selectionBar() else div {
            row(); itemsCenter(); gap(8.px); h(ALBUM_BAR.px); px(12.px); flexNone()
            topActions { headerButton("search-back", GalleryIcons.Back, "Back") { model.back() } }
            // What can be searched by stands in the field, where the eye is, not in a line under it.
            val by = if (model.townNames) "Album, month, year, place or file name" else "Album, month, year or file name"
            textField(model.query, placeholder = by, style = {
                includeComposition(); id("search-field"); flex1(); h(44.px); px(16.px); minW(0.px); drop(palette.surface, 20f)
                floatingEdge()
                autoFocus()
            }) { model.query = it }
        }
    }

    private fun Div.foundAlbums() {
        val palette = theme.palette
        div {
            id("search-albums")
            row(); gap(8.px); h(CHIPS_ROW.px); px(16.px); pb(10.px); flexNone(); overflowXScroll()
            for (album in model.foundAlbums) {
                div {
                    id("search-album-${album.key}")
                    row(); itemsCenter(); gap(6.px); h(36.px); px(14.px); flexNone(); cursorPointer()
                    drop(palette.surface, 18f); floatingEdge()
                    role(Role.Button); label("${album.name}, ${albumCount(album)}")
                    onClick { model.openAlbum(album) }
                    icon(if (album.key.startsWith("place:")) GalleryIcons.Place else GalleryIcons.Albums) {
                        size(16.px); stroke(1.8f); color(palette.textMuted)
                    }
                    text(album.name) { size(14.px); weight(FontWeight.Medium) }
                    text("${album.items.size}") { size(12.px); color(palette.textMuted) }
                }
            }
        }
    }

    private fun Div.searchBody(room: Px) {
        val palette = theme.palette
        if (model.query.isBlank()) {
            placesList(room)
            return
        }
        if (model.found.isEmpty()) {
            div {
                col(); flex1(); center(); gap(10.px); px(32.px); pt(room)
                icon(AppIcons.Search) { size(40.px); stroke(1.4f); color(palette.textMuted) }
                text("Nothing found for \"${model.query.trim()}\".") { color(palette.textMuted); textCenter() }
            }
            return
        }
        mediaGrid("search-grid", searchGridList, room) { model.foundRows(it) }
    }

    // The places as cards, as the albums are, under a line on how far finding them has got.
    private fun Div.placesList(room: Px) {
        val palette = theme.palette
        val places = model.places
        val status = when (model.placesState) {
            PlacesState.NotAllowed -> "The app may not read where the photos were taken. Allow it in the app's settings to see the places."
            PlacesState.Done -> if (places.isEmpty()) "None of the photos says where it was taken." else null
            else -> if (model.placesTotal > 0) "Finding places: ${model.placesRead} of ${model.placesTotal} photos read." else null
        }
        val width = pageWidth()
        val columns = maxOf(2, ((width - 2 * ALBUM_PAD) / MIN_ALBUM).toInt())
        val side = (width - 2 * ALBUM_PAD - ALBUM_GAP * (columns - 1)) / columns
        val rows = (places.size + columns - 1) / columns
        list(count = rows + 1, key = { if (it == 0) "places-head" else "places$it" }, estimatedHeight = (side + 56f).px,
            block = { id("places"); flex1(); pt(room); scrollPadding(top = room) }) { index ->
            if (index == 0) {
                col(); gap(4.px); px(20.px); pt(4.px); pb(14.px)
                if (places.isNotEmpty() || status != null) text("Places") { size(17.px); weight(FontWeight.Medium) }
                if (status != null) text(status) { size(13.px); color(palette.textMuted) }
                // Once there is something to name, and always while it is on, to turn it off.
                if (model.canNameTowns && (places.isNotEmpty() || model.townNames)) townNamesSwitch()
                return@list
            }
            row(); gap(ALBUM_GAP.px); px(ALBUM_PAD.px); pb(18.px)
            val r = index - 1
            for (i in r * columns until minOf(places.size, (r + 1) * columns)) albumCard(places[i], side)
        }
    }

    // The names come from Android, which on most phones asks Google: the switch says so before
    // anything is asked, and it is off until the user turns it on.
    private fun ParentElement.townNamesSwitch() = div {
        row(); itemsCenter(); gap(16.px); pt(8.px)
        div {
            col(); flex1(); minW(0.px); gap(2.px)
            text("Show town names") { size(16.px) }
            text("Android looks them up, on most phones at Google. It is told where your photos were taken, but gets no photos.") {
                size(13.px); color(theme.palette.textMuted)
            }
        }
        switch(model.townNames, style = { id("town-names"); label("Show town names") }) { model.showTownNames(it) }
    }

    private fun Div.grid(top: Px, width: Float) {
        if (model.loaded && model.media.isEmpty()) {
            div {
                pt(top)
                if (model.source.folderName == null) emptyPage("No photos yet.", "Photos and videos you take with the camera, or save from other apps, show up here.")
                else emptyPage("No photos here.", "Neither this folder nor those in it have pictures or videos.")
            }
            return
        }
        val progress = model.source.progress
        if (!model.loaded && progress != null) {
            val palette = theme.palette
            div {
                flex1(); center(); pt(top)
                text("${progress.first} of ${progress.second} photos read.") { size(14.px); color(palette.textMuted) }
            }
            return
        }
        mediaGrid("grid", gridList, top, width) { model.rows(it) }
    }

    // The grids' lists, kept across renders: the fast scroller and a pinch move them.
    private val gridList = ListHandle()
    private val albumGridList = ListHandle()
    private val searchGridList = ListHandle()
    private val pickGridList = ListHandle()

    /**
     * A grid of media rows ([rowsFor] builds them for a column count): selecting by long press
     * and drag, a fast scroller along the right edge, and a pinch that changes the columns.
     * It is [width] wide.
     */
    private fun Div.mediaGrid(key: String, handle: ListHandle, top: Px = 0.px, width: Float = pageWidth(), rowsFor: (Int) -> List<GridRow>) {
        val columns = model.columnsFor(width, MIN_CELL)
        val side = cellSide(width, columns)
        val rows = rowsFor(columns)
        div {
            col(); flex1(); minH(0.px)
            onPinch { event -> pinch(event, handle, width, rowsFor) }
            // Here and not on the cells: the one pressed scrolls out of the list, and is gone
            // then, while the finger still selects.
            onMouseMove { event -> if (event.isDragging && drag != null) dragTo(event, rows, side, handle, top.value) else event.propagate() }
            onMouseUp { event ->
                endDrag()
                event.propagate()
            }
            onPressCancel { endDrag() }
            list(count = rows.size, key = { rows[it].key }, estimatedHeight = side.px, handle = handle,
                block = { id(key); flex1(); fadeFoot(); pt(top); scrollPadding(top = top) }) { index ->
                when (val row = rows[index]) {
                    is GridRow.Header -> header(row)
                    is GridRow.Cells -> cells(row, side, selects = true)
                }
            }
            if (rows.size > FAST_SCROLL_ROWS) fastScroller(rows, side, handle, top, width)
        }
    }

    private fun cellSide(width: Float, columns: Int): Float = (width - GAP * (columns - 1)) / columns

    private fun rowHeight(row: GridRow, side: Float): Float = if (row is GridRow.Header) HEADER else side + GAP

    // The item of [rows] at [y] below the list's top edge and at [x] from its left edge, from
    // where the list is scrolled to now; a header gives the first item after it.
    private fun itemIndexAt(rows: List<GridRow>, side: Float, handle: ListHandle, x: Float, y: Float): Int {
        if (rows.isEmpty()) return -1
        var r = handle.firstVisibleIndex.coerceIn(0, rows.lastIndex)
        var top = -handle.firstVisibleOffset
        while (r < rows.lastIndex && y >= top + rowHeight(rows[r], side)) {
            top += rowHeight(rows[r], side)
            r++
        }
        return cellIndex(rows, r, x, side)
    }

    private fun cellIndex(rows: List<GridRow>, r: Int, x: Float, side: Float): Int {
        val row = rows[r] as? GridRow.Cells ?: rows.getOrNull(r + 1) as? GridRow.Cells ?: rows.getOrNull(r - 1) as? GridRow.Cells ?: return -1
        val col = (x / (side + GAP)).toInt().coerceIn(0, row.items.lastIndex)
        return row.first + col
    }

    // A finger that selects by dragging: the item it began on, what was selected before, where
    // it is now in the grid's box, and how fast the grid scrolls under it, in pixels a second.
    private class SelectDrag(val anchor: Int, val base: Set<Long>, val startY: Float) {
        var x = 0f
        var y = 0f
        var moved = false
        var speed = 0f
        var scrolling: Job? = null
    }

    private var drag: SelectDrag? = null

    private fun startDrag(item: MediaItem, event: MouseEvent) {
        endDrag()
        model.select(item)
        drag = SelectDrag(model.shown.indexOfFirst { it.id == item.id }, model.selected, event.position.y)
    }

    private fun endDrag() {
        drag?.scrolling?.cancel()
        drag = null
    }

    // [top] is the room of the bar over the grid's top, which its rows begin below.
    private fun dragTo(event: MouseEvent, rows: List<GridRow>, side: Float, handle: ListHandle, top: Float) {
        val drag = drag ?: return
        if (drag.anchor < 0) return
        val height = event.bounds.height - top
        drag.x = event.position.x - event.bounds.left
        // Past an edge counts as at it: what lies beyond is selected as it comes into view.
        drag.y = (event.position.y - event.bounds.top - top).coerceIn(0f, height)
        selectTo(drag, rows, side, handle)
        // A long press near an edge is no wish to scroll; only a finger that went somewhere is.
        if (abs(event.position.y - drag.startY) > EDGE_SLOP) drag.moved = true
        // The nearer to the edge, or past it, the faster.
        val zone = minOf(EDGE, height / 4)
        val into = when {
            !drag.moved -> 0f
            drag.y < zone -> -((zone - drag.y) / zone).coerceAtMost(1f)
            drag.y > height - zone -> ((drag.y - height + zone) / zone).coerceAtMost(1f)
            else -> 0f
        }
        drag.speed = into * EDGE_SPEED
        if (drag.speed == 0f) {
            drag.scrolling?.cancel()
            drag.scrolling = null
        } else if (drag.scrolling == null) {
            drag.scrolling = launch {
                while (true) {
                    delay(FRAME_MILLIS)
                    if (!scrollBy(drag.speed * FRAME_MILLIS / 1000f, rows, side, handle)) continue
                    // The finger rests, and what is under it changes.
                    selectTo(drag, rows, side, handle)
                }
            }
        }
    }

    private fun selectTo(drag: SelectDrag, rows: List<GridRow>, side: Float, handle: ListHandle) {
        val target = itemIndexAt(rows, side, handle, drag.x, drag.y)
        if (target >= 0) model.selectRange(drag.base, drag.anchor, target)
    }

    // Scrolls the grid by [by] pixels; `false` where it ends.
    private fun scrollBy(by: Float, rows: List<GridRow>, side: Float, handle: ListHandle): Boolean {
        var row = handle.firstVisibleIndex
        var offset = handle.firstVisibleOffset
        if (row !in rows.indices || by > 0f && handle.isAtEnd || by < 0f && row == 0 && offset <= 0f) return false
        offset += by
        while (offset < 0f && row > 0) offset += rowHeight(rows[--row], side)
        while (row < rows.lastIndex && offset >= rowHeight(rows[row], side)) offset -= rowHeight(rows[row++], side)
        handle.scrollToItem(row, offset.coerceAtLeast(0f))
        return true
    }

    // The fast scroller: where along the edge the finger is (0 to 1) while it drags, and the
    // strip's height.
    private var scrubAt: Float? by state(null)
    private var scrubHeight by state(0f)

    private fun Div.fastScroller(rows: List<GridRow>, side: Float, handle: ListHandle, top: Px, width: Float) {
        val palette = theme.palette
        div {
            id("fast-scroller")
            // Below the bar that floats over the grid, which takes the taps there.
            absolute(); right(0.px); top(top); bottom(0.px); w(SCROLLER_W.px)
            // For a finger only: a screen reader scrolls the list itself, and the cells under
            // the strip are its buttons.
            role(Role.None)
            // A finger moving along the edge scrubs instead of scrolling the list beneath.
            onDrag { drag ->
                if (drag.phase == GesturePhase.End) {
                    scrubAt = null
                    return@onDrag
                }
                val at = (drag.localPosition.y / drag.bounds.height).coerceIn(0f, 1f)
                scrubHeight = drag.bounds.height
                scrubAt = at
                handle.scrollToItem((at * (rows.size - 1)).toInt())
            }
            // A tap on the strip is a tap on the cell beneath it.
            onClick { event ->
                // The strip is at the grid's right edge, wherever the grid begins.
                val x = width - SCROLLER_W + event.position.x - event.bounds.left
                val index = itemIndexAt(rows, side, handle, x, event.position.y - event.bounds.top)
                val item = model.shown.getOrNull(index) ?: return@onClick
                if (model.selecting) model.toggleSelected(item) else model.open(item)
            }
            val at = scrubAt
            if (at == null) child(handle, { ScrollPlace(handle) }) { it.rows = rows.size }
            else {
                val row = rows[(at * (rows.size - 1)).toInt()]
                val first = when (row) {
                    is GridRow.Cells -> row.items.first()
                    is GridRow.Header -> model.shown.firstOrNull { model.dates.day(it.taken) == row.day }
                }
                val top = at * (scrubHeight - THUMB_H)
                div {
                    id("fast-scroller-thumb")
                    absolute(); right(2.px); top(top.px); w(6.px); h(THUMB_H.px); roundedFull(); bg(palette.accent)
                }
                if (first != null) {
                    div {
                        // A width of its own: an absolute box without one shrinks its text to
                        // the first word (FEEDBACK.md).
                        absolute(); right(18.px); top((top + THUMB_H / 2 - 18).px)
                        w(BUBBLE_W.px); h(36.px); px(14.px); center()
                        drop(palette.surface, 18f)
                        text(model.monthOf(model.dates.day(first.taken))) { size(14.px); weight(FontWeight.SemiBold); maxLines(1) }
                    }
                }
            }
        }
    }

    /**
     * Where the grid is among its rows, beside it while it scrolls and a moment after. It reads
     * where the list is, so it renders again as that changes, and the grid does not.
     */
    private class ScrollPlace(private val list: ListHandle) : View() {
        var rows by state(0)

        // Where the list lay still last, once it was shown; elsewhere it moves, or did a moment ago.
        private var restsAt = -1
        private var seenAt = -1
        private var resting: Job? = null

        override fun render(): Element = div {
            absolute(); right(0.px); top(0.px); bottom(0.px); w(SCROLLER_W.px)
            val first = list.firstVisibleIndex
            if (restsAt < 0) restsAt = first
            val moving = first != restsAt
            if (first != seenAt) {
                seenAt = first
                resting?.cancel()
                resting = launch {
                    delay(PLACE_MILLIS)
                    restsAt = first
                    notify()
                }
            }
            // From one end of the strip to the other, however many rows are in view at once.
            val way = rows - 1 - (list.lastVisibleIndex - first)
            val at = if (way > 0) (first.toFloat() / way).coerceIn(0f, 1f) else 0f
            div {
                id("fast-scroller-place")
                absolute(); right(2.px); top(Fraction(at)); mt((-THUMB_H * at).px); w(6.px); h(THUMB_H.px); roundedFull()
                bg(theme.palette.textMuted)
                animate(if (moving) 1f else 0f, if (moving) PLACE_IN else PLACE_OUT) { t -> if (t == 0f) hidden() else opacity(t * 0.7f) }
            }
        }
    }

    // A pinch: the scale since the columns last changed, and the item under the fingers.
    private var pinchScale = 1f

    private fun pinch(event: PinchEvent, handle: ListHandle, width: Float, rowsFor: (Int) -> List<GridRow>) {
        if (event.phase != GesturePhase.Move) {
            pinchScale = 1f
            return
        }
        pinchScale *= event.scale
        val by = when {
            pinchScale > PINCH_STEP -> -1
            pinchScale < 1f / PINCH_STEP -> 1
            else -> return
        }
        pinchScale = 1f
        val before = model.columnsFor(width, MIN_CELL)
        val y = event.position.y - event.bounds.top
        val anchor = itemIndexAt(rowsFor(before), cellSide(width, before), handle, event.position.x - event.bounds.left, y)
        if (!model.pinchColumns(by, width, MIN_CELL) || anchor < 0) return
        // The photo under the fingers stays about where it was.
        val after = model.columnsFor(width, MIN_CELL)
        val rows = rowsFor(after)
        val row = rows.indexOfFirst { it is GridRow.Cells && anchor >= it.first && anchor < it.first + it.items.size }
        if (row < 0) return
        val above = (y / (cellSide(width, after) + GAP)).toInt()
        handle.scrollToItem(maxOf(0, row - above))
    }

    private fun Div.header(row: GridRow.Header) {
        row(); itemsEnd(); h(HEADER.px); px(16.px); pb(10.px)
        text(row.label) { flex1(); size(15.px); weight(FontWeight.Medium) }
        if (model.selecting) {
            // As the phone's gallery: a day's check selects all of it.
            val all = model.daySelected(row.day)
            div {
                id("day-${row.day}")
                size(28.px); center(); cursorPointer(); flexNone(); touchOutset(10.px)
                role(Role.Checkbox); label("Select ${row.label}")
                onClick { model.toggleDay(row.day) }
                check(all, onPicture = false)
            }
        }
    }

    // A round check: white on a picture, in the text's colour on the page.
    private fun Div.check(on: Boolean, onPicture: Boolean = true) {
        val palette = theme.palette
        div {
            size(22.px); roundedFull(); center()
            if (on) bg(palette.accent) else border(2.px, if (onPicture) rgb(0xFFFFFF).withAlpha(0.9f) else palette.textMuted)
            if (!on && onPicture) bg(rgb(0x000000).withAlpha(0.15f))
            if (on) icon(GalleryIcons.Check) { size(14.px); stroke(2.4f); color(palette.onAccent) }
        }
    }

    private fun Div.cells(row: GridRow.Cells, side: Float, selects: Boolean = false) {
        row(); gap(GAP.px); h((side + GAP).px); pb(GAP.px)
        for (item in row.items) cell(item, side, if (selects) { e -> startDrag(item, e) } else null)
    }

    private fun Div.cell(item: MediaItem, side: Float, onSelectStart: ((MouseEvent) -> Unit)? = null) {
        val palette = theme.palette
        val selected = item.id in model.selected
        div {
            id("media-${item.id}")
            w(side.px); h(side.px); flexNone()
            cursorPointer()
            // A picture has no words of its own: without these a screen reader reads a grid of
            // nameless buttons.
            role(Role.Button); label(model.spoken(item))
            if (model.selecting && onSelectStart != null) selected(selected)
            onClick { if (model.selecting && onSelectStart != null) model.toggleSelected(item) else openFromCell(item, it) }
            if (onSelectStart != null) {
                onLongPress { onSelectStart(it) }
                onContextMenu { if (model.selecting) model.toggleSelected(item) else onSelectStart(it) }
            }
            img(model.source.thumbnail(item)) { size(side.px); bg(palette.surfacePressed) }
            if (model.selecting && onSelectStart != null) {
                if (selected) div { absolute(); inset(0.px); bg(palette.accent.withAlpha(0.22f)) }
                div { absolute(); left(6.px); top(6.px); check(selected) }
            }
            if (item.expires > 0) {
                div {
                    absolute(); right(6.px); top(6.px)
                    px(5.px); py(2.px); rounded(4.px)
                    bg(rgb(0x000000).withAlpha(0.45f))
                    text(model.daysLeft(item)) { size(11.px); weight(FontWeight.SemiBold); color(rgb(0xFFFFFF)) }
                }
            }
            if (item.favorite && item.expires == 0L) {
                icon(AppIcons.Heart) { absolute(); right(6.px); top(6.px); size(14.px); color(rgb(0xFFFFFF)) }
            }
            if (item.video) {
                // As the phone's gallery: a play mark and the length, bottom left, on a shade
                // that keeps it readable on a white picture.
                div {
                    absolute(); left(6.px); bottom(6.px)
                    row(); itemsCenter(); gap(3.px); px(5.px); py(2.px); rounded(4.px)
                    bg(rgb(0x000000).withAlpha(0.35f))
                    icon(AppIcons.Play) { size(10.px); color(rgb(0xFFFFFF)) }
                    if (item.durationMillis > 0) text(model.durationOf(item.durationMillis)) { size(11.px); weight(FontWeight.SemiBold); color(rgb(0xFFFFFF)) }
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // The viewer (G2) and the editor (G9). Both are dark whatever the theme, as a phone's
    // gallery has them: a photo looks right on black.

    // The viewer lies over the grid as a view of its own: the gestures redraw only it, and the
    // grid under it keeps where it was scrolled to.
    private val viewerView = Viewer()

    /**
     * The viewer's gestures (G2): the pages follow a sideways finger and glide to the next photo
     * after it, a pinch or a double tap zooms, a zoomed photo pans and hands the drag to the
     * pages at its edge, a pull down closes the photo back into its cell and a pull up opens the
     * details. kpui has no zoom container (K9) or pager (K11) yet, so this places the pages and
     * the photo itself, with `left`, `top` and sizes (FEEDBACK.md, gallery 24).
     */
    private inner class Viewer : View() {
        var zoom by state(PhotoZoom())
        // Which opening and photo [zoom] belongs to: any other shows at its fitted size.
        var zoomOf: Pair<Int, Long>? = null
        var swipe by state(0f)
        var swiping by state(false)

        // How fast the finger let go of the strip, or of the photo it pulled, in pixels a second.
        var swipeSpeed by state(0f)
        var pullSpeed by state(0f)
        var pull by state(0f)
        var pulling by state(false)
        var closing by state(false)
        // The opening in which a tap hid the bars; they show again in the next.
        var barsHidden by state(-1)
        // The pictures that could not be read, for the message instead of a black screen.
        var unreadable by state(emptySet<Any>())
        var drag = StageDrag.None
        var downX = 0f
        var downY = 0f
        var lastX = 0f
        var lastY = 0f
        // Whether the press moved: its release is then no tap.
        var moved = false
        var tapJob: Job? = null
        // The page the strip started at in this opening: pages are placed from it, so that the
        // numbers stay small however far into the library a photo is.
        var baseIndex = 0
        var baseOpened = -1

        override fun render(): Element = div {
            val item = model.viewing ?: return@div
            viewerParts(item)
        }

        fun zoomFor(item: MediaItem): PhotoZoom = if (zoomOf == (model.opened to item.id)) zoom else PhotoZoom()

        fun setZoom(item: MediaItem, value: PhotoZoom) {
            zoomOf = model.opened to item.id
            zoom = value
        }

        val barsShown: Boolean get() = barsHidden != model.opened

        fun down(event: MouseEvent) {
            if (closing) return
            downX = event.position.x
            downY = event.position.y
            lastX = downX
            lastY = downY
            moved = false
            drag = StageDrag.Undecided
        }

        fun move(event: MouseEvent, item: MediaItem, stage: Size) {
            if (drag == StageDrag.None) return
            val x = event.position.x
            val y = event.position.y
            var dx = x - lastX
            var dy = y - lastY
            lastX = x
            lastY = y
            if (drag == StageDrag.Undecided) {
                val tx = x - downX
                val ty = y - downY
                if (abs(tx) < DRAG_SLOP && abs(ty) < DRAG_SLOP) return
                moved = true
                drag = when {
                    zoomFor(item).zoomed -> StageDrag.Pan
                    abs(tx) >= abs(ty) -> StageDrag.Pages
                    else -> StageDrag.Pull
                }
                // The way the finger went before it was clear what it does counts too.
                dx = tx
                dy = ty
            }
            when (drag) {
                StageDrag.Pages -> follow(dx)
                StageDrag.Pan -> pan(dx, dy, item, stage)
                StageDrag.Pull -> {
                    pulling = true
                    pull += dy
                }
                else -> {}
            }
        }

        // The pages follow the finger; past the first or the last photo only a third as far.
        fun follow(dx: Float) {
            val next = swipe + dx
            val end = (next < 0f && model.neighbour(1) == null) || (next > 0f && model.neighbour(-1) == null)
            swiping = true
            swipe = if (end) swipe + dx / 3f else next
        }

        // A zoomed photo moves as far as its edges allow; the rest of a sideways drag moves the
        // pages, and moving back takes the pages back before the photo moves again.
        fun pan(dx: Float, dy: Float, item: MediaItem, stage: Size) {
            var restX = dx
            if (swipe != 0f) {
                val s = swipe + dx
                if (s != 0f && (s > 0f) == (swipe > 0f)) {
                    swipe = s
                    return
                }
                swipe = 0f
                restX = s
            }
            val fit = fitted(item.width, item.height, stage)
            val (panned, rest) = zoomFor(item).panned(restX, dy, fit, stage)
            setZoom(item, panned)
            if (rest != 0f) follow(rest)
        }

        fun up(event: MouseEvent, item: MediaItem, stage: Size) {
            when (drag) {
                StageDrag.Pages, StageDrag.Pan -> if (swiping) settle(event.velocityX, stage.width)
                StageDrag.Pull -> endPull(event.velocityY, stage.height)
                else -> {}
            }
            drag = StageDrag.None
        }

        // Past a part of the width, or flicked that way, the next photo; else back.
        fun settle(velocity: Float, width: Float) {
            val turn = width * PAGE_TURN
            val by = when {
                swipe < -turn || (velocity < -FLING && swipe < 0f) -> 1
                swipe > turn || (velocity > FLING && swipe > 0f) -> -1
                else -> 0
            }
            // Past the first or the last photo the strip moved a third as fast as the finger.
            val end = (swipe < 0f && model.neighbour(1) == null) || (swipe > 0f && model.neighbour(-1) == null)
            swipeSpeed = if (end) velocity / 3f else velocity
            if (by == 1 && model.neighbour(1) != null) model.next()
            if (by == -1 && model.neighbour(-1) != null) model.previous()
            swipe = 0f
            swiping = false
        }

        fun endPull(velocity: Float, height: Float) {
            pulling = false
            pullSpeed = velocity
            when {
                pull > height * CLOSE_PULL || (velocity > FLING && pull > 0f) -> close()
                pull < -height * DETAILS_PULL || (velocity < -FLING && pull < 0f) -> {
                    pull = 0f
                    model.openDetails()
                }
                else -> pull = 0f
            }
        }

        // The photo glides back into its cell (or shrinks away), then the grid is left alone.
        fun close() {
            closing = true
            launch {
                delay(GROW_MILLIS.toLong())
                closing = false
                pull = 0f
                if (!model.back()) model.onLeave()
            }
        }

        // A tap shows or hides the bars, once it is clear it is not the first of a double tap;
        // the second tap zooms in, or back out. A mouse's double click does the same.
        fun click(event: MouseEvent, item: MediaItem, stage: Size) {
            if (moved) return
            tapJob?.cancel()
            if (event.clickCount >= 2 && item.video) {
                // As the phone's gallery: a double tap on the left half goes back ten seconds,
                // on the right half on. (A third tap is a single one again: touch counts no further than two.)
                val video = model.video?.takeIf { it.item.id == item.id && it.ready } ?: return
                val back = event.position.x - event.bounds.left < stage.width / 2
                video.seek(video.position + if (back) -SKIP_MILLIS else SKIP_MILLIS, dragging = false)
                return
            }
            if (event.clickCount == 2) {
                val z = zoomFor(item)
                val fit = fitted(item.width, item.height, stage)
                val px = event.position.x - event.bounds.left - stage.width / 2
                val py = event.position.y - event.bounds.top - stage.height / 2
                setZoom(item, if (z.zoomed) PhotoZoom() else z.about(px, py, DOUBLE_TAP_ZOOM, fit, stage))
                return
            }
            tapJob = launch {
                delay(DOUBLE_TAP_WAIT)
                barsHidden = if (barsShown) model.opened else -1
            }
        }

        fun pinch(event: PinchEvent, item: MediaItem, stage: Size) {
            if (event.phase != GesturePhase.Move || closing || item.video) return
            // Two fingers end whatever one finger was doing.
            drag = StageDrag.None
            moved = true
            if (swiping) settle(0f, stage.width)
            val z = zoomFor(item)
            val fit = fitted(item.width, item.height, stage)
            val px = event.position.x - event.bounds.left - stage.width / 2
            val py = event.position.y - event.bounds.top - stage.height / 2
            setZoom(item, z.about(px, py, z.scale * event.scale, fit, stage).panned(event.panX, event.panY, fit, stage).first)
        }

        fun Div.viewerParts(item: MediaItem) {
            // The grid lies behind it, for a screen reader and for Tab too.
            id("viewer"); modal()
            absolute(); inset(0.px)
            // The keys below work at once, also where a click opened it.
            autoFocus()
            // Opened by another app, back belongs to the system (it returns to that app) unless
            // there is something of the viewer's to close: an element with onBack keeps back.
            if (!model.external || model.detailsOpen) onBack { model.back() }
            onKeyDown { event ->
                when (event.key) {
                    Keys.Left -> model.previous()
                    Keys.Right -> model.next()
                    Keys.Space -> model.video?.toggle() ?: event.propagate()
                    else -> event.propagate()
                }
            }
            if (model.opened != baseOpened) {
                baseOpened = model.opened
                baseIndex = model.viewingIndex.coerceAtLeast(0)
            }
            val stage = windowSize()
            val width = stage.width
            val height = stage.height
            // The photo grows from its cell only when it first shows: swiped back to, its page is
            // built anew, and it must not grow out of the grid again (it still closes into it).
            if (item.id != growOf && growOpened == model.opened) grewIn = model.opened
            val grows = growOpened == model.opened && growOf == item.id && growFrom != null && grewIn != model.opened
            div {
                // Black, fading in as the photo grows and out as it is pulled away.
                id("backdrop-${model.opened}")
                absolute(); inset(0.px)
                val target = if (closing) 0f else 1f - (pull / height).coerceIn(0f, 1f)
                animate(target, if (pulling) 0 else GROW_MILLIS, Easing.EaseOut, from = if (grows) 0f else 1f) { a ->
                    bg(Black.withAlpha(a))
                }
            }
            div {
                id("viewer-stage")
                absolute(); inset(0.px); overflowHidden()
                role(Role.Image); label(item.name.ifEmpty { "Photo" })
                onMouseDown { down(it) }
                onMouseMove { if (it.isDragging) move(it, item, stage) else it.propagate() }
                onMouseUp { up(it, item, stage) }
                onClick { click(it, item, stage) }
                onPinch { pinch(it, item, stage) }
                val index = model.viewingIndex
                val step = width + PAGE_GAP
                div {
                    id("strip-${model.opened}")
                    absolute(); top(0.px); w(width.px); h(height.px)
                    animate(-(index - baseIndex) * step + swipe, SETTLE, held = swiping, velocity = swipeSpeed) { left(it.px) }
                    for (k in -1..1) {
                        val page = if (k == 0) item else model.neighbour(k) ?: continue
                        div {
                            id("page-${page.id}")
                            absolute(); top(0.px); left(((index + k - baseIndex) * step).px); w(width.px); h(height.px)
                            if (k == 0) shownPage(page, stage, grows) else picture(page, stage, PhotoZoom())
                        }
                    }
                }
            }
            if (barsShown && !closing && pull == 0f) bars(item)
            sheet(model.detailsOpen, onClose = { model.detailsOpen = false }) { details(item) }
        }

        // The photo shown: pulled and shrunk by a pull down, grown from its cell when it opens
        // and back into it when it closes.
        fun Div.shownPage(item: MediaItem, stage: Size, grows: Boolean) {
            val width = stage.width
            val height = stage.height
            // Held while the photo closes, so that it glides from where the finger left it.
            val held = if (pulling || closing) pull else 0f
            div {
                id("frame")
                absolute()
                animate(held, SETTLE, held = pulling || closing, velocity = pullSpeed) { p ->
                    val s = shrink(p, height)
                    left((width * (1 - s) / 2).px); top((lift(p) + height * (1 - s) / 2).px)
                    w((width * s).px); h((height * s).px)
                }
                val z = zoomFor(item)
                val live = box(item, stage, z)
                // Where the photo comes from and goes back to, in the frame's own measure: its
                // cell, if it opened from one and is still the photo shown; else a smaller
                // version of itself, which fades.
                val s = shrink(held, height)
                val fx = width * (1 - s) / 2
                val fy = lift(held) + height * (1 - s) / 2
                val cell = growFrom.takeIf { growOpened == model.opened && growOf == item.id }
                val home = if (cell != null) {
                    Rect((cell.x - fx) / s, (cell.y - fy) / s, cell.width / s, cell.height / s)
                } else {
                    Rect(live.x + live.width * 0.2f, live.y + live.height * 0.2f, live.width * 0.6f, live.height * 0.6f)
                }
                div {
                    id("photo")
                    absolute()
                    animate(if (closing) 0f else 1f, GROW_MILLIS, Easing.EaseOut, from = if (grows) 0f else 1f) { v ->
                        fun mix(a: Float, b: Float) = a + (b - a) * v
                        left(Fraction(mix(home.x, live.x) / width)); top(Fraction(mix(home.y, live.y) / height))
                        w(Fraction(mix(home.width, live.width) / width)); h(Fraction(mix(home.height, live.height) / height))
                        if (cell == null) opacity(v)
                    }
                    pictureLayers(item, z.zoomed, playing = !closing)
                }
            }
        }

        // A neighbour beside the photo shown: fitted, ready for the swipe.
        fun Div.picture(item: MediaItem, stage: Size, z: PhotoZoom) {
            val b = box(item, stage, z)
            div {
                absolute()
                left(b.x.px); top(b.y.px); w(b.width.px); h(b.height.px)
                pictureLayers(item, false, playing = false)
            }
        }

        // Where [item] shows on the stage at zoom [z]: a photo fitted to the whole screen, a
        // video to [videoArea].
        fun box(item: MediaItem, stage: Size, z: PhotoZoom): Rect {
            if (item.video) {
                val a = videoArea(stage)
                val (w, h) = model.video?.takeIf { it.item.id == item.id }?.size ?: (item.width to item.height)
                val fit = fitted(w, h, Size(a.width, a.height))
                return Rect(a.x + (a.width - fit.width) / 2, a.y + (a.height - fit.height) / 2, fit.width, fit.height)
            }
            val fit = fitted(item.width, item.height, stage)
            return Rect((stage.width - fit.width * z.scale) / 2 + z.x, (stage.height - fit.height * z.scale) / 2 + z.y, fit.width * z.scale, fit.height * z.scale)
        }

        // Where a video shows (G3): the whole screen, as a photo. The bars and the controls lie
        // over it; the phone draws the video in place among kpui's elements for that (K12).
        @Suppress("UNUSED_PARAMETER")
        fun videoArea(stage: Size): Rect = Rect(0f, 0f, stage.width, stage.height)

        // The thumbnail the grid already loaded, at once, and the picture instead once it has
        // come, which plays if it is a GIF, a WebP or a PNG that moves; a picture that cannot
        // be read says so.
        fun Div.pictureLayers(item: MediaItem, zoomed: Boolean, playing: Boolean) {
            val picture = model.source.picture(item)
            val thumbnail = model.source.thumbnail(item)
            // Of an unknown size its box is the whole stage, which would cut it.
            val fit = if (item.width > 0 && item.height > 0) ObjectFit.Cover else ObjectFit.Contain
            if (picture.key in unreadable) {
                img(thumbnail) { absolute(); inset(0.px); fit(fit) }
                // A video plays without its thumbnail.
                if (item.video) {
                    videoLayers(item)
                    return
                }
                div {
                    absolute(); inset(0.px); center(); col(); gap(6.px); p(24.px)
                    bg(Black.withAlpha(0.6f))
                    text("This picture cannot be opened") { size(15.px); color(White) }
                    if (item.name.isNotEmpty()) text(item.name) { size(13.px); color(Dim); ellipsis() }
                }
                return
            }
            // Zoomed in, the picture is decoded larger, to the screen's pixels a few times over
            // at the most; tiles of a 200 MP photo at the zoom's resolution are K9's.
            val request = CappedPicture(picture, if (zoomed) ZOOMED_PIXELS else Long.MAX_VALUE) { key -> unreadable = unreadable + key }
            img(request) {
                absolute(); inset(0.px); fit(fit)
                placeholder(thumbnail)
                if (!item.video) play(playing)
            }
            if (item.video) videoLayers(item)
        }

        // The video over its thumbnail (G3): the player's picture while it plays or pauses,
        // the thumbnail with a play mark beside the page in front and once it ended, a message
        // when it cannot be played. The native picture shows only where nothing covers it, so
        // the play mark is never drawn over it.
        fun Div.videoLayers(item: MediaItem) {
            val video = model.video?.takeIf { it.item.id == item.id }
            val key = video?.player?.key
            when {
                video != null && video.failed -> div {
                    absolute(); inset(0.px); center(); col(); gap(6.px); p(24.px)
                    bg(Black.withAlpha(0.6f))
                    text("This video cannot be played") { size(15.px); color(White) }
                    if (item.name.isNotEmpty()) text(item.name) { size(13.px); color(Dim); ellipsis() }
                }
                video != null && key != null && !video.ended -> platformView(key) {
                    id("video-${item.id}")
                    absolute(); inset(0.px)
                }
                else -> div {
                    absolute(); inset(0.px); center()
                    div {
                        id("video-play-${item.id}")
                        size(64.px); roundedFull(); center(); bg(Black.withAlpha(0.5f))
                        role(Role.Button); label("Play")
                        // Beside the page in front it only says what it is; ended, it plays again.
                        if (video != null) {
                            cursorPointer()
                            onClick { video.play() }
                        }
                        icon(AppIcons.Play) { size(28.px); color(White) }
                    }
                }
            }
        }

        fun Div.bars(item: MediaItem) {
            // The photo reaches under the system bars, the viewer's bars keep out of them.
            val safe = SystemAppearance.safeArea
            div {
                absolute(); top(0.px); left(0.px); right(0.px)
                row(); itemsCenter(); gap(12.px); h((TOP_BAR + safe.top).px); pt(safe.top.px)
                pl((12f + safe.left).px); pr((12f + safe.right).px)
                bg(Black.withAlpha(OVER_PHOTO))
                roundButton("viewer-back", GalleryIcons.Back, "Back", ground = OverPhoto) { if (!model.back()) model.onLeave() }
                div {
                    col(); flex1(); minW(0.px)
                    if (item.outside) {
                        // A file from another app: its name is all that is known for sure.
                        text(item.name.ifEmpty { "Photo" }) { size(16.px); weight(FontWeight.Medium); color(White); ellipsis() }
                        if (item.bytes > 0) text(model.sizeOf(item.bytes)) { size(13.px); color(White) }
                    } else {
                        val day = model.dates.day(item.taken)
                        text(model.dayLabel(day)) { size(16.px); weight(FontWeight.Medium); color(White) }
                        text(if (item.expires > 0) "${model.daysLeft(item)} left in the trash" else model.dates.time(item.taken)) { size(13.px); color(White) }
                    }
                }
                if (model.canChange && !model.trashOpen) {
                    div {
                        roundButton("viewer-more", GalleryIcons.More, "More", ground = OverPhoto) { menuOpen = !menuOpen }
                        menu(menuOpen, onClose = { menuOpen = false }, placement = Placement.BelowEnd) {
                            item("Details") { model.openDetails() }
                            if (model.source.canSetAsWallpaper) item("Set as wallpaper") { model.setAsWallpaper() }
                            item("Add to an album") { addToAlbum(listOf(item)) }
                            if (model.album?.own == true) item("Take out of this album") { model.removeFromAlbum(listOf(item)) }
                            if (model.isChosenCover) {
                                item("Newest as album cover") { model.chooseCover(false) }
                            } else if (model.album != null) {
                                item("Use as album cover") { model.chooseCover(true) }
                            }
                            item("Open with") { model.openWith() }
                        }
                    }
                }
            }
            div {
                absolute(); bottom(0.px); left(0.px); right(0.px); keepClear()
                row(); justifyCenter(); itemsCenter(); h((BOTTOM_BAR + safe.bottom).px); pb(safe.bottom.px)
                when {
                    model.trashOpen -> div {
                        // In the trash: back into the library, or gone for good.
                        row(); gap(10.px)
                        pill("viewer-restore", GalleryIcons.Restore, "Restore") { model.restoreShown() }
                        pill("viewer-delete", GalleryIcons.Trash, "Delete") {
                            ask("Delete for good?", "The ${if (item.video) "video" else "photo"} is deleted for good. This cannot be undone.") { model.deleteShown() }
                        }
                    }
                    model.canChange -> div {
                        // As the phone's gallery: favourite, edit, share and delete in one bar.
                        row(); itemsCenter(); gap(4.px); h(56.px); px(8.px)
                        drop(OverPhoto, radius = 28f)
                        barButton("viewer-favourite", AppIcons.Heart, if (item.favorite) "Remove from favourites" else "Add to favourites", filled = item.favorite) { model.toggleFavorite() }
                        if (model.canEdit) barButton("viewer-edit", GalleryIcons.Edit, "Edit") { model.edit() }
                        barButton("viewer-share", GalleryIcons.Share, "Share") { model.share() }
                        if (model.source.canTrash) barButton("viewer-trash", GalleryIcons.Trash, "Move to the trash") {
                            ask("Move to the trash?", "The ${if (item.video) "video" else "photo"} stays there for 30 days, then it is deleted for good.", "Move to trash") { model.trashShown() }
                        }
                    }
                    model.canEdit -> pill("viewer-edit", GalleryIcons.Edit, "Edit") { model.edit() }
                }
            }
            // The video's controls, above the bottom bar and over the picture (K12), on a ground
            // that keeps them readable on a bright frame.
            val video = model.video?.takeIf { it.item.id == item.id && !it.failed }
            if (video != null) {
                div {
                    id("video-controls")
                    absolute(); left((12f + safe.left).px); right((12f + safe.right).px); bottom((BOTTOM_BAR + safe.bottom).px); h(VIDEO_CONTROLS.px)
                    drop(OverPhoto, radius = VIDEO_CONTROLS / 2)
                    child(controlsFor(video))
                }
            }
        }

        // The controls of the video in front, a view of their own: the position moves several
        // times a second while it plays, and only they render again for it.
        private var controls: VideoControls? = null

        fun controlsFor(video: VideoModel): VideoControls =
            controls?.takeIf { it.video === video } ?: VideoControls(video).also { controls = it }
    }

    /** A video's play button, position, seek bar, length and sound (G3), in a row. */
    private inner class VideoControls(val video: VideoModel) : View() {
        override fun render(): Element = div {
            row(); itemsCenter(); gap(10.px); hFull(); px(6.px)
            roundButton("video-toggle", if (video.playing) AppIcons.Pause else AppIcons.Play, if (video.playing) "Pause" else "Play") { video.toggle() }
            text(model.durationOf(video.position)) { size(13.px); color(White); tabularNums(); flexNone() }
            div {
                // The exact frame once the finger lets go; the nearest key frame while it drags.
                flex1(); minW(0.px)
                val length = maxOf(1L, video.duration).toFloat()
                slider(
                    video.position.toFloat().coerceIn(0f, length), range = 0f..length, enabled = video.ready,
                    style = { wFull(); label("Position") }, onChangeEnd = { video.seekDone() },
                ) { video.seek(it.toLong()) }
            }
            text(model.durationOf(video.duration)) { size(13.px); color(White); flexNone() }
            roundButton("video-mute", if (video.muted) GalleryIcons.Muted else AppIcons.Volume, if (video.muted) "Sound on" else "Sound off") { video.toggleMute() }
        }
    }

    // The cell the photo opened from, in the window, and which photo and opening that was: the
    // photo grows from there and a pull down puts it back.
    private var growFrom: Rect? = null
    private var growOf = Long.MIN_VALUE
    private var growOpened = -1
    // The opening in which the photo opened from a cell has been swiped away from.
    private var grewIn = -1

    private fun openFromCell(item: MediaItem, event: MouseEvent) {
        growFrom = event.bounds
        growOf = item.id
        growOpened = model.opened + 1
        model.open(item)
    }

    // Whether the viewer's menu is open.
    private var menuOpen by state(false)

    private fun Div.details(item: MediaItem) {
        id("details")
        val palette = theme.palette
        text("Details") { size(18.px); weight(FontWeight.Medium) }
        fun line(label: String, value: String) = div {
            row(); gap(12.px)
            text(label) { w(96.px); flexNone(); size(14.px); color(palette.textMuted) }
            text(value) { flex1(); size(14.px) }
        }
        if (item.taken > 0) line("Taken", "${model.dates.shortDate(model.dates.day(item.taken))}, ${model.dates.time(item.taken)}")
        if (item.name.isNotEmpty()) line("Name", item.name)
        if (item.bucket.isNotEmpty()) line("Album", item.bucket)
        if (item.width > 0 && item.height > 0) {
            val mp = item.width.toLong() * item.height / 100_000 / 10.0
            line("Resolution", "${item.width} × ${item.height} ($mp MP)")
        }
        line("Size", model.sizeOf(item.bytes))
        if (item.video && item.durationMillis > 0) line("Length", model.durationOf(item.durationMillis))
        // What the photo's own data says, once it is read.
        val info = model.infoOf(item)
        if (info != null) {
            if (info.camera.isNotEmpty()) line("Camera", info.camera)
            if (info.exposure.isNotEmpty()) line("Exposure", info.exposure)
            if (info.latitude != null && info.longitude != null) {
                val exact = PlaceIndex.exact(info.latitude, info.longitude)
                line("Place", model.townOf(item)?.let { "$it ($exact)" } ?: exact)
            }
        }
    }

    private fun Div.pill(key: String, path: String, label: String, onTap: () -> Unit) {
        div {
            id(key)
            row(); itemsCenter(); gap(8.px); h(48.px); px(22.px); cursorPointer()
            drop(OverPhoto, radius = 22f)
            role(Role.Button); label(label)
            onClick { onTap() }
            icon(path) { size(20.px); stroke(1.8f); color(White) }
            text(label) { size(15.px); color(White) }
        }
    }

    private fun Div.barButton(key: String, path: String, label: String, filled: Boolean = false, onTap: () -> Unit) {
        div {
            id(key)
            size(48.px); center(); cursorPointer()
            role(Role.Button); label(label)
            onClick { onTap() }
            icon(path) {
                // An icon is filled unless it is given a stroke: a favourite's heart is.
                size(22.px); color(if (filled) FavouriteRed else White)
                if (!filled) stroke(1.8f)
            }
        }
    }

    private fun Div.roundButton(key: String, path: String, label: String, enabled: Boolean = true, ground: Color = Chip, onTap: () -> Unit) {
        div {
            id(key)
            size(44.px); center(); flexNone(); cursorPointer()
            drop(ground, radius = 22f)
            role(Role.Button); label(label)
            if (!enabled) opacity(0.35f) else onClick { onTap() }
            icon(path) { size(22.px); stroke(1.8f); color(White) }
        }
    }

    // The crop box when the drag in progress began.
    private var dragFrom = CropBox()

    // Whether the menu shows that asks for the photo itself or a copy.
    private var savingHow by state(false)

    // How large the editor's stage is, between its bar and its panel.
    private var editStage by state(Size.Zero)

    /** Closes the editor; one with changes asks first, and one that saves is waited for. */
    private fun leaveEditor(editor: PhotoEditor) {
        // A video takes long to save: back stops it, and the changes are still there.
        if (editor.saving) return editor.stopSaving()
        val what = if (editor.item.video) "video" else "photo"
        if (editor.edit.isNone) model.closeEditor()
        else asking = discardChanges("The $what stays as it was. \"${if (editor.canReplace) "Save" else "Save copy"}\" keeps what you changed.") { model.closeEditor() }
    }

    private fun Div.editorScreen(editor: PhotoEditor) {
        id("editor")
        col(); sizeFull(); bg(Black)
        onBack { if (editor.mixing) editor.mixing = false else if (editor.removing) editor.stopRemoving() else leaveEditor(editor) }
        confirmDialog(asking, onClose = { asking = null })
        val edit = editor.edit
        div {
            row(); itemsCenter(); gap(8.px); h(64.px); px(12.px); flexNone()
            roundButton("edit-close", GalleryIcons.Close, "Close") { leaveEditor(editor) }
            roundButton("edit-undo", GalleryIcons.Undo, "Undo", editor.canUndo) { editor.undo() }
            roundButton("edit-redo", GalleryIcons.Redo, "Redo", editor.canRedo) { editor.redo() }
            div { flex1() }
            if (editor.hasOriginal && edit.isNone) {
                div {
                    id("edit-original")
                    h(44.px); px(12.px); center(); cursorPointer()
                    onClick {
                        if (!editor.saving) asking = Confirmation(
                            "Bring the original back?",
                            "The photo becomes what it was before you first saved over it. What you changed since is gone.",
                            action = "Bring back",
                        ) { editor.revert() }
                    }
                    text("Revert") { size(15.px); color(White) }
                }
            } else {
                div {
                    id("edit-reset")
                    h(44.px); px(12.px); center(); cursorPointer()
                    if (edit == PhotoEdit() && editor.marked.isEmpty()) opacity(0.35f) else onClick { editor.reset() }
                    text("Reset") { size(15.px); color(White) }
                }
            }
            div {
                id("edit-save")
                h(44.px); px(14.px); center(); flexNone()
                // Off is neutral on the editor's dark ground, as the components' disabled
                // primary buttons are, not a faded accent whose text no longer reads.
                val enabled = !edit.isNone && !editor.saving && !editor.removing
                drop(if (enabled) theme.palette.accent else White.withAlpha(0.12f), radius = 22f)
                if (enabled) cursorPointer()
                onClick { if (enabled) { if (editor.canReplace) savingHow = true else editor.save() } }
                text(if (editor.saving) "Saving…" else if (editor.canReplace) "Save" else "Save copy") {
                    size(15.px); weight(FontWeight.Medium); color(if (enabled) theme.palette.onAccent else White.withAlpha(0.5f))
                }
                menu(savingHow, onClose = { savingHow = false }, placement = Placement.BelowEnd) {
                    item("Save to this photo") { editor.saveOver() }
                    item("Save as a copy") { editor.save() }
                }
            }
        }
        if (editor.saveFailed) {
            val why = if (editor.storageFull) " There is too little free space." else ""
            text("The ${if (editor.canReplace) "photo" else "copy"} could not be saved.$why Your changes are still here.") {
                flexNone(); px(20.px); pb(8.px); size(14.px); color(White); textCenter()
            }
        }
        // Room for the picture with the crop handles, which stick out half beyond its corners:
        // the stage clips them otherwise.
        val areaW = (editStage.width - HANDLE - 8f).coerceAtLeast(0f)
        val areaH = (editStage.height - HANDLE - 8f).coerceAtLeast(0f)
        // Held sideways the panel stands beside the picture: under it, it left a stamp of it.
        val sideways = heldSideways()
        div {
            if (sideways) row() else col()
            flex1(); minH(0.px)
            div {
                id("edit-stage")
                flex1(); center(); overflowHidden()
                onSizeChange { editStage = it }
                when {
                    editor.failed -> text("This ${if (editor.item.video) "video" else "picture"} cannot be read.") { color(Dim) }
                    editor.previewWidth == 0 -> text("Opening…") { color(Dim) }
                    else -> {
                        val scale = minOf(areaW / editor.previewWidth, areaH / editor.previewHeight)
                        val w = editor.previewWidth * scale
                        val h = editor.previewHeight * scale
                        div {
                            id("edit-picture")
                            size(w.px, h.px); flexNone()
                            if (editor.tool == EditTool.Filters || editor.tool == EditTool.Adjust) {
                                // Held, the picture shows how it was.
                                if (editor.mixing) {
                                    // A tap is for the colour under the finger.
                                    cursorPointer()
                                    onClick { click -> editor.pickColour((click.position.x - click.bounds.x) / w, (click.position.y - click.bounds.y) / h) }
                                    onLongPress { editor.compare(true) }
                                } else {
                                    onMouseDown { editor.compare(true) }
                                }
                                onMouseUp { editor.compare(false) }
                                onPressCancel { editor.compare(false) }
                            }
                            val picture = editor.preview
                            if (picture != null) img(picture) { size(w.px, h.px); fit(ObjectFit.Fill) } else div { size(w.px, h.px); bg(Chip) }
                            // The playing video over the picture it stands at; the player has the edit, too.
                            val video = editor.film?.video?.takeIf { editor.tool == EditTool.Trim && !it.failed }
                            video?.player?.let { player -> platformView(player.key) { id("edit-video"); absolute(); left(0.px); top(0.px); size(w.px, h.px) } }
                            if (!editor.comparing) marks(editor, w, h)
                            if (editor.tool == EditTool.Crop) cropFrame(editor, edit.crop, w, h)
                            if (editor.comparing) div {
                                absolute(); top(12.px); left(0.px); w(w.px); row(); justifyCenter()
                                div {
                                    h(30.px); px(12.px); center(); rounded(15.px); bg(Black.withAlpha(0.6f))
                                    text("Before") { size(13.px); color(White) }
                                }
                            }
                        }
                        if (editor.tool == EditTool.Draw || editor.tool == EditTool.Remove) drawLayer(editor, w, h)
                        if (editor.tool == EditTool.Text) labelLayer(editor, w, h)
                    }
                }
            }
            div {
                col(); if (sideways) w(SIDE_PANEL.px) else h(PANEL.px); flexNone(); gap(10.px); px(16.px); pb(8.px); justifyEnd()
                if (editor.saving && editor.item.video) {
                    savingPanel(editor)
                    return@div
                }
                when (editor.tool) {
                    EditTool.Trim -> editor.film?.let { trimPanel(editor, it) }
                    EditTool.Crop -> cropPanel(editor)
                    EditTool.Filters -> filterPanel(editor)
                    EditTool.Adjust -> if (editor.mixing) coloursPanel(editor) else adjustPanel(editor)
                    EditTool.Remove -> removePanel(editor)
                    EditTool.Draw -> drawPanel(editor)
                    EditTool.Text -> textPanel(editor)
                }
                div {
                    row(); justifyCenter(); gap(3.px)
                    for (tool in editor.tools) {
                        tab("edit-tab-${tool.name.lowercase()}", GalleryIcons.of(tool), tool.name, editor.tool == tool) { editor.show(tool) }
                    }
                }
            }
        }
    }

    private fun Div.tab(key: String, path: String, label: String, selected: Boolean, onTap: () -> Unit) {
        val tint = if (selected) theme.palette.accent else White
        div {
            id(key)
            col(); center(); gap(3.px); flex1(); minW(0.px); maxW(66.px); h(48.px); cursorPointer(); rounded(14.px)
            if (selected) bg(Chip)
            role(Role.Tab); label(label)
            onClick { onTap() }
            icon(path) { size(20.px); stroke(1.8f); color(tint) }
            text(label) { size(12.px); color(tint) }
        }
    }

    // What the preview does not have: the stroke being drawn, and the labels, which are pictures
    // of their own so that they move with the finger. Clipped to the picture, as they are saved.
    private fun Div.marks(editor: PhotoEditor, w: Float, h: Float) {
        val over = editor.strokesOver
        val labels = editor.edit.labels
        if (over.isEmpty() && labels.isEmpty()) return
        div {
            id("edit-marks")
            absolute(); left(0.px); top(0.px); size(w.px, h.px); overflowHidden()
            if (over.isNotEmpty()) canvas({ size(w.px, h.px) }) {
                for (stroke in over) drawStroke(editor, stroke, width, height)
            }
            for (i in labels.indices) {
                val picture = editor.writtenLabel(i)?.image ?: continue
                val box = editor.labelBox(i, w, h) ?: continue
                // A box around it does the turning, which an image by itself does not.
                div {
                    absolute(); left((box.x - box.width / 2f).px); top((box.y - box.height / 2f).px)
                    size(box.width.px, box.height.px); rotate(box.angle)
                    img(picture) { size(box.width.px, box.height.px); fit(ObjectFit.Fill) }
                }
            }
        }
    }

    private fun PaintScope.drawStroke(editor: PhotoEditor, stroke: Stroke, w: Float, h: Float) {
        val thick = editor.lengthInPreview(stroke.width) * w
        // The squares of a mosaic need the picture itself: until it has them, the place is grey.
        val color = when (stroke.brush) {
            Brush.Marker -> Color(stroke.color).withAlpha(0.4f)
            Brush.Mosaic -> rgb(0x808080).withAlpha(0.75f)
            else -> Color(stroke.color)
        }
        val first = editor.inPreview(stroke.points[0], stroke.points[1])
        if (stroke.points.size == 2) return circle(first.x * w, first.y * h, thick / 2f, color)
        val path = Path().moveTo(first.x * w, first.y * h)
        for (i in 2 until stroke.points.size step 2) {
            val at = editor.inPreview(stroke.points[i], stroke.points[i + 1])
            path.lineTo(at.x * w, at.y * h)
        }
        // A circle around a thing takes in all of it.
        if (editor.isMark(stroke) && stroke.isClosed) path(path, fill = color)
        path(path, stroke = color, strokeWidth = thick)
    }

    // Over the whole stage: a stroke may begin beside the picture.
    private fun Div.drawLayer(editor: PhotoEditor, w: Float, h: Float) {
        div {
            id("draw-layer")
            absolute(); inset(0.px); cursorPointer()
            role(Role.Image); label(if (editor.tool == EditTool.Remove) "The photo, to mark what should go" else "The ${if (editor.item.video) "video" else "photo"}, to draw on")
            fun x(at: Float, stage: Float) = (at - (stage - w) / 2f) / w
            fun y(at: Float, stage: Float) = (at - (stage - h) / 2f) / h
            onDrag { drag ->
                val bounds = drag.bounds
                if (drag.phase == GesturePhase.Start) {
                    editor.drawFrom(x(drag.start.x - bounds.x, bounds.width), y(drag.start.y - bounds.y, bounds.height))
                }
                editor.drawTo(x(drag.position.x - bounds.x, bounds.width), y(drag.position.y - bounds.y, bounds.height))
                if (drag.phase == GesturePhase.End) editor.endDrawing(drag.cancelled)
            }
            // A dot, or one stroke erased.
            onClick { click ->
                val bounds = click.bounds
                editor.drawFrom(x(click.position.x - bounds.x, bounds.width), y(click.position.y - bounds.y, bounds.height))
                editor.endDrawing()
            }
        }
    }

    // What the finger on the text panel's stage does: moves the label or pulls its corner, from
    // where it took hold of that.
    private var pulling: Point? = null
    private var moving = false

    private fun Div.labelLayer(editor: PhotoEditor, w: Float, h: Float) {
        val left = (editStage.width - w) / 2f
        val top = (editStage.height - h) / 2f
        div {
            id("label-layer")
            absolute(); inset(0.px); cursorPointer()
            onClick { click ->
                val bounds = click.bounds
                editor.select(editor.labelAt(click.position.x - bounds.x - left, click.position.y - bounds.y - top, w, h))
            }
            onDrag { drag ->
                val atX = drag.position.x - drag.bounds.x - left
                val atY = drag.position.y - drag.bounds.y - top
                val fromX = atX - drag.movedX
                val fromY = atY - drag.movedY
                if (drag.phase == GesturePhase.Start) {
                    val box = editor.labelBox(editor.selected, w, h)
                    val corner = box?.corner
                    pulling = if (box != null && corner != null && abs(corner.x - fromX) <= HANDLE / 2f && abs(corner.y - fromY) <= HANDLE / 2f) {
                        Point(box.x, box.y)
                    } else {
                        null
                    }
                    moving = false
                    if (pulling == null) {
                        val hit = editor.labelAt(fromX, fromY, w, h)
                        if (hit >= 0) editor.select(hit)
                        moving = hit >= 0
                    }
                    if (moving || pulling != null) editor.holdLabel()
                }
                val last = drag.phase == GesturePhase.End
                val middle = pulling
                if (middle != null) {
                    editor.pullLabel(fromX - middle.x, fromY - middle.y, atX - middle.x, atY - middle.y, last)
                } else if (moving) {
                    editor.moveLabel(drag.movedX / w, drag.movedY / h, last)
                }
            }
            val box = editor.labelBox(editor.selected, w, h)
            if (box != null) {
                div {
                    id("label-frame")
                    val wide = maxOf(box.width, 24f)
                    val high = maxOf(box.height, 24f)
                    absolute(); left((left + box.x - wide / 2f).px); top((top + box.y - high / 2f).px); size(wide.px, high.px)
                    border(1.5f.px, White.withAlpha(0.9f)); rounded(6.px); rotate(box.angle)
                }
                val corner = box.corner
                div {
                    id("label-corner")
                    absolute(); left((left + corner.x - 13f).px); top((top + corner.y - 13f).px); size(26.px); center()
                    roundedFull(); bg(White)
                    icon(GalleryIcons.Pull) { size(16.px); stroke(2f); color(Black) }
                }
            }
        }
    }

    // The colours in a row, as round as the finger that taps them.
    private fun Div.inks(chosen: Int, onPick: (Int) -> Unit) {
        div {
            row(); justifyBetween(); h(34.px); itemsCenter()
            for ((i, ink) in INKS.withIndex()) {
                div {
                    id("ink-$i")
                    size(34.px); center(); roundedFull(); cursorPointer()
                    role(Role.Button); label(INK_NAMES[i]); selected(ink == chosen)
                    if (ink == chosen) border(2.px, White)
                    onClick { onPick(ink) }
                    div { size(24.px); roundedFull(); bg(Color(ink)); border(1.px, White.withAlpha(0.35f)) }
                }
            }
        }
    }

    private fun Div.removePanel(editor: PhotoEditor) {
        val marked = editor.marked.isNotEmpty()
        text(
            when {
                editor.removing -> "Filling the gap from the rest of the photo"
                editor.removeFailed -> "There is too little around it to fill the gap with."
                else -> "Paint over what should go, or circle it"
            },
        ) { size(14.px); color(White); textCenter() }
        if (editor.removing) div {
            row(); itemsCenter(); h(32.px); px(8.px)
            progressBar(editor.removed) { flex1() }
        } else {
            slider(editor.reach, 0f..1f, step = 0.01f, style = { id("edit-reach"); label("Thickness") }) { editor.reach = it }
        }
        div {
            row(); justifyCenter(); gap(8.px); pb(4.px)
            if (editor.removing) {
                pill("remove-stop", "Cancel", White.withAlpha(0.12f), White) { editor.stopRemoving() }
            } else {
                if (marked) pill("remove-clear", "Clear", White.withAlpha(0.12f), White) { editor.unmark() }
                if (marked) pill("remove-go", "Remove", theme.palette.accent, theme.palette.onAccent) { editor.remove() }
                else pill("remove-go", "Remove", White.withAlpha(0.12f), White.withAlpha(0.5f), onTap = null)
            }
        }
    }

    private fun Div.pill(key: String, name: String, ground: Color, ink: Color, onTap: (() -> Unit)?) {
        div {
            id(key)
            h(44.px); px(22.px); center()
            drop(ground, radius = 22f)
            role(Role.Button); label(name)
            if (onTap != null) { cursorPointer(); onClick { onTap() } }
            text(name) { size(15.px); weight(FontWeight.Medium); color(ink) }
        }
    }

    private fun Div.drawPanel(editor: PhotoEditor) {
        div {
            row(); justifyCenter(); gap(2.px)
            for (brush in editor.brushes) choice("brush-${brush.name}", GalleryIcons.of(brush), brush.label, editor.brush == brush, changed = false) { editor.brush = brush }
        }
        if (editor.brush == Brush.Pen || editor.brush == Brush.Marker) inks(editor.ink) { editor.ink = it }
        slider(editor.thickness, 0f..1f, step = 0.01f, style = { id("edit-thickness"); label("Thickness") }) { editor.thickness = it }
    }

    private fun Div.textPanel(editor: PhotoEditor) {
        val chosen = editor.selectedLabel
        div {
            row(); itemsCenter(); gap(8.px)
            textArea(chosen?.text ?: "", placeholder = if (editor.item.video) "Write on the video" else "Write on the photo", minLines = 1, style = { id("label-text"); includeComposition(); flex1(); minW(0.px); maxH(56.px); bg(Chip); borderColor(Color.Transparent); textColor(White); placeholderColor(White.withAlpha(0.6f)) }) { editor.write(it) }
            val filled = chosen?.filled ?: editor.labelFilled
            smallSwitch("label-field", GalleryIcons.Field, "On a coloured field", filled) { editor.labelField(!filled) }
            if (chosen != null) smallSwitch("label-remove", GalleryIcons.Trash, "Remove", false) { editor.removeLabel() }
        }
        inks(chosen?.color ?: editor.labelInk) { editor.labelColor(it) }
        div {
            id("stickers")
            row(); gap(4.px); mx((-16).px); px(12.px); overflowXScroll()
            for (sticker in STICKERS) {
                div {
                    id("sticker-$sticker")
                    size(44.px, 38.px); center(); flexNone(); cursorPointer(); rounded(12.px)
                    role(Role.Button); label("Sticker $sticker")
                    onClick { editor.addLabel(sticker, STICKER_SIZE) }
                    text(sticker) { size(26.px); color(White) }
                }
            }
        }
    }

    private fun Div.smallSwitch(key: String, path: String, name: String, on: Boolean, onTap: () -> Unit) {
        div {
            id(key)
            size(40.px); center(); flexNone(); cursorPointer(); roundedFull(); bg(if (on) White else Chip)
            role(Role.Button); label(name); selected(on)
            onClick { onTap() }
            icon(path) { size(20.px); stroke(1.8f); color(if (on) Black else White) }
        }
    }

    // The crop box over the uncropped preview: the rest darkened, thirds inside, a handle at
    // every corner, and the box itself dragged to move it.
    private fun Div.cropFrame(editor: PhotoEditor, crop: CropBox, w: Float, h: Float) {
        val l = crop.left * w
        val t = crop.top * h
        val r = crop.right * w
        val b = crop.bottom * h
        val shade = Black.withAlpha(0.55f)
        div { absolute(); left(0.px); top(0.px); size(w.px, t.px); bg(shade) }
        div { absolute(); left(0.px); top(b.px); size(w.px, (h - b).px); bg(shade) }
        div { absolute(); left(0.px); top(t.px); size(l.px, (b - t).px); bg(shade) }
        div { absolute(); left(r.px); top(t.px); size((w - r).px, (b - t).px); bg(shade) }
        div {
            id("crop-box")
            absolute(); left(l.px); top(t.px); size((r - l).px, (b - t).px)
            border(1.px, White.withAlpha(0.9f))
            cursorPointer()
            onDrag { drag ->
                if (drag.phase == GesturePhase.Start) dragFrom = editor.edit.crop
                editor.moveCrop(dragFrom, drag.movedX / w, drag.movedY / h, last = drag.phase == GesturePhase.End)
            }
            for (i in 1..2) {
                div { absolute(); left(((r - l) * i / 3f).px); top(0.px); size(1.px, (b - t).px); bg(White.withAlpha(0.35f)) }
                div { absolute(); top(((b - t) * i / 3f).px); left(0.px); size((r - l).px, 1.px); bg(White.withAlpha(0.35f)) }
            }
        }
        for (corner in Corner.entries) {
            val x = if (corner == Corner.TopLeft || corner == Corner.BottomLeft) l else r
            val y = if (corner == Corner.TopLeft || corner == Corner.TopRight) t else b
            div {
                id("crop-${corner.name}")
                // A finger-sized target around a small visible mark.
                absolute(); left((x - HANDLE / 2).px); top((y - HANDLE / 2).px); size(HANDLE.px); center()
                cursorPointer()
                onDrag { drag ->
                    if (drag.phase == GesturePhase.Start) dragFrom = editor.edit.crop
                    editor.dragCorner(corner, dragFrom, drag.movedX / w, drag.movedY / h, last = drag.phase == GesturePhase.End)
                }
                div { size(14.px); drop(White, radius = 5f) }
            }
        }
    }

    // How wide the strip of a video's pictures is, and which of its ends a finger pulls, with how
    // far beside it the finger went down.
    private var stripWidth by state(0f)
    private var pulled: ClipEnd? = null
    private var pulledBy = 0f

    // Which part of a video is kept, how fast it plays, and whether with its sound.
    private fun Div.trimPanel(editor: PhotoEditor, film: Film) {
        val video = film.video
        val clip = editor.edit.clip
        val length = film.length
        strip(film)
        div {
            row(); itemsCenter(); gap(8.px); h(44.px)
            roundButton("clip-play", if (video.playing) AppIcons.Pause else AppIcons.Play, if (video.playing) "Pause" else "Play") { video.toggle() }
            text("${tenths(film.from)} – ${tenths(film.to)}") { size(14.px); color(Dim); tabularNums(); flex1(); textCenter() }
            text(tenths(clip.plays(length))) { size(15.px); weight(FontWeight.Medium); color(White); tabularNums(); flex1(); textCenter() }
            roundButton("clip-sound", if (clip.silent) GalleryIcons.Muted else AppIcons.Volume, if (clip.silent) "Sound on" else "Sound off") { film.toggleSound() }
        }
        div {
            row(); justifyCenter(); gap(4.px)
            for (speed in SPEEDS) {
                val selected = clip.speed == speed
                val name = "${if (speed == speed.toInt().toFloat()) speed.toInt() else speed}×"
                div {
                    id("speed-$name")
                    h(32.px); px(10.px); center(); cursorPointer(); rounded(16.px)
                    role(Role.Button); label("Speed $name"); selected(selected)
                    if (selected) bg(Chip)
                    onClick { film.speed(speed) }
                    text(name) { size(13.px); color(if (selected) theme.palette.accent else White) }
                }
            }
        }
    }

    // The video's pictures in a row, what goes darkened, a grip at both ends of what is kept. The
    // finger pulls the grip next to it, or moves the video to where it is.
    private fun Div.strip(film: Film) = div {
        id("clip-strip")
        // The grips stand beside the pictures, so that they hide none of what is kept.
        h(STRIP.px); flexNone(); cursorPointer()
        role(Role.Image); label("The video from its start to its end")
        onSizeChange { stripWidth = it.width - 2 * GRIP }
        val length = film.length.toFloat()
        fun at(x: Float, width: Float): Long = (x / width * length).toLong()
        onDrag { drag ->
            val width = drag.bounds.width - 2 * GRIP
            val x = drag.position.x - drag.bounds.x - GRIP
            if (drag.phase == GesturePhase.Start) {
                val down = drag.start.x - drag.bounds.x - GRIP
                val left = film.from / length * width
                val right = film.to / length * width
                pulled = when {
                    // Close together, both are under the finger: the side it went down on says which.
                    abs(down - left) > REACH && abs(down - right) > REACH -> null
                    abs(down - left) <= abs(down - right) && down < right -> ClipEnd.From
                    else -> ClipEnd.To
                }
                pulledBy = if (pulled == ClipEnd.From) left - down else right - down
            }
            val last = drag.phase == GesturePhase.End
            when (val end = pulled) {
                null -> film.seek(at(x, width), last)
                else -> film.trim(end, at(x + pulledBy, width), last)
            }
        }
        onClick { click -> film.seek(at(click.position.x - click.bounds.x - GRIP, click.bounds.width - 2 * GRIP), last = true) }
        div {
            absolute(); left(GRIP.px); right(GRIP.px); top(0.px); bottom(0.px); row(); overflowHidden(); bg(Chip)
            for (picture in film.strip) div {
                flex1(); minW(0.px); h(STRIP.px)
                if (picture != null) img(picture) { sizeFull(); fit(ObjectFit.Cover) }
            }
        }
        if (stripWidth > 0f) {
            val left = GRIP + film.from / length * stripWidth
            val right = GRIP + film.to / length * stripWidth
            val shade = Black.withAlpha(0.65f)
            div { absolute(); left(GRIP.px); top(0.px); size((left - GRIP).px, STRIP.px); bg(shade) }
            div { absolute(); left(right.px); top(0.px); size((GRIP + stripWidth - right).px, STRIP.px); bg(shade) }
            for (y in floatArrayOf(0f, STRIP - 2f)) div { absolute(); left(left.px); top(y.px); size((right - left).px, 2.px); bg(White) }
            grip("clip-from", left - GRIP)
            grip("clip-to", right)
            val now = (GRIP + film.video.position / length * stripWidth).coerceIn(left, right)
            div { id("clip-now"); absolute(); left((now - 1f).px); top((-4).px); size(2.px, (STRIP + 8f).px); rounded(1.px); bg(White) }
        }
    }

    private fun Div.grip(key: String, x: Float) = div {
        id(key)
        absolute(); left(x.px); top(0.px); size(GRIP.px, STRIP.px); center(); rounded(5.px); bg(White)
        div { size(2.px, 16.px); rounded(1.px); bg(Black.withAlpha(0.5f)) }
    }

    // A video is as long being saved as it plays, or nearly: how far it is, and the way out.
    private fun Div.savingPanel(editor: PhotoEditor) = div {
        flex1(); col(); center(); gap(14.px)
        // With the screen off, the phone would put the app and its work to sleep, where nothing keeps it at it.
        if (!editor.savesInBackground) keepScreenOn()
        text("Saving the video  ${(editor.saved * 100).toInt()}%") { size(15.px); color(White); tabularNums() }
        div { row(); w(260.px); progressBar(editor.saved) { flex1() } }
        text(if (editor.savesInBackground) "It goes on when you leave the app." else "Keep the app open until it is done.") { size(13.px); color(Dim) }
        pill("save-stop", "Cancel", White.withAlpha(0.12f), White) { editor.stopSaving() }
    }

    private fun Div.cropPanel(editor: PhotoEditor) {
        div {
            row(); itemsCenter(); gap(12.px)
            roundButton("edit-turn", GalleryIcons.Rotate, "Turn") { editor.turn() }
            div {
                col(); flex1(); gap(2.px)
                val tilt = editor.edit.tilt
                div {
                    id("edit-straight")
                    row(); justifyCenter(); h(22.px)
                    // Back to nothing: hard to hit with the slider itself.
                    if (tilt != 0f) { cursorPointer(); role(Role.Button); label("Do not straighten"); onClick { editor.straighten(0f) } }
                    text(if (tilt == 0f) "Straighten" else "Straighten  ${tiltText(tilt)}") { size(14.px); color(White) }
                }
                slider(tilt, -MAX_TILT..MAX_TILT, step = 0.5f, style = { id("edit-tilt"); label("Straighten") }) { editor.straighten(it) }
            }
            roundButton("edit-flip", GalleryIcons.Flip, "Mirror") { editor.flip() }
        }
        div {
            row(); justifyCenter(); gap(4.px)
            for (aspect in Aspect.entries) {
                val selected = editor.edit.aspect == aspect
                div {
                    id("aspect-${aspect.name}")
                    h(32.px); px(8.px); center(); cursorPointer(); rounded(16.px)
                    if (selected) bg(Chip)
                    onClick { editor.aspect(aspect) }
                    text(aspect.label) { size(13.px); color(if (selected) theme.palette.accent else White) }
                }
            }
        }
    }

    // What a slider does and where it is; a tap puts it back, which is hard to hit with the slider.
    private fun Div.sliderTitle(text: String, changed: Boolean, back: String, onBack: () -> Unit) {
        div {
            row(); justifyCenter()
            div {
                id("slider-title")
                h(22.px); px(12.px); center()
                if (changed) { cursorPointer(); role(Role.Button); label(back); onClick { onBack() } }
                text(text) { size(14.px); color(White) }
            }
        }
    }

    private fun Div.adjustPanel(editor: PhotoEditor) {
        val chosen = editor.adjustment
        val value = editor.edit.value(chosen)
        val shown = (value * 100).roundToInt()
        sliderTitle("${chosen.label}  ${if (shown > 0) "+$shown" else "$shown"}", value != 0f, "${chosen.label} back to 0") {
            editor.adjust(chosen, 0f)
        }
        slider(value, chosen.from..1f, step = 0.01f, style = { id("edit-adjust"); label(chosen.label) }) { editor.adjust(chosen, it) }
        div {
            id("adjustments")
            row(); gap(2.px); mx((-16).px); px(12.px); overflowXScroll()
            if (!editor.item.video) {
                choice("adjust-auto", GalleryIcons.Auto, "Auto", editor.balanced, changed = false) { editor.balance() }
                choice("adjust-colours", GalleryIcons.Colours, "Colours", selected = false, changed = editor.edit.colours.isNotEmpty()) { editor.mixing = true }
            }
            for (adjustment in if (editor.item.video) VIDEO_ADJUSTMENTS else Adjustment.entries) {
                choice("adjust-${adjustment.name}", GalleryIcons.of(adjustment), adjustment.label, chosen == adjustment, editor.edit.value(adjustment) != 0f) {
                    editor.adjustment = adjustment
                }
            }
        }
    }

    // One colour of the photo at a time: which, and what becomes of it.
    private fun Div.coloursPanel(editor: PhotoEditor) {
        val chosen = editor.colour
        val shift = editor.edit.shift(chosen)
        div {
            row(); itemsCenter(); justifyBetween(); h(36.px); mx((-6).px)
            div {
                id("colours-back")
                size(32.px, 36.px); center(); cursorPointer()
                role(Role.Button); label("Back to the sliders for all of the photo")
                onClick { editor.mixing = false }
                icon(GalleryIcons.Back) { size(20.px); stroke(2f); color(White) }
            }
            for (colour in PhotoColour.entries) {
                val changed = colour in editor.edit.colours
                div {
                    id("colour-${colour.name}")
                    size(30.px, 36.px); center(); cursorPointer()
                    role(Role.Button); label(if (changed) "${colour.label}, changed" else colour.label); selected(colour == chosen)
                    onClick { editor.colour = colour }
                    div {
                        size(30.px); center(); roundedFull()
                        if (colour == chosen) border(2.px, White)
                        div { size(20.px); roundedFull(); bg(Color(colour.ink)) }
                    }
                    if (changed) div { absolute(); right(0.px); top(2.px); size(9.px); roundedFull(); bg(theme.palette.accent) }
                }
            }
            val only = editor.edit.keepsOnly(chosen)
            div {
                id("colour-only")
                h(32.px); px(10.px); center(); cursorPointer(); rounded(16.px); bg(if (only) White else Chip)
                role(Role.Button); label("Keep only ${chosen.label.lowercase()}, the rest grey"); selected(only)
                onClick { editor.keepOnly(!only) }
                text("Only this") { size(12.px); color(if (only) Black else White); singleLine() }
            }
        }
        div {
            col(); gap(2.px)
            colourSlider("hue", "Hue", shift.hue) { editor.shift(editor.edit.shift(chosen).copy(hue = it)) }
            colourSlider("saturation", "Saturation", shift.saturation) { editor.shift(editor.edit.shift(chosen).copy(saturation = it)) }
            colourSlider("brightness", "Brightness", shift.brightness) { editor.shift(editor.edit.shift(chosen).copy(brightness = it)) }
        }
    }

    // Its name, which puts it back to 0, the slider, and where it is.
    private fun Div.colourSlider(key: String, name: String, value: Float, onChange: (Float) -> Unit) {
        val shown = (value * 100).roundToInt()
        div {
            row(); itemsCenter(); gap(10.px); h(32.px)
            div {
                id("colour-$key-name")
                w(70.px); h(32.px); row(); itemsCenter(); flexNone()
                if (value != 0f) { cursorPointer(); role(Role.Button); label("$name back to 0"); onClick { onChange(0f) } }
                text(name) { size(13.px); color(White); singleLine() }
            }
            div { flex1(); minW(0.px); slider(value, -1f..1f, step = 0.01f, style = { id("colour-$key"); label(name) }) { onChange(it) } }
            text(if (shown > 0) "+$shown" else "$shown") { w(34.px); flexNone(); textEnd(); size(13.px); color(if (shown == 0) Dim else White) }
        }
    }

    // One round button of a row that scrolls, its name below; a dot says that it changes something.
    private fun Div.choice(key: String, path: String, name: String, selected: Boolean, changed: Boolean, onTap: () -> Unit) {
        div {
            id(key)
            col(); itemsCenter(); gap(4.px); w(66.px); flexNone(); cursorPointer()
            role(Role.Button); label(if (changed) "$name, changed" else name); selected(selected)
            onClick { onTap() }
            div {
                size(44.px); center(); roundedFull(); bg(if (selected) White else Chip)
                icon(path) { size(22.px); stroke(1.8f); color(if (selected) Black else White) }
                if (changed) div { absolute(); right(1.px); top(1.px); size(9.px); roundedFull(); bg(theme.palette.accent) }
            }
            text(name) { size(11.px); color(if (selected) White else Dim); singleLine() }
        }
    }

    private fun Div.filterPanel(editor: PhotoEditor) {
        val chosen = editor.edit.filter
        if (chosen != null) {
            val strength = editor.edit.filterStrength
            sliderTitle("${chosen.label}  ${(strength * 100).roundToInt()}", strength != 1f, "${chosen.label} at its full strength") {
                editor.filterStrength(1f)
            }
            slider(strength, 0f..1f, step = 0.01f, style = { id("edit-strength"); label("Strength of ${chosen.label}") }) { editor.filterStrength(it) }
        }
        div {
            id("filters")
            row(); gap(8.px); mx((-16).px); px(16.px); overflowXScroll()
            filterChoice(editor, null)
            for (filter in PhotoFilter.entries) filterChoice(editor, filter)
        }
    }

    private fun Div.filterChoice(editor: PhotoEditor, filter: PhotoFilter?) {
        val selected = editor.edit.filter == filter
        val name = filter?.label ?: "None"
        div {
            id("filter-${filter?.name ?: "None"}")
            col(); itemsCenter(); gap(4.px); w(60.px); flexNone(); cursorPointer()
            role(Role.Button); label(name); selected(selected)
            onClick { editor.filter(filter) }
            div {
                size(60.px); center(); rounded(14.px); overflowHidden(); bg(Chip)
                val picture = filter?.let { editor.filterPreviews[it] }
                if (picture != null) img(picture) { size(60.px); fit(ObjectFit.Cover) }
                if (filter == null) icon(GalleryIcons.None) { size(22.px); stroke(1.8f); color(White) }
                if (selected) div { absolute(); left(0.px); top(0.px); size(60.px); rounded(14.px); border(2.px, theme.palette.accent) }
            }
            text(name) { size(11.px); color(if (selected) White else Dim) }
        }
    }
}

/** What [INKS] are called, for who cannot see them. */
private val INK_NAMES = listOf("White", "Black", "Red", "Orange", "Yellow", "Green", "Blue", "Violet", "Pink")

/** What people put on photos; any other emoji can be typed. */
private val STICKERS = listOf(
    "\u2764\uFE0F", "\uD83D\uDE02", "\uD83D\uDE0D", "\uD83D\uDE0E", "\uD83E\uDD73", "\uD83D\uDE18", "\uD83D\uDE2E", "\uD83D\uDC4D", "\uD83D\uDD25",
    "\u2B50", "\uD83C\uDF89", "\uD83C\uDF82", "\u2600\uFE0F", "\uD83C\uDF08", "\uD83C\uDF38", "\uD83D\uDC36", "\uD83D\uDC31", "\u27A1\uFE0F", "\u2705", "\u274C",
)

/** How high a new sticker is, as a fraction of the photo's longest side. */
private const val STICKER_SIZE = 0.18f

/** The strip of a video's pictures, the grips at its ends, and how far beside one a finger still takes it. */
private const val STRIP = 46f
private const val GRIP = 14f
private const val REACH = 30f

/** A time to the tenth of a second, as cutting needs it: "0:03.2". */
private fun tenths(millis: Long): String {
    val tenths = (millis + 50) / 100
    return "${tenths / 600}:${(tenths / 10 % 60).toString().padStart(2, '0')}.${tenths % 10}"
}

/** "+2.5°" or "−4°". */
private fun tiltText(degrees: Float): String {
    val halves = (abs(degrees) * 2).roundToInt()
    return (if (degrees > 0) "+" else "\u2212") + halves / 2 + (if (halves % 2 == 1) ".5" else "") + "\u00b0"
}

/** The space between the viewer's pages, seen while they follow the finger. */
private const val PAGE_GAP = 24f

/** How far a finger moves on the viewer before it is a swipe, a pan or a pull. */
private const val DRAG_SLOP = 8f

/** The part of the width a swipe must cover for the next photo, unless it is flicked. */
private const val PAGE_TURN = 0.15f

/** How fast a finger lifts, in logical pixels a second, for a short flick to count. */
private const val FLING = 500f

/** Takes the pages to where a finger let them go, and back a photo that was pulled less far. */
private val SETTLE = Spring(350)

/** How long a photo takes to grow from its cell, and to go back into it. */
private const val GROW_MILLIS = 240

/** The part of the height a pull down must cover to close the photo, unless it is flicked. */
private const val CLOSE_PULL = 0.12f

/** The part of the height a pull up must cover to open the details. */
private const val DETAILS_PULL = 0.08f

/** How much a photo pulled down the whole height shrinks. */
private const val PULL_SHRINK = 0.4f

/** The viewer's top bar, under the status bar. */
private const val TOP_BAR = 64f

/** The viewer's bottom bar, over the navigation bar. */
private const val BOTTOM_BAR = 80f

/** The row of a video's controls, above the bottom bar (G3). */
private const val VIDEO_CONTROLS = 56f

/** How far a double tap on a video skips, back or on. */
private const val SKIP_MILLIS = 10_000L

/** How long a tap waits for a second one before it shows or hides the bars. */
private const val DOUBLE_TAP_WAIT = 300L

/**
 * The most pixels a zoomed photo is decoded at: 32 MB. The S24's screen has 4.5 million, so
 * this is a fitted photo's pixels about four times over.
 */
private const val ZOOMED_PIXELS = 8_000_000L

/** What a finger on the viewer does once it has moved: turn the pages, pan the zoomed photo, pull it. */
private enum class StageDrag { None, Undecided, Pages, Pan, Pull }

// How much a photo pulled down by [pull] shrinks; pulled up it stays as it is.
private fun shrink(pull: Float, height: Float): Float = 1f - PULL_SHRINK * (pull / height).coerceIn(0f, 1f)

// How far a photo pulled by [pull] moves: with the finger down, half as far up, where the
// details come.
private fun lift(pull: Float): Float = if (pull < 0f) pull / 2f else pull
/** A day header's height in the grid. */
private const val HEADER = 44f
/** The fast scroller shows from this many rows on; shorter grids are flung through. */
private const val FAST_SCROLL_ROWS = 40
private const val SCROLLER_W = 16f
private const val THUMB_H = 44f

// How long the grid's place stays beside it once it lies still, and how it comes and goes.
private const val PLACE_MILLIS = 900L
private const val PLACE_IN = 100
private const val PLACE_OUT = 250
private const val BUBBLE_W = 170f
/** How far two fingers spread or close before the grid changes by a column. */
private const val PINCH_STEP = 1.3f

// A finger that selects scrolls the grid this near to its upper and lower edge, in pixels, at up
// to this many a second, once it went this far from where it pressed.
private const val EDGE = 90f
private const val EDGE_SPEED = 1_100f
private const val EDGE_SLOP = 24f
private const val FRAME_MILLIS = 16L
private const val ALBUM_PAD = 16f
private const val ALBUM_GAP = 14f
/** The narrowest an album's card gets before the list takes another column; a phone has two. */
private const val MIN_ALBUM = 170f
private const val PANEL = 214f
/** Wide enough for the five tabs beside each other. */
private const val SIDE_PANEL = 380f
private const val HANDLE = 36f
private val Black = rgb(0x000000)
private val White = rgb(0xFFFFFF)
private val Dim = rgb(0xB0B0B0)
private val Chip = rgb(0xFFFFFF).withAlpha(0.14f)

// The ground of what lies right on a photo: beside one, on the viewer's black, it looks as [Chip]
// does, and on a white one it is still dark enough for white signs and words, and for the red heart.
private val OverPhoto = rgb(0x282828).withAlpha(0.9f)

/** The shade under the viewer's top bar: white words on it read on a white photo too (4.7:1). */
private const val OVER_PHOTO = 0.55f
private val FavouriteRed = rgb(0xFF4D5E)

/** The viewer's and the editor's icons, on a 24 unit grid like [AppIcons]. */
private object GalleryIcons {
    const val Back = "M15 5l-7 7 7 7"
    const val Albums = "M7 4h13v13H7zM4 7v13h13"
    const val Plus = "M12 5v14M5 12h14"
    const val AddToAlbum = "M20 11V4H7v13h5M4 7v13h8M18 14v7M14.5 17.5h7"
    const val TakeOut = "M20 11V4H7v13h5M4 7v13h8M14.5 17.5h7"
    const val Pin = "M9 4h6l-1 6 3.5 3.5h-11L10 10zM12 13.5V21"
    const val Down = "M5 9l7 7 7-7"
    const val Up = "M5 15l7-7 7 7"
    const val Check = "M5 12.5l4.5 4.5L19 7.5"
    const val Trash = "M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 11v6M14 11v6"
    const val Share = "M18 8a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM6 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM18 22a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM8.6 13.5l6.8 4M15.4 6.5l-6.8 4"
    const val More = "M12 5.5v.01M12 12v.01M12 18.5v.01"
    const val Restore = "M4 12a8 8 0 1 0 2.3-5.7M4 4v4h4"
    const val Close = "M6 6l12 12M18 6 6 18"
    const val Place = "M12 21s-6.5-6.2-6.5-11.5a6.5 6.5 0 0 1 13 0C18.5 14.8 12 21 12 21zM12 7.5a2 2 0 1 1 0 4 2 2 0 0 1 0-4z"
    const val Muted = "M4 9h4l5-4.5v15L8 15H4zM16 9.5l5 5M21 9.5l-5 5"
    const val Edit = "M4 20h4L19 9l-4-4L4 16zM13.5 6.5l4 4"
    const val Undo = "M9 14 4 9l5-5M4 9h10.5a5.5 5.5 0 0 1 0 11H11"
    const val Redo = "M15 14l5-5-5-5M20 9H9.5a5.5 5.5 0 0 0 0 11H13"
    const val Crop = "M6 2v16h16M2 6h16v16"
    const val Adjust = "M12 7a5 5 0 1 1 0 10 5 5 0 0 1 0-10zM12 2v2.5M12 19.5V22M2 12h2.5M19.5 12H22M4.9 4.9l1.8 1.8M17.3 17.3l1.8 1.8M4.9 19.1l1.8-1.8M17.3 6.7l1.8-1.8"
    const val Rotate = "M20 12a8 8 0 1 1-2.3-5.7M20 3v4h-4"
    const val Flip = "M12 3v18M9 6 3 18h6zM15 6l6 12h-6z"
    const val Brightness = Adjust
    const val Filters = "M12 3.5a5.5 5.5 0 1 1 0 11 5.5 5.5 0 0 1 0-11zM8 9.5a5.5 5.5 0 1 1 0 11 5.5 5.5 0 0 1 0-11zM16 9.5a5.5 5.5 0 1 1 0 11 5.5 5.5 0 0 1 0-11z"
    const val Auto = "M5 19 15 9M13 7l4 4M18 3v4M16 5h4M7 4v3M5.5 5.5h3M19 14v3M17.5 15.5h3"
    const val Colours = "M12 3.5c-5 0-9 3.8-9 8.5s4 8.5 9 8.5c1.4 0 2-.9 2-1.8 0-1.4-1.2-1.5-1.2-2.8 0-1 .9-1.7 2-1.7H17c2.3 0 4-1.7 4-4 0-3.9-4-6.7-9-6.7zM7.5 11v.01M11 7.5v.01M15.5 8.5v.01"
    const val None = "M12 4a8 8 0 1 1 0 16 8 8 0 0 1 0-16zM6.3 6.3l11.4 11.4"
    const val Exposure = "M4 4h16v16H4zM4 20 20 4M7 8.5h4M9 6.5v4M13.5 16h4"
    const val Contrast = "M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18zM12 3v18a9 9 0 0 0 0-18z"
    const val Highlights = "M13 5a7 7 0 0 1 0 14zM9.5 6H4M8.5 10H3M8.5 14H3M9.5 18H4"
    const val Shadows = "M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18zM12 7h7.5M12 11h9M12 15h8.5M12 3v18"
    const val Saturation = "M12 3.5s6 6.4 6 10.5a6 6 0 0 1-12 0c0-4.1 6-10.5 6-10.5z"
    const val Warmth = "M14 14V5a2 2 0 0 0-4 0v9a4 4 0 1 0 4 0zM12 9v8"
    const val Tint = "M20 4a2.8 2.8 0 0 0-4 0l-2.5 2.5-1-1L11 7l6 6 1.5-1.5-1-1L20 8a2.8 2.8 0 0 0 0-4zM12.5 8.5 5 16v3h3l7.5-7.5"
    const val Sharpness = "M12 4 21 20H3z"
    const val Definition = "M3 18 9 7l4 7 2.5-4L21 18z"
    const val Vignette = "M3 5h18v14H3zM12 8c3.3 0 6 1.8 6 4s-2.7 4-6 4-6-1.8-6-4 2.7-4 6-4z"
    const val Grain = "M6 6v.01M12 5v.01M18 7v.01M8 11v.01M14 10v.01M19 13v.01M5 15v.01M11 15v.01M16 17v.01M8 19v.01M13 19.5v.01"

    const val Remove = "M4 8V4h4M16 4h4v4M20 16v4h-4M8 20H4v-4M9 9l6 6M15 9l-6 6"
    const val Trim = "M6 9a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5zM6 20a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5zM8 7.8 20 17M8 16.2 20 7"
    const val Draw = "M4 20c2-6 6-1 8-5s-3-4-1-7M14 6l4 4M12.5 11.5 18 4l3 3-7.5 5.5z"
    const val Text = "M5 7V5h14v2M12 5v14M9 19h6"
    const val Pen = "M4 20l1-4L16 5l3 3L8 19zM14 7l3 3"
    const val Marker = "M9 14l-3 3v3h5l1.5-2.5M9 14l3.5 3.5L20 10l-5-5zM4 21h16"
    const val Mosaic = "M4 4h5.3v5.3H4zM14.7 4H20v5.3h-5.3zM9.3 9.3h5.4v5.4H9.3zM4 14.7h5.3V20H4zM14.7 14.7H20V20h-5.3z"
    const val Eraser = "M9 20h11M13.5 5 20 11.5 12 19.5H8L4.5 16zM9 9.5l6.5 6.5"
    const val Field = "M4 6h16v12H4zM9 10V9h6v1M12 9v6"
    const val Pull = "M8 8l8 8M8 13V8h5M16 11v5h-5"

    fun of(tool: EditTool): String = when (tool) {
        EditTool.Trim -> Trim
        EditTool.Crop -> Crop
        EditTool.Filters -> Filters
        EditTool.Adjust -> Adjust
        EditTool.Remove -> Remove
        EditTool.Draw -> Draw
        EditTool.Text -> Text
    }

    fun of(brush: Brush): String = when (brush) {
        Brush.Pen -> Pen
        Brush.Marker -> Marker
        Brush.Mosaic -> Mosaic
        Brush.Eraser -> Eraser
    }

    fun of(adjustment: Adjustment): String = when (adjustment) {
        Adjustment.Brightness -> Brightness
        Adjustment.Exposure -> Exposure
        Adjustment.Contrast -> Contrast
        Adjustment.Highlights -> Highlights
        Adjustment.Shadows -> Shadows
        Adjustment.Saturation -> Saturation
        Adjustment.Warmth -> Warmth
        Adjustment.Tint -> Tint
        Adjustment.Sharpness -> Sharpness
        Adjustment.Definition -> Definition
        Adjustment.Vignette -> Vignette
        Adjustment.Grain -> Grain
    }
}
