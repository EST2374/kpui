package dev.kpui.examples.apps.gallery

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.accessGate
import dev.kpui.examples.apps.phone.drop

/** The gallery's light and dark theme, starting in [mode]: the phone's own gallery is plain. */
fun galleryThemes(mode: ThemeMode = ThemeMode.System): Themes = Themes(
    light = Theme.light().withAccent(rgb(0x3B6FE0)),
    dark = Theme.dark().withAccent(rgb(0x8AB4F8), onAccent = rgb(0x0B1E3F)),
    mode = mode,
)

/** The space between cells, as thin as the phone's gallery has it. */
private const val GAP = 2f

/** The narrowest a cell gets before the grid takes another column; a phone has four. */
private const val MIN_CELL = 110f

/**
 * The gallery's screen (APPS-ROADMAP.md, G1): the photos and videos as a grid, newest first,
 * under a header for each day. Until it may read them it explains why it needs them.
 */
class GalleryView(val model: GalleryModel, val themes: Themes = galleryThemes()) : View() {
    override fun render(): Element = surface(themes) {
        val shown = model.viewing
        if (shown != null) {
            val editor = model.editor
            if (editor != null) editorScreen(editor) else viewer(shown)
            return@surface
        }
        col(); bg(theme.palette.window)
        val open = model.album
        if (open != null) {
            albumScreen(open)
            return@surface
        }
        div {
            row(); itemsCenter(); h(56.px); px(20.px); flexNone()
            text(if (model.tab == GalleryTab.Albums) "Albums" else "Photos") { size(22.px); weight(FontWeight.SemiBold) }
        }
        accessGate(
            model.access,
            title = "Your photos and videos",
            why = "The app shows the photos and videos on this phone. Nothing leaves the phone.",
            icon = AppIcons.Photo,
        ) {
            if (model.tab == GalleryTab.Albums) albumList() else grid()
        }
        tabBar()
    }

    // The two pages, as the phone's gallery has them at the bottom.
    private fun ParentElement.tabBar() = div {
        id("gallery-tabs")
        row(); justifyCenter(); gap(8.px); h(60.px); flexNone(); py(6.px)
        tab("tab-photos", AppIcons.Photo, "Photos", GalleryTab.Photos)
        tab("tab-albums", GalleryIcons.Albums, "Albums", GalleryTab.Albums)
    }

    private fun ParentElement.tab(key: String, path: String, label: String, page: GalleryTab) = div {
        id(key); w(96.px); col(); center(); gap(3.px); cursorPointer()
        role(Role.Tab); label(label)
        onClick { model.show(page) }
        val chosen = model.tab == page
        if (chosen) drop(theme.palette.surface, 16f)
        val color = if (chosen) theme.palette.text else theme.palette.textMuted
        icon(path) { size(22.px); stroke(1.8f); color(color) }
        text(label) { size(11.px); weight(FontWeight.Medium); color(color) }
    }

    // -----------------------------------------------------------------------------------------
    // The albums (G4): a card for each, its newest photo as the cover, two a row on a phone.

    private fun Div.albumList() {
        val albums = model.albums
        val width = windowSize().width
        val columns = maxOf(2, ((width - 2 * ALBUM_PAD) / MIN_ALBUM).toInt())
        val side = (width - 2 * ALBUM_PAD - ALBUM_GAP * (columns - 1)) / columns
        val rows = (albums.size + columns - 1) / columns
        list(count = rows, key = { "albums$it" }, estimatedHeight = (side + 56f).px,
            block = { id("albums"); flex1() }) { index ->
            row(); gap(ALBUM_GAP.px); px(ALBUM_PAD.px); pb(18.px)
            for (i in index * columns until minOf(albums.size, (index + 1) * columns)) albumCard(albums[i], side)
        }
    }

