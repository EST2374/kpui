package dev.kpui.examples.apps.gallery

import dev.kpui.Entity
import dev.kpui.Subscription
import dev.kpui.examples.apps.AccessModel
import dev.kpui.examples.apps.Dates
import dev.kpui.examples.apps.Nav
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.SampleDates
import dev.kpui.examples.apps.MemorySettings
import dev.kpui.examples.apps.SettingsStore
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers

/** A row of the photo grid: a day's header, or up to a row's worth of that day's media. */
sealed class GridRow {
    /** A key for the list that stays the same while the media do. */
    abstract val key: Any

    data class Header(val day: Long, val label: String) : GridRow() {
        override val key: Any get() = "day$day"
    }

    /** [items] of one day, at most as many as the grid has columns; [first] is the first one's index. */
    data class Cells(val day: Long, val first: Int, val items: List<MediaItem>) : GridRow() {
        override val key: Any get() = "cells$day-$first"
    }
}

/** The fewest columns a pinch gives the grid. */
private const val MIN_COLUMNS = 3

/** The most columns a pinch gives the grid on a phone; a wide window may have more on its own. */
private const val MAX_COLUMNS = 7

/** The key of the columns the user pinched to, in the gallery's [SettingsStore]. */
private const val COLUMNS = "columns"

/** The gallery's two pages, as the tabs at the bottom choose them. */
enum class GalleryTab { Photos, Albums }

/** The screens of the gallery (U4); the viewer and the editor lie over them. */
sealed interface GalleryScreen {
    /** The tabs: the photos by day, or the albums. */
    data object Library : GalleryScreen

    /** The album [key] (see [Album.key]), over the tabs. */
    data class OpenAlbum(val key: String) : GalleryScreen

    /** The trash, over the albums. */
    data object Trash : GalleryScreen
}

/**
 * The gallery of APPS-ROADMAP.md (track G). G1 shows the phone's photos and videos as a grid,
 * newest first, by day, and keeps up with new ones.
 */