    private fun Div.albumCard(album: Album, side: Float) {
        val palette = theme.palette
        div {
            id("album-${album.key}")
            col(); w(side.px); flexNone(); gap(2.px)
            role(Role.Button); label("${album.name}, ${albumCount(album)}")
            if (album.items.isNotEmpty()) {
                cursorPointer()
                onClick { model.openAlbum(album) }
            }
            div {
                size(side.px); flexNone(); overflowHidden(); mb(6.px)
                drop(palette.surface, 18f)
                val cover = album.cover
                if (cover != null) {
                    img(model.source.thumbnail(cover)) { size(side.px); bg(palette.surfacePressed) }
                } else {
                    // The favourites before the first one: where they will be.
                    div { size(side.px); center(); icon(AppIcons.Heart) { size(36.px); stroke(1.6f); color(palette.textMuted) } }
                }
            }
            text(album.name) { size(15.px); weight(FontWeight.Medium); ellipsis() }
            text(albumCount(album)) { size(12.px); color(palette.textMuted); ellipsis() }
        }
    }

    // An album open: its name and counts over its media, without day headers.
    private fun Div.albumScreen(album: Album) {
        id("album")
        onBack { model.back() }
        focusable()
        onKeyDown { event -> if (event.key == Keys.Escape) model.back() else event.propagate() }
        div {
            row(); itemsCenter(); gap(8.px); h(64.px); px(8.px); flexNone()
            div {
                id("album-back")
                size(44.px); center(); flexNone(); cursorPointer()
                role(Role.Button); label("Back")
                onClick { model.back() }
                icon(GalleryIcons.Back) { size(22.px); stroke(1.8f); color(theme.palette.text) }
            }
            div {
                col(); flex1(); minW(0.px)
                text(album.name) { size(20.px); weight(FontWeight.SemiBold); ellipsis() }
                text(albumCount(album)) { size(12.px); color(theme.palette.textMuted) }
            }
        }
        val width = windowSize().width
        val columns = maxOf(4, (width / MIN_CELL).toInt())
        val side = (width - GAP * (columns - 1)) / columns
        val rows = model.albumRows(columns)
        list(count = rows.size, key = { rows[it].key }, estimatedHeight = side.px,
            block = { id("album-grid"); flex1() }) { index ->
            val row = rows[index]
            if (row is GridRow.Cells) cells(row, side)
        }
    }

    private fun Div.grid() {
        if (model.loaded && model.media.isEmpty()) {
            div {
                col(); flex1(); center()
                text("No photos yet.") { color(theme.palette.textMuted) }
            }
            return
        }
        val width = windowSize().width
        val columns = maxOf(4, (width / MIN_CELL).toInt())
        val side = (width - GAP * (columns - 1)) / columns
        val rows = model.rows(columns)
        list(count = rows.size, key = { rows[it].key }, estimatedHeight = side.px,
            block = { id("grid"); flex1() }) { index ->
            when (val row = rows[index]) {
                is GridRow.Header -> header(row)
                is GridRow.Cells -> cells(row, side)
            }
        }
    }

    private fun Div.header(row: GridRow.Header) {
        row(); itemsEnd(); h(44.px); px(16.px); pb(10.px)
        text(row.label) { size(15.px); weight(FontWeight.SemiBold) }
    }

    private fun Div.cells(row: GridRow.Cells, side: Float) {
        row(); gap(GAP.px); h((side + GAP).px); pb(GAP.px)
        for (item in row.items) cell(item, side)
    }