class GalleryModel(
    asker: PlatformAsker,
    val source: MediaSource = SampleMedia(),
    val dates: Dates = SampleDates(),
    /** Where the editor works on pixels: a background thread, the test's thread in tests. */
    private val work: CoroutineContext = Dispatchers.Default,
    /** What the user chose that outlives the app (U2): the grid's columns. */
    private val settings: SettingsStore = MemorySettings(),
) : Entity() {
    /** The photos and videos, all of them or those the user picked. */
    val access = AccessModel(source.need, asker)

    /** The media, newest first. */
    var media: List<MediaItem> by state(emptyList())
        private set

    /** Whether the first read has come back, to tell "none" from "not yet". */
    var loaded: Boolean by state(false)
        private set

    /** The page the tabs show: all photos by day, or the albums (G4). */
    var tab: GalleryTab by state(GalleryTab.Photos)
        private set

    /** Shows [page]; an album that was open closes, so the tab starts at its top. */
    fun show(page: GalleryTab) {
        tab = page
        nav.reset(listOf(GalleryScreen.Library))
        selected = emptySet()
    }

    /**
     * How many columns the grid has at [width] points: one per [minCell] points and at least
     * four, as a phone's gallery starts, unless the user pinched to between three and seven
     * (more on a wide window).
     */
    fun columnsFor(width: Float, minCell: Float): Int {
        val auto = maxOf(4, (width / minCell).toInt())
        return pinchedColumns?.coerceIn(MIN_COLUMNS, maxOf(MAX_COLUMNS, auto)) ?: auto
    }

    /** Changes the grid's columns by [by] (a pinch out is −1: fewer, larger cells); whether they changed. */
    fun pinchColumns(by: Int, width: Float, minCell: Float): Boolean {
        val now = columnsFor(width, minCell)
        val auto = maxOf(4, (width / minCell).toInt())
        val next = (now + by).coerceIn(MIN_COLUMNS, maxOf(MAX_COLUMNS, auto))
        if (next == now) return false
        pinchedColumns = next
        settings[COLUMNS] = next.toString()
        return true
    }

    /** Selects [item], which starts selecting. */
    fun select(item: MediaItem) {
        selected = selected + item.id
    }

    /** Selects [item] or no longer; the last one unselected ends selecting. */
    fun toggleSelected(item: MediaItem) {
        selected = if (item.id in selected) selected - item.id else selected + item.id
    }

    /**
     * The selection while a finger drags over the grid: [base] (what was selected when the drag
     * began) and everything of [shown] from index [from] to index [to], either way round.
     */
    fun selectRange(base: Set<Long>, from: Int, to: Int) {
        val list = shown
        if (list.isEmpty()) return
        val a = from.coerceIn(0, list.lastIndex)
        val b = to.coerceIn(0, list.lastIndex)
        val range = HashSet<Long>(base)
        for (i in minOf(a, b)..maxOf(a, b)) range += list[i].id
        if (range != selected) selected = range
    }

    /** Selects all of [day]'s media, or unselects them when all were selected already. */
    fun toggleDay(day: Long) {
        val ids = shown.filter { dates.day(it.taken) == day }.mapTo(HashSet()) { it.id }
        selected = if (selected.containsAll(ids)) selected - ids else selected + ids
    }

    /** Whether all of [day]'s media are selected. */
    fun daySelected(day: Long): Boolean {
        var any = false
        for (item in shown) if (dates.day(item.taken) == day) {
            if (item.id !in selected) return false
            any = true
        }
        return any
    }

    /** Selects everything shown, or nothing when everything was. */
    fun toggleAll() {
        val ids = shown.mapTo(HashSet()) { it.id }
        selected = if (selected.containsAll(ids)) emptySet() else ids
    }

    /** Ends selecting. */
    fun clearSelection() {
        selected = emptySet()
    }

    /** The selected media, in the order shown. */
    val selection: List<MediaItem> get() = shown.filter { it.id in selected }

    /** Shares the selection. */
    fun shareSelected() {
        val items = selection
        if (items.isEmpty()) return
        launch { source.share(items) }
    }

    /** Makes the selection favourites, or no longer when all of it were; selecting ends once it is done. */
    fun favoriteSelected() {
        val items = selection
        if (items.isEmpty()) return
        val on = !items.all { it.favorite }
        launch {
            if (source.favorite(items, on)) {
                selected = emptySet()
                read()
            }
        }
    }

    /** Moves the selection to the trash, once the user confirms; selecting ends then. */
    fun trashSelected() {
        val items = selection
        if (items.isEmpty()) return
        launch {
            if (source.trash(items)) {
                selected = emptySet()
                read()
            }
        }
    }

    /** The month [day] is in, for the fast scroller: "December 2026". */
    fun monthOf(day: Long): String = dates.month(day)

    /**
     * The screens (U4): the tabs, and an album or the trash over them. The viewer and the
     * editor lie over whichever shows and are not screens of their own: the photo grows out of
     * its cell and goes back into it, and back closes them first.
     */
    val nav = Nav<GalleryScreen>(GalleryScreen.Library)

    // The key of the album open; the album itself follows the media (see [album]).
    private val albumKey: String? get() = (nav.top as? GalleryScreen.OpenAlbum)?.key

    // The item shown full screen, behind [viewing], which keeps [video] in step with it.
    private var front: MediaItem? by state(null)

    /** The photo shown full screen (G2), or `null` while the grid shows. */
    var viewing: MediaItem?
        get() = front
        private set(value) {
            front = value
            followVideo(value)
        }

    /**
     * The video in front and its player (G3), or `null` while a photo shows. Only the page in
     * front has one: swiped away, closed or deleted, its player is freed.
     */
    var video: VideoModel? by state(null)
        private set

    // A video shown gets a player of its own; the same video again (now a favourite, say) keeps it.
    private fun followVideo(item: MediaItem?) {
        val current = video
        val same = current != null && item != null && current.item.id == item.id && (item.id >= 0 || current.item.uri == item.uri)
        if (same && item!!.video) return
        current?.release()
        heldAt = -1
        video = if (item != null && item.video) VideoModel(item, source) else null
    }

    // Where the video in front was when the app went to the background, or −1.
    private var heldAt = -1L

    /**
     * The app went to the background: the video in front stops and frees its player, since a
     * phone has few hardware decoders and an app in the background may be kept for long
     * (back on Android 12+ only stops a task's first activity). [startVideo] brings it back.
     */
    fun stopVideo() {
        val v = video ?: return
        heldAt = if (v.ended) 0 else v.position
        v.release()
        video = null
    }

    /** The app is in front again: the video in front, paused where it was. */
    fun startVideo() {
        val item = viewing ?: return
        if (!item.video || video != null) return
        video = VideoModel(item, source, startAt = maxOf(0, heldAt), autoplay = false)
        heldAt = -1
    }

    override fun release() {
        video?.release()
        video = null
        super.release()
    }

    /** Whether the trash shows (G5), over the tabs and the albums. */
    val trashOpen: Boolean get() = nav.top == GalleryScreen.Trash

    /** What is in the trash, read when it opens and after each change there. */
    var trashed: List<MediaItem> by state(emptyList())
        private set

    /**
     * Whether another app opened the gallery to show one photo (G6): back then returns to that
     * app instead of to the grid.
     */
    var external: Boolean by state(false)
        private set

    /**
     * Called when the user leaves a photo another app opened (the viewer's back button): the
     * Android activity finishes there, back to that app. The system's back needs no call.
     */
    var onLeave: () -> Unit = {}

    // The library's id of the photo handed over, until a read finds it among the media.
    private var findWhenRead: Long? = null

    // ---------------------------------------------------------------------------------------
    // G7: selection and columns.

    /** The ids of the media selected in the grid; while any are, taps select instead of opening. */
    var selected: Set<Long> by state(emptySet())
        private set

    /** Whether the grid is selecting: a long press started it, back or the last unselected item ends it. */
    val selecting: Boolean get() = selected.isNotEmpty()

    // The columns the user pinched to, or null for as many as the width gives; kept across
    // starts, as a phone's gallery keeps them.
    private var pinchedColumns: Int? by state(settings[COLUMNS]?.toIntOrNull())

    /** Whether the viewer's details sheet shows; [openDetails] opens it with the photo's own data. */
    var detailsOpen: Boolean by state(false)

    /** What the shown photo's own data says (camera, place), once [openDetails] read it; else `null`. */
    var info: PhotoInfo? by state(null)
        private set

    // The photo [info] is of.
    private var infoOf = Long.MIN_VALUE

    /** What [info] says about [item], or `null` while it is read or when it is of another photo. */
    fun infoOf(item: MediaItem): PhotoInfo? = info?.takeIf { infoOf == item.id }

    /** Opens the details of the photo shown and reads what its own data says. */
    fun openDetails() {
        val item = viewing ?: return
        detailsOpen = true
        if (infoOf == item.id && info != null) return
        launch {
            val read = source.info(item)
            infoOf = item.id
            info = read
        }
    }

    /**
     * How many times the viewer was opened from the grid or by another app: the viewer starts
     * afresh each time (the photo grows from its cell, the pages do not glide from the last one).
     */
    var opened: Int by state(0)
        private set

    /** The photo [by] places after the one shown among [shown] (−1 the newer one), or `null` at an end. */
    fun neighbour(by: Int): MediaItem? {
        val i = viewingIndex
        return if (i < 0) null else shown.getOrNull(i + by)
    }

    /** The editor of the photo shown (G9), or `null` while it is only looked at. */
    var editor: PhotoEditor? by state(null)
        private set

    // A copy just saved: shown as soon as a read brings it.
    private var showWhenRead: Long? = null

    private var snapshot: MediaSnapshot? = null
    private var watching: Subscription? = null
    private var reading = false
    private var readAgain = false

    // The rows for the last column count asked for: building them walks every item, and the
    // view asks on every render.
    private var rowsFor: List<MediaItem>? = null
    private var rowsColumns = 0
    private var rowsToday = 0L
    private var rows: List<GridRow> = emptyList()

    // The albums for the last media: grouping walks every item, and the view asks on every render.
    private var albumsFor: List<MediaItem>? = null
    private var albumList: List<Album> = emptyList()
    private var albumRowsFor: Album? = null
    private var albumRowsColumns = 0
    private var albumRowList: List<GridRow> = emptyList()

    init {
        observe(access) { if (it.allowed) start() }
    }

    /**
     * Looks at what is allowed: when the app starts and each time it comes to the front. The
     * media are read again then (only what changed): the user may have picked more photos.
     */
    fun resume() {
        access.check()
        if (access.allowed) read()
    }

    /** The grid's rows for [columns] columns: each day's header, then its media in rows. */
    fun rows(columns: Int): List<GridRow> {
        val today = dates.day(dates.now())
        if (rowsFor === media && rowsColumns == columns && rowsToday == today) return rows
        val built = ArrayList<GridRow>()
        var i = 0
        val all = media
        while (i < all.size) {
            val day = dates.day(all[i].taken)
            var end = i
            while (end < all.size && dates.day(all[end].taken) == day) end++
            built += GridRow.Header(day, dayLabel(day, today))
            var start = i
            while (start < end) {
                val stop = minOf(start + columns, end)
                built += GridRow.Cells(day, start, all.subList(start, stop))
                start = stop
            }
            i = end
        }
        rowsFor = all
        rowsColumns = columns
        rowsToday = today
        rows = built
        return built
    }

    /** The albums (G4): all media, the favourites, then a folder each. */
    val albums: List<Album>
        get() {
            val all = media
            if (albumsFor !== all) {
                albumList = albumsOf(all)
                albumsFor = all
            }
            return albumList
        }

    /**
     * The album open, with its media as they are now, or `null` while the albums or the photos
     * show. An album whose last item went away closes.
     */
    val album: Album?
        get() = albumKey?.let(::albumOf)

    /** The album [key] as the media are now, or `null` when it is gone or empty. */
    fun albumOf(key: String): Album? = albums.firstOrNull { it.key == key }?.takeIf { it.items.isNotEmpty() }

    /** Opens [album]: its media as a grid. An empty one has nothing to show and stays shut. */
    fun openAlbum(album: Album) {
        if (album.items.isEmpty()) return
        selected = emptySet()
        nav.push(GalleryScreen.OpenAlbum(album.key))
    }

    /** The rows of the open album's grid: its media without day headers, as the phone's gallery has them. */
    fun albumRows(columns: Int): List<GridRow> {
        val open = album ?: return emptyList()
        if (albumRowsFor == open && albumRowsColumns == columns) return albumRowList
        val built = ArrayList<GridRow>()
        var start = 0
        val items = open.items
        while (start < items.size) {
            val stop = minOf(start + columns, items.size)
            built += GridRow.Cells(0, start, items.subList(start, stop))
            start = stop
        }
        albumRowsFor = open
        albumRowsColumns = columns
        albumRowList = built
        return built
    }

    /**
     * What a day's header says: "Today", "Yesterday", else the day, short as the phone's
     * gallery has it ("4 Dec", "1 Nov 2025").
     */
    fun dayLabel(day: Long, today: Long = dates.day(dates.now())): String = when (today - day) {
        0L -> "Today"
        1L -> "Yesterday"
        else -> dates.shortDate(day)
    }

    /** A video's length as its cell shows it: "0:07", "12:40", "1:02:03". */
    fun durationOf(millis: Long): String {
        val seconds = (millis + 500) / 1000
        val h = seconds / 3600
        val m = seconds / 60 % 60
        val s = seconds % 60
        val ss = if (s < 10) "0$s" else "$s"
        return if (h > 0) "$h:${if (m < 10) "0$m" else "$m"}:$ss" else "$m:$ss"
    }

    /** Opens [item] full screen. */
    fun open(item: MediaItem) {
        opened++
        viewing = item
    }

    /** Back from the editor to the photo, or from the photo to the grid. */
    fun back(): Boolean {
        when {
            // A copy half written is worse than waiting a moment.
            editor?.saving == true -> {}
            editor != null -> closeEditor()
            detailsOpen -> detailsOpen = false
            // Opened by another app: back goes back there.
            external && viewing != null -> return false
            viewing != null -> viewing = null
            selecting -> selected = emptySet()
            nav.pop() -> selected = emptySet()
            else -> return false
        }
        return true
    }

    /**
     * What the viewer steps through: the open album's media, or all of them. The album stays
     * open behind the viewer, so swiping does not leave it.
     */
    val shown: List<MediaItem>
        get() {
            val v = viewing
            return when {
                v != null && v.outside -> listOf(v)
                trashOpen -> trashed
                else -> album?.items ?: media
            }
        }

    /** The position of the photo shown among [shown], or −1. */
    val viewingIndex: Int get() = viewing?.let { v -> shown.indexOfFirst { it.id == v.id } } ?: -1

    /** Shows the next (older) photo, if there is one. */
    fun next() = step(1)

    /** Shows the previous (newer) photo, if there is one. */
    fun previous() = step(-1)

    private fun step(by: Int) {
        if (editor != null) return
        val i = viewingIndex
        if (i < 0) return
        shown.getOrNull(i + by)?.let { viewing = it }
    }

    /** Whether the photo shown can be edited: a picture, on a source that can save copies. */
    val canEdit: Boolean get() = source.canEdit && viewing?.let { !it.video && !it.outside } == true && !trashOpen

    // ---------------------------------------------------------------------------------------
    // G5: share, favourites, trash.

    /** Whether the photo shown can be shared, made a favourite and deleted. */
    val canChange: Boolean get() = source.canChange && viewing?.outside != true

    /** Offers the photo shown to other apps. */
    fun share() {
        val item = viewing ?: return
        launch { source.share(listOf(item)) }
    }

    /** Makes the photo shown a favourite, or no longer one. */
    fun toggleFavorite() {
        val item = viewing ?: return
        if (trashOpen) return
        launch { if (source.favorite(listOf(item), !item.favorite)) read() }
    }

    /**
     * Moves the photo shown to the trash, once the user confirms where the platform asks; the
     * viewer then shows its neighbour, the next older one, as the phone's gallery does.
     */
    fun trashShown() {
        val item = viewing ?: return
        if (trashOpen) return
        launch { if (source.trash(listOf(item))) read() }
    }

    /**
     * Shows the photo at [uri] that another app handed over (G6). It shows at once on its own;
     * when it is one of the library's photos and the library may be read, it then shows among
     * its neighbours, and the arrows and swipes go to them.
     */
    fun openExternal(uri: String, mime: String) {
        external = true
        opened++
        closeEditor()
        detailsOpen = false
        nav.reset(listOf(GalleryScreen.Library))
        launch {
            val item = source.outside(uri, mime)
            val known = if (item.id >= 0) media.firstOrNull { it.id == item.id } else null
            known?.let(::overItsAlbum)
            viewing = known ?: item
            findWhenRead = if (known == null && item.id >= 0) item.id else null
            if (access.allowed) read()
        }
    }

    /** Opens the trash. */
    fun openTrash() {
        nav.push(GalleryScreen.Trash)
        readTrash()
    }

    // A photo another app handed over lies over its folder's album, as if opened from there:
    // the viewer swipes through the photos beside it in that folder.
    private fun overItsAlbum(item: MediaItem) {
        nav.reset(listOf(GalleryScreen.Library, GalleryScreen.OpenAlbum(Album.folder(item.bucket))))
    }

    /** Takes the trashed photo shown back out of the trash. */
    fun restoreShown() {
        val item = viewing ?: return
        if (!trashOpen) return
        launch {
            if (source.restore(listOf(item))) {
                afterTrashChange(item)
                read()
            }
        }
    }

    /** Deletes the trashed photo shown for good. */
    fun deleteShown() {
        val item = viewing ?: return
        if (!trashOpen) return
        launch { if (source.delete(listOf(item))) afterTrashChange(item) }
    }

    /** Empties the trash, everything in it deleted for good once the user confirms. */
    fun emptyTrash() {
        val all = trashed
        if (all.isEmpty()) return
        launch { if (source.delete(all)) readTrash() }
    }

    /** Offers the photo shown as the wallpaper. */
    fun setAsWallpaper() {
        val item = viewing ?: return
        launch { source.setAsWallpaper(item) }
    }

    /** Offers the photo shown to other apps that open such files. */
    fun openWith() {
        val item = viewing ?: return
        launch { source.openWith(item) }
    }

    /** How many days [item] has left in the trash: "29 days", "1 day", "Today". */
    fun daysLeft(item: MediaItem): String {
        // Rounded up, as the phone's gallery counts: just trashed is "30 days".
        val days = ((item.expires - dates.now() + SampleDates.DAY - 1) / SampleDates.DAY).coerceAtLeast(0)
        return when (days) {
            0L -> "Today"
            1L -> "1 day"
            else -> "$days days"
        }
    }

    /** A size in bytes as the details show it: "2.4 MB", "830 KB". */
    fun sizeOf(bytes: Long): String = when {
        bytes <= 0 -> "Unknown"
        bytes >= 1_000_000 -> "${(bytes / 100_000) / 10.0} MB"
        else -> "${(bytes + 500) / 1000} KB"
    }

    private suspend fun afterTrashChange(item: MediaItem) {
        val index = trashed.indexOfFirst { it.id == item.id }
        trashed = source.trashed()
        if (viewing?.id == item.id) viewing = trashed.getOrNull(index) ?: trashed.lastOrNull()
    }

    private fun readTrash() {
        launch { trashed = source.trashed() }
    }

    /** Opens the editor on the photo shown. */
    fun edit() {
        val item = viewing ?: return
        if (!canEdit || editor != null) return
        editor = PhotoEditor(item, source, work, onSaved = ::saved)
    }

    /** Leaves the editor without saving. */
    fun closeEditor() {
        editor?.release()
        editor = null
    }

    // A copy was saved: leave the editor and show the copy once the media have it.
    private fun saved(id: Long) {
        closeEditor()
        val found = media.firstOrNull { it.id == id }
        if (found != null) viewing = found else showWhenRead = id
        read()
    }

    private fun start() {
        if (watching == null) watching = own(source.observe { read() })
        read()
    }

    // One read at a time; a change that comes during one reads again after it, from its result.
    private fun read() {
        if (reading) {
            readAgain = true
            return
        }
        reading = true
        launch {
            try {
                val found = source.media(snapshot)
                snapshot = found
                // Where the photo shown was among what the viewer steps through, for its
                // neighbour if it is gone now.
                val wasAt = if (trashOpen) -1 else viewingIndex
                if (found.items != media) media = found.items
                showWhenRead?.let { id ->
                    media.firstOrNull { it.id == id }?.let { viewing = it; showWhenRead = null }
                }
                // The photo shown may have changed (a favourite now) or be gone (deleted, here or
                // elsewhere): show it as it is now, or the one that took its place.
                if (selected.isNotEmpty()) {
                    val ids = media.mapTo(HashSet()) { it.id }
                    val kept = selected.filterTo(HashSet()) { it in ids }
                    if (kept.size != selected.size) selected = kept
                }
                findWhenRead?.let { id ->
                    media.firstOrNull { it.id == id }?.let {
                        overItsAlbum(it)
                        viewing = it
                        findWhenRead = null
                    }
                }
                val v = viewing
                if (v != null && !trashOpen && !v.outside) {
                    val now = media.firstOrNull { it.id == v.id }
                    viewing = when {
                        now != null -> now
                        wasAt >= 0 -> shown.getOrNull(wasAt) ?: shown.lastOrNull()
                        else -> null
                    }
                }
                loaded = true
            } finally {
                reading = false
            }
            if (readAgain) {
                readAgain = false
                read()
            }
        }
    }
}