    private fun Div.cell(item: MediaItem, side: Float) {
        val palette = theme.palette
        div {
            id("media-${item.id}")
            w(side.px); h(side.px); flexNone()
            cursorPointer()
            onClick { model.open(item) }
            img(model.source.thumbnail(item)) { size(side.px); bg(palette.surfacePressed) }
            if (item.video) {
                // As the phone's gallery: a play mark and the length, bottom left, on a shade
                // that keeps it readable on a white picture.
                div {
                    absolute(); left(6.px); bottom(6.px)
                    row(); itemsCenter(); gap(3.px); px(5.px); py(2.px); rounded(4.px)
                    bg(rgb(0x000000).withAlpha(0.35f))
                    icon(AppIcons.Play) { size(10.px); color(rgb(0xFFFFFF)) }
                    text(model.durationOf(item.durationMillis)) { size(11.px); weight(FontWeight.SemiBold); color(rgb(0xFFFFFF)) }
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // The viewer (G2) and the editor (G9). Both are dark whatever the theme, as a phone's
    // gallery has them: a photo looks right on black.

    // Where a swipe across the photo started.
    private var swipeFrom = 0f

    private fun Div.viewer(item: MediaItem) {
        id("viewer")
        col(); sizeFull(); bg(Black)
        focusable()
        onBack { model.back() }
        onKeyDown { event ->
            when (event.key) {
                Keys.Left -> model.previous()
                Keys.Right -> model.next()
                Keys.Escape -> model.back()
                else -> event.propagate()
            }
        }
        div {
            row(); itemsCenter(); gap(12.px); h(64.px); px(12.px); flexNone()
            roundButton("viewer-back", GalleryIcons.Back, "Back") { model.back() }
            div {
                col()
                val day = model.dates.day(item.taken)
                text(model.dayLabel(day)) { size(16.px); weight(FontWeight.SemiBold); color(White) }
                text(model.dates.time(item.taken)) { size(13.px); color(Dim) }
            }
        }
        div {
            id("viewer-stage")
            flex1(); center(); overflowHidden()
            // A swipe: the picture does not follow the finger yet (K11's pager will), it
            // changes once the finger lifts far enough to the side.
            onMouseDown { swipeFrom = it.position.x }
            onMouseUp {
                val dx = it.position.x - swipeFrom
                if (dx < -SWIPE) model.next() else if (dx > SWIPE) model.previous()
            }
            img(model.source.picture(item)) { sizeFull(); fit(ObjectFit.Contain) }
            if (item.video) {
                // Videos play in G3; until then the mark says what it is.
                div {
                    absolute(); inset(0.px); center()
                    div {
                        size(64.px); roundedFull(); center(); bg(Black.withAlpha(0.5f))
                        icon(AppIcons.Play) { size(28.px); color(White) }
                    }
                }
            }
        }
        div {
            row(); justifyCenter(); itemsCenter(); h(80.px); flexNone()
            if (model.canEdit) {
                div {
                    id("viewer-edit")
                    row(); itemsCenter(); gap(8.px); h(48.px); px(22.px); cursorPointer()
                    drop(Chip, radius = 22f)
                    onClick { model.edit() }
                    icon(GalleryIcons.Edit) { size(20.px); stroke(1.8f); color(White) }
                    text("Edit") { size(15.px); color(White) }
                }
            }
        }
    }

    private fun Div.roundButton(key: String, path: String, label: String, enabled: Boolean = true, onTap: () -> Unit) {
        div {
            id(key)
            size(44.px); center(); flexNone(); cursorPointer()
            drop(Chip, radius = 22f)
            role(Role.Button); label(label)
            if (!enabled) opacity(0.35f) else onClick { onTap() }
            icon(path) { size(22.px); stroke(1.8f); color(White) }
        }
    }

    // The crop drag in progress: the box when it began and where the finger went down.
    private var dragFrom = CropBox()
    private var dragX = 0f
    private var dragY = 0f

    private fun Div.editorScreen(editor: PhotoEditor) {
        id("editor")
        col(); sizeFull(); bg(Black)
        onBack { model.back() }
        val edit = editor.edit
        div {
            row(); itemsCenter(); gap(8.px); h(64.px); px(12.px); flexNone()
            roundButton("edit-close", GalleryIcons.Close, "Close") { model.closeEditor() }
            roundButton("edit-undo", GalleryIcons.Undo, "Undo", editor.canUndo) { editor.undo() }
            roundButton("edit-redo", GalleryIcons.Redo, "Redo", editor.canRedo) { editor.redo() }
            div { flex1() }
            div {
                id("edit-reset")
                h(44.px); px(12.px); center(); cursorPointer()
                if (edit == PhotoEdit()) opacity(0.35f) else onClick { editor.reset() }
                text("Reset") { size(15.px); color(White) }
            }
            div {
                id("edit-save")
                h(44.px); px(18.px); center(); cursorPointer()
                drop(theme.palette.accent, radius = 22f)
                if (!edit.isNone && !editor.saving) onClick { editor.save() } else opacity(0.5f)
                text(if (editor.saving) "Saving…" else "Save copy") { size(15.px); weight(FontWeight.SemiBold); color(theme.palette.onAccent) }
            }
        }
        val size = windowSize()
        // Room for the picture with the crop handles, which stick out half beyond its corners:
        // the stage clips them otherwise. The system bars take from the window's height.
        val safe = SystemAppearance.safeArea
        val areaW = size.width - safe.left - safe.right - HANDLE - 8f
        val areaH = size.height - safe.top - safe.bottom - 64f - PANEL - HANDLE - 8f
        div {
            id("edit-stage")
            flex1(); center(); overflowHidden()
            when {
                editor.failed -> text("This picture cannot be read.") { color(Dim) }
                editor.previewWidth == 0 -> text("Opening…") { color(Dim) }
                else -> {
                    val scale = minOf(areaW / editor.previewWidth, areaH / editor.previewHeight)
                    val w = editor.previewWidth * scale
                    val h = editor.previewHeight * scale
                    div {
                        size(w.px, h.px); flexNone()
                        val picture = editor.preview
                        if (picture != null) img(picture) { size(w.px, h.px); fit(ObjectFit.Fill) } else div { size(w.px, h.px); bg(Chip) }
                        if (editor.tool == EditTool.Crop) cropFrame(editor, edit.crop, w, h)
                    }
                }
            }
        }
        div {
            col(); h(PANEL.px); flexNone(); gap(10.px); px(16.px); pb(8.px); justifyEnd()
            if (editor.tool == EditTool.Crop) cropPanel(editor) else adjustPanel(editor)
            div {
                row(); justifyCenter(); gap(8.px)
                tab("edit-tab-crop", GalleryIcons.Crop, "Crop", editor.tool == EditTool.Crop) { editor.show(EditTool.Crop) }
                tab("edit-tab-adjust", GalleryIcons.Adjust, "Adjust", editor.tool == EditTool.Adjust) { editor.show(EditTool.Adjust) }
            }
        }
    }

    private fun Div.tab(key: String, path: String, label: String, selected: Boolean, onTap: () -> Unit) {
        val tint = if (selected) theme.palette.accent else White
        div {
            id(key)
            row(); itemsCenter(); gap(6.px); h(44.px); px(16.px); cursorPointer()
            if (selected) drop(Chip, radius = 22f)
            role(Role.Tab); label(label)
            onClick { onTap() }
            icon(path) { size(20.px); stroke(1.8f); color(tint) }
            text(label) { size(14.px); color(tint) }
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
            onMouseDown { dragFrom = editor.edit.crop; dragX = it.position.x; dragY = it.position.y }
            onMouseMove { if (it.isDragging) editor.moveCrop(dragFrom, (it.position.x - dragX) / w, (it.position.y - dragY) / h) else it.propagate() }
            onMouseUp { editor.moveCrop(dragFrom, (it.position.x - dragX) / w, (it.position.y - dragY) / h, last = true) }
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
                onMouseDown { dragFrom = editor.edit.crop; dragX = it.position.x; dragY = it.position.y }
                onMouseMove { if (it.isDragging) editor.dragCorner(corner, dragFrom, (it.position.x - dragX) / w, (it.position.y - dragY) / h) else it.propagate() }
                onMouseUp { editor.dragCorner(corner, dragFrom, (it.position.x - dragX) / w, (it.position.y - dragY) / h, last = true) }
                div { size(14.px); drop(White, radius = 5f) }
            }
        }
    }

    private fun Div.cropPanel(editor: PhotoEditor) {
        div {
            row(); justifyCenter(); gap(10.px)
            roundButton("edit-turn", GalleryIcons.Rotate, "Turn") { editor.turn() }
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

    private fun Div.adjustPanel(editor: PhotoEditor) {
        val value = editor.edit.value(editor.adjustment)
        div {
            row(); justifyCenter()
            val shown = (value * 100).toInt()
            text("${editor.adjustment.label}  ${if (shown > 0) "+$shown" else "$shown"}") { size(14.px); color(White) }
        }
        div {
            row(); justifyCenter(); gap(14.px)
            for (adjustment in Adjustment.entries) {
                val selected = editor.adjustment == adjustment
                div {
                    id("adjust-${adjustment.name}")
                    size(48.px); center(); cursorPointer(); roundedFull()
                    bg(if (selected) White else Chip)
                    role(Role.Button); label(adjustment.label)
                    onClick { editor.adjustment = adjustment }
                    icon(GalleryIcons.of(adjustment)) { size(22.px); stroke(1.8f); color(if (selected) Black else White) }
                }
            }
        }
        slider(value, -1f..1f, step = 0.01f) { editor.adjust(editor.adjustment, it) }
    }
}

private const val SWIPE = 60f
private const val ALBUM_PAD = 16f
private const val ALBUM_GAP = 14f
/** The narrowest an album's card gets before the list takes another column; a phone has two. */
private const val MIN_ALBUM = 170f
private const val PANEL = 190f
private const val HANDLE = 36f
private val Black = rgb(0x000000)
private val White = rgb(0xFFFFFF)
private val Dim = rgb(0xB0B0B0)
private val Chip = rgb(0xFFFFFF).withAlpha(0.14f)

/** The viewer's and the editor's icons, on a 24 unit grid like [AppIcons]. */
private object GalleryIcons {
    const val Back = "M15 5l-7 7 7 7"
    const val Albums = "M7 4h13v13H7zM4 7v13h13"
    const val Close = "M6 6l12 12M18 6 6 18"
    const val Edit = "M4 20h4L19 9l-4-4L4 16zM13.5 6.5l4 4"
    const val Undo = "M9 14 4 9l5-5M4 9h10.5a5.5 5.5 0 0 1 0 11H11"
    const val Redo = "M15 14l5-5-5-5M20 9H9.5a5.5 5.5 0 0 0 0 11H13"
    const val Crop = "M6 2v16h16M2 6h16v16"
    const val Adjust = "M12 7a5 5 0 1 1 0 10 5 5 0 0 1 0-10zM12 2v2.5M12 19.5V22M2 12h2.5M19.5 12H22M4.9 4.9l1.8 1.8M17.3 17.3l1.8 1.8M4.9 19.1l1.8-1.8M17.3 6.7l1.8-1.8"
    const val Rotate = "M20 12a8 8 0 1 1-2.3-5.7M20 3v4h-4"
    const val Flip = "M12 3v18M9 6 3 18h6zM15 6l6 12h-6z"
    const val Brightness = Adjust
    const val Contrast = "M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18zM12 3v18a9 9 0 0 0 0-18z"
    const val Saturation = "M12 3.5s6 6.4 6 10.5a6 6 0 0 1-12 0c0-4.1 6-10.5 6-10.5z"

    fun of(adjustment: Adjustment): String = when (adjustment) {
        Adjustment.Brightness -> Brightness
        Adjustment.Contrast -> Contrast
        Adjustment.Saturation -> Saturation
    }
}
