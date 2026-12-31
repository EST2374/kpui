package dev.kpui.examples.apps.gallery

import dev.kpui.Entity
import dev.kpui.SettingsStore
import dev.kpui.Subscription
import dev.kpui.examples.apps.AccessModel
import dev.kpui.examples.apps.Dates
import dev.kpui.Nav
import dev.kpui.SavedState
import dev.kpui.StateSaver
import dev.kpui.examples.apps.OpenPlace
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.SampleDates
import dev.kpui.examples.apps.counted
import dev.kpui.examples.apps.reasonOf
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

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

/** The keys of the albums pinned and hidden, one album a line. */
private const val PINNED = "albums.pinned"
private const val HIDDEN = "albums.hidden"

/** The covers the user chose: the photo's id, a space and the album's key, one album a line. */
private const val COVERS = "albums.covers"

/** The key of whether the places go by the names of their towns; they do not unless it says so. */
private const val TOWN_NAMES = "places.towns"

/** How many towns are named between two looks at the places, once every photo is read. */
private const val TOWNS_BATCH = 10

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

    /** The search (G8), over the tabs: the places, and what a query finds. */
    data object Search : GalleryScreen

    /** Choosing among all photos what to put into the user's album [key], over it. */
    data class Pick(val key: String) : GalleryScreen
}

/** How long the line about what just happened to an album shows, in milliseconds. */
private const val NOTICE_MILLIS = 5_000L

/** How many photos are read for their positions at a time, between two looks at the places. */
private const val PLACES_BATCH = 100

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
    /** What the user chose that outlives the app (U2): the grid's columns, the albums' order. */
    private val settings: SettingsStore = SettingsStore.inMemory(),
    /** Where the photos' positions and the towns at them are kept between starts (G8); none in the tests. */
    placesFile: java.io.File? = null,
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
        change { source.share(items) }
    }

    /** Makes the selection favourites, or no longer when all of it were; selecting ends once it is done. */
    fun favoriteSelected() {
        val items = selection
        if (items.isEmpty()) return
        val on = !items.all { it.favorite }
        change {
            if (source.favorite(items, on)) {
                selected = emptySet()
                read()
            }
        }
    }

    /** Moves the selection to the trash, once the user confirms where the platform asks; selecting ends then, and [notice] offers the way back. */
    fun trashSelected() {
        val items = selection
        if (items.isEmpty()) return
        change {
            if (source.trash(items)) {
                selected = emptySet()
                read()
                tellTrashed(items)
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
    // In the editor it has none: the library says "changed" as soon as a copy begins to be written.
    private fun followVideo(item: MediaItem?) {
        if (editor?.film != null) return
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
        editor?.film?.video?.pause()
        val v = video ?: return
        heldAt = if (v.ended) 0 else v.position
        v.release()
        video = null
    }

    /** The app is in front again: the video in front, paused where it was. */
    fun startVideo() {
        val item = viewing ?: return
        if (!item.video || video != null || editor != null) return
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
    val selecting: Boolean get() = selected.isNotEmpty() || picking != null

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

    // A copy just saved, or the photo shown before Android dropped the activity: shown as soon
    // as a read brings it.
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
    private var albumsOwn: List<OwnAlbum>? = null
    private var albumList: List<Album> = emptyList()
    private var albumRowsFor: Album? = null
    private var albumRowsColumns = 0
    private var albumRowList: List<GridRow> = emptyList()

    init {
        observe(access) { if (it.allowed) start() }
        // Heard of also when another gallery of the app changes it (a photo another app opened
        // has its own): turned off means that none of them asks any more.
        own(settings.observe(TOWN_NAMES) { townNamesChanged(it.toBoolean()) })
    }

    /**
     * Looks at what is allowed: when the app starts and each time it comes to the front. The
     * media are read again then (only what changed): the user may have picked more photos.
     */
    fun resume() {
        access.check()
        // A photo another app opened has a gallery of its own, which may have changed them.
        own = store.read()
        if (access.allowed) read()
    }

    /** The grid's rows for [columns] columns: each day's header, then its media in rows. */
    fun rows(columns: Int): List<GridRow> {
        val today = dates.day(dates.now())
        if (rowsFor === media && rowsColumns == columns && rowsToday == today) return rows
        val all = media
        val built = rowsOf(all, columns, today)
        rowsFor = all
        rowsColumns = columns
        rowsToday = today
        rows = built
        return built
    }

    // [items] (newest first) as rows of [columns]: each day's header, then its media.
    private fun rowsOf(items: List<MediaItem>, columns: Int, today: Long): List<GridRow> {
        val built = ArrayList<GridRow>()
        var i = 0
        while (i < items.size) {
            val day = dates.day(items[i].taken)
            var end = i
            while (end < items.size && dates.day(items[end].taken) == day) end++
            built += GridRow.Header(day, dayLabel(day, today))
            var start = i
            while (start < end) {
                val stop = minOf(start + columns, end)
                built += GridRow.Cells(day, start, items.subList(start, stop))
                start = stop
            }
            i = end
        }
        return built
    }

    /** The albums (G4): all media, the favourites, the user's own, then a folder each. */
    val albums: List<Album>
        get() {
            val all = media
            val mine = own
            if (albumsFor !== all || albumsOwn !== mine) {
                albumList = albumsOf(all, mine)
                albumsFor = all
                albumsOwn = mine
            }
            return albumList
        }

    // ---------------------------------------------------------------------------------------
    // The user's own albums (G4): lists of photos, kept in the settings.

    private val store = OwnAlbumStore(settings)
    private var own: List<OwnAlbum> by state(store.read())

    /** The [albums] the user made. */
    val ownAlbums: List<Album> get() = albums.filter { it.own }

    /** What just happened to an own album or went to the trash, for a few seconds: "3 photos added to Trip". */
    var notice: Notice? by state(null)
        private set

    /** A line about what happened, and what takes it [undo] back where that is worth offering. */
    class Notice(val text: String, val undo: (() -> Unit)? = null)

    private var noticing: Job? = null

    private fun tell(text: String, undo: (() -> Unit)? = null) {
        noticing?.cancel()
        notice = Notice(text, undo)
        noticing = launch {
            delay(NOTICE_MILLIS)
            notice = null
        }
    }

    // What the source does with the media, which says why where it cannot.
    private fun change(work: suspend () -> Unit) = launch {
        try {
            work()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            tell(reasonOf(e))
        }
    }

    /** Goes to other media than these. */
    fun open(place: OpenPlace) {
        change { place.open() }
    }

    /** Takes back what [notice] tells of. */
    fun undoNotice() {
        val undo = notice?.undo
        noticing?.cancel()
        notice = null
        undo?.invoke()
    }

    // Changes the own albums as they are in the settings now: the gallery that another app
    // opened a photo with is a second one beside the app's.
    private fun changeOwn(change: (List<OwnAlbum>) -> List<OwnAlbum>) {
        val last = store.read()
        val next = change(last)
        store.write(last, next)
        own = next
    }

    private fun changeOwn(key: String, change: (OwnAlbum) -> OwnAlbum) =
        changeOwn { all -> all.map { if (it.key == key) change(it) else it } }

    /** Why an own album cannot be called [name], in words, or `null` when it can; [but] is the one that is renamed. */
    fun nameProblem(name: String, but: Album? = null): String? {
        val wanted = name.trim()
        val taken = albums.any { it.key != but?.key && it.name.equals(wanted, ignoreCase = true) }
        return if (taken) "There is an album \"$wanted\" already." else null
    }

    /** Makes an album called [name] with [items] in it and returns it, or `null` for a name that cannot be. */
    fun createAlbum(name: String, items: List<MediaItem> = emptyList()): Album? {
        val wanted = name.oneLine().trim()
        if (wanted.isEmpty() || nameProblem(wanted) != null) return null
        var key = ""
        changeOwn { all ->
            val number = 1 + (all.maxOfOrNull { it.key.substringAfter(Album.OWN).toLongOrNull() ?: 0L } ?: 0L)
            key = Album.OWN + number
            all + OwnAlbum(key, wanted, emptyList()).with(items, media)
        }
        if (items.isNotEmpty()) {
            selected = emptySet()
            tell("${countedMedia(items)} added to $wanted")
        }
        return albums.firstOrNull { it.key == key }
    }

    /** Calls the own [album] by another [name]; whether it can be. */
    fun renameAlbum(album: Album, name: String): Boolean {
        val wanted = name.oneLine().trim()
        if (!album.own || wanted.isEmpty() || nameProblem(wanted, album) != null) return false
        changeOwn(album.key) { it.named(wanted) }
        return true
    }

    /** Deletes the own [album]: the list, not the photos in it. */
    fun deleteAlbum(album: Album) {
        if (!album.own) return
        if (albumKey == album.key) {
            nav.pop()
            selected = emptySet()
        }
        changeOwn { all -> all.filter { it.key != album.key } }
        // Its number may be given again, and the next album starts with nothing of this one.
        arrange(album, AlbumOrder(albumOrder.pinned - album.key, albumOrder.hidden - album.key))
        if (album.key in covers) saveCovers(covers - album.key)
    }

    /** Puts [items] into the own [album]; selecting ends. What is in it already stays once. */
    fun addToAlbum(album: Album, items: List<MediaItem>) {
        if (!album.own || items.isEmpty()) return
        val there = albumOf(album.key)?.items.orEmpty().mapTo(HashSet()) { it.id }
        val added = items.filter { it.id !in there }
        selected = emptySet()
        if (added.isEmpty()) {
            tell(if (items.size == 1) "It is in ${album.name} already" else "They are in ${album.name} already")
            return
        }
        changeOwn(album.key) { it.with(added, media) }
        tell("${countedMedia(added)} added to ${album.name}") { changeOwn(album.key) { it.without(added) } }
    }

    /** Takes [items] out of the own album open; they stay among the photos. Selecting ends. */
    fun removeFromAlbum(items: List<MediaItem>) {
        val open = album ?: return
        if (!open.own || items.isEmpty()) return
        val before = own.firstOrNull { it.key == open.key } ?: return
        val wasAt = viewingIndex
        changeOwn(open.key) { it.without(items) }
        selected = emptySet()
        // The viewer goes on to the next older one, as after a delete.
        if (viewing != null) viewing = shown.getOrNull(wasAt) ?: shown.lastOrNull()
        tell("${countedMedia(items)} taken out of ${open.name}") { changeOwn(open.key) { OwnAlbum(it.key, it.name, before.entries) } }
    }

    /** The own album that photos are chosen for, or `null`. */
    val picking: Album? get() = (nav.top as? GalleryScreen.Pick)?.let { albumOf(it.key) }

    /** Opens all photos to choose from for the own [album]. */
    fun pickFor(album: Album) {
        if (!album.own) return
        selected = emptySet()
        nav.push(GalleryScreen.Pick(album.key))
    }

    /** Puts what was chosen into the album it was chosen for, and goes back to it. */
    fun addPicked() {
        val into = picking ?: return
        val items = selection
        if (items.isEmpty()) return
        nav.pop()
        addToAlbum(into, items)
    }

    // What can be chosen for an album: the media that are not in it, for the last album and media.
    private var pickableFor: Album? = null
    private var pickableOf: List<MediaItem>? = null
    private var pickableList: List<MediaItem> = emptyList()
    private var pickRowsFor: List<MediaItem>? = null
    private var pickRowsColumns = 0
    private var pickRowList: List<GridRow> = emptyList()

    private fun pickable(into: Album): List<MediaItem> {
        if (pickableOf !== media || pickableFor != into) {
            val there = into.items.mapTo(HashSet()) { it.id }
            pickableList = media.filter { it.id !in there }
            pickableOf = media
            pickableFor = into
        }
        return pickableList
    }

    /** The rows of what can be chosen for [into], by day. */
    fun pickRows(into: Album, columns: Int): List<GridRow> {
        val items = pickable(into)
        if (pickRowsFor === items && pickRowsColumns == columns) return pickRowList
        pickRowList = rowsOf(items, columns, dates.day(dates.now()))
        pickRowsFor = items
        pickRowsColumns = columns
        return pickRowList
    }

    /** Which albums the user pinned to the top and which are hidden (G4). */
    var albumOrder: AlbumOrder by state(AlbumOrder(settings.lines(PINNED), settings.lines(HIDDEN).toSet()))
        private set

    /** The [albums] that show, the pinned ones first. */
    val shownAlbums: List<Album> get() = albumOrder.shown(albums)

    /** The [albums] the user hid. */
    val hiddenAlbums: List<Album> get() = albumOrder.hidden(albums)

    /** Whether the hidden albums are listed under the others. */
    var showsHidden: Boolean by state(false)
        private set

    /** Lists the hidden albums under the others, or puts them away again. */
    fun toggleHidden() {
        showsHidden = !showsHidden
    }

    /** Pins [album] to the top, or not. */
    fun pinAlbum(album: Album, on: Boolean) = arrange(album, albumOrder.pin(album.key, on))

    /** Hides [album]'s card, or shows it again. */
    fun hideAlbum(album: Album, on: Boolean) = arrange(album, albumOrder.hide(album.key, on))

    private fun arrange(album: Album, order: AlbumOrder) {
        if (!album.arrangeable) return
        albumOrder = order
        settings[PINNED] = order.pinned.joinToString("\n")
        settings[HIDDEN] = order.hidden.joinToString("\n")
        // Nothing hidden any more: the next one hidden starts put away again.
        if (hiddenAlbums.isEmpty()) showsHidden = false
    }

    // The covers the user chose: the id of the photo by the key of its album.
    private var covers: Map<String, Long> by state(
        settings.lines(COVERS).mapNotNull { line ->
            line.substringBefore(' ').toLongOrNull()?.let { line.substringAfter(' ') to it }
        }.toMap(),
    )

    /** What [album]'s card shows: the photo the user chose, while the album has it, or the newest. */
    fun coverOf(album: Album): MediaItem? {
        val chosen = covers[album.key] ?: return album.cover
        return album.items.firstOrNull { it.id == chosen } ?: album.cover
    }

    /** Whether the user chose what the viewer shows as the cover of the album open. */
    val isChosenCover: Boolean get() = album?.let { covers[it.key] } == viewing?.id && viewing != null

    /** Makes what the viewer shows the cover of the album open, or with `false` leaves that to the newest again. */
    fun chooseCover(on: Boolean) {
        val open = album ?: return
        val item = viewing ?: return
        saveCovers(if (on) covers + (open.key to item.id) else covers - open.key)
    }

    private fun saveCovers(next: Map<String, Long>) {
        covers = next
        settings[COVERS] = covers.entries.joinToString("\n") { (key, id) -> "$id $key" }
    }

    private fun SettingsStore.lines(key: String): List<String> = this[key].orEmpty().split('\n').filter { it.isNotEmpty() }

    /**
     * The album open, with its media as they are now, or `null` while the albums or the photos
     * show. An album whose last item went away closes, unless it is one of the user's own.
     */
    val album: Album?
        get() = albumKey?.let(::albumOf)

    /** The album [key] as the media are now, or `null` when it is gone or empty; an own one may be empty. */
    fun albumOf(key: String): Album? =
        (if (key.startsWith("place:")) places else albums).firstOrNull { it.key == key }?.takeIf { it.own || it.items.isNotEmpty() }

    // Whether the album open has lost its last item.
    private val albumEmptied: Boolean get() = albumKey?.let { albumOf(it) == null } == true

    // Leaves the album open when its last item went away (moved to the trash, deleted in another
    // app, no longer a favourite): back to where it was opened from, the albums or the search.
    // Left open, its screen would be empty, without even a way back on it.
    private fun closeEmptiedAlbum() {
        if (!albumEmptied) return
        nav.pop()
        selected = emptySet()
    }

    /** Opens [album]: its media as a grid. An empty one has nothing to show and stays shut, but an own one can be filled. */
    fun openAlbum(album: Album) {
        if (album.items.isEmpty() && !album.own) return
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

    /**
     * What a screen reader says of [item]'s cell, which shows only the picture: what it is, the
     * day it was taken, and what the cell's small signs tell: "Video, 2:07, 24 Dec, favourite".
     * In the trash it says when the item goes for good.
     */
    fun spoken(item: MediaItem): String = buildString {
        append(if (item.video) "Video" else "Photo")
        if (item.video && item.durationMillis > 0) append(", ").append(durationOf(item.durationMillis))
        append(", ").append(dayLabel(dates.day(item.taken)))
        if (item.expires > 0) {
            val left = daysLeft(item)
            append(if (left == "Today") ", deleted today" else ", deleted in $left")
        } else if (item.favorite) {
            append(", favourite")
        }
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
            // Choosing for an album ends with its screen, whatever is chosen.
            picking != null -> {
                nav.pop()
                selected = emptySet()
            }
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
                picking != null -> pickable(picking!!)
                else -> album?.items ?: if (searchOpen) found else media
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

    /** Whether the photo or video shown can be edited: on a source that can save copies of it. */
    val canEdit: Boolean
        get() = viewing?.let { (if (it.video) source.canEditVideos else source.canEdit) && !it.outside } == true && !trashOpen

    // ---------------------------------------------------------------------------------------
    // G5: share, favourites, trash.

    /** Whether the photo shown can be shared, made a favourite and deleted. */
    val canChange: Boolean get() = source.canChange && viewing?.outside != true

    /** Offers the photo shown to other apps. */
    fun share() {
        val item = viewing ?: return
        change { source.share(listOf(item)) }
    }

    /** Makes the photo shown a favourite, or no longer one. */
    fun toggleFavorite() {
        val item = viewing ?: return
        if (trashOpen) return
        change { if (source.favorite(listOf(item), !item.favorite)) read() }
    }

    /**
     * Moves the photo shown to the trash, once the user confirms where the platform asks; the
     * viewer then shows its neighbour, the next older one, as the phone's gallery does. [notice]
     * offers the way back.
     */
    fun trashShown() {
        val item = viewing ?: return
        if (trashOpen) return
        change {
            if (source.trash(listOf(item))) {
                read()
                tellTrashed(listOf(item), shown = item)
            }
        }
    }

    // What went to the trash comes back by the notice's Undo. The viewer, where it is still open,
    // shows [shown] again then, the photo it was on.
    private fun tellTrashed(items: List<MediaItem>, shown: MediaItem? = null) =
        tell("${countedMedia(items)} moved to trash") {
            change {
                if (source.restore(items)) {
                    if (shown != null && viewing != null && !trashOpen) showWhenRead = shown.id
                    if (trashOpen) trashed = source.trashed()
                    read()
                }
            }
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

    /**
     * Keeps the screens, the tab and the photo shown full screen across Android dropping the
     * activity (`KpuiView.keepState`). The photo comes back once the library is read again; a
     * photo of another app, or one in the trash, does not.
     */
    fun stateSaver(): StateSaver {
        val screens = nav.saver(
            encode = { screen ->
                when (screen) {
                    GalleryScreen.Library -> "library"
                    is GalleryScreen.OpenAlbum -> "album:${screen.key}"
                    GalleryScreen.Trash -> "trash"
                    GalleryScreen.Search -> "search"
                    is GalleryScreen.Pick -> "pick:${screen.key}"
                }
            },
            decode = { text ->
                when {
                    text == "library" -> GalleryScreen.Library
                    text.startsWith("album:") -> GalleryScreen.OpenAlbum(text.substringAfter(':'))
                    text.startsWith("pick:") -> text.substringAfter(':').takeIf { key -> own.any { it.key == key } }?.let(GalleryScreen::Pick)
                    text == "trash" -> GalleryScreen.Trash
                    text == "search" -> GalleryScreen.Search
                    else -> null
                }
            },
            restore = { restored ->
                nav.reset(restored)
                if (nav.top == GalleryScreen.Trash) readTrash()
            },
        )
        return object : StateSaver {
            override fun save(into: SavedState) {
                into.putString(SAVED_TAB, tab.name)
                val shown = viewing
                if (shown != null && !shown.outside && shown.id >= 0 && !trashOpen && !external) into.putLong(SAVED_VIEWING, shown.id)
                val stack = SavedState()
                screens.save(stack)
                into.putState(SAVED_SCREENS, stack)
            }

            override fun restore(from: SavedState) {
                from.getString(SAVED_TAB)?.let { name -> GalleryTab.entries.firstOrNull { it.name == name }?.let { tab = it } }
                from.getState(SAVED_SCREENS)?.let(screens::restore)
                from.getLong(SAVED_VIEWING)?.let { id ->
                    val found = media.firstOrNull { it.id == id }
                    if (found != null) open(found) else showWhenRead = id
                }
            }
        }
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
        change {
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
        change { if (source.delete(listOf(item))) afterTrashChange(item) }
    }

    /** Empties the trash, everything in it deleted for good once the user confirms. */
    fun emptyTrash() {
        val all = trashed
        if (all.isEmpty()) return
        change { if (source.delete(all)) readTrash() }
    }

    /** Offers the photo shown as the wallpaper. */
    fun setAsWallpaper() {
        val item = viewing ?: return
        launch { source.setAsWallpaper(item) }
    }

    /** Offers the photo shown to other apps that open such files. */
    fun openWith() {
        val item = viewing ?: return
        change { source.openWith(item) }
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

    /** A size in bytes as the details show it: "1.2 GB" (a long video), "2.4 MB", "830 KB". */
    fun sizeOf(bytes: Long): String = when {
        bytes <= 0 -> "Unknown"
        bytes >= 1_000_000_000 -> "${(bytes / 100_000_000) / 10.0} GB"
        // From where the kilobytes would round to "1000 KB".
        bytes >= 999_500 -> "${(bytes / 100_000).coerceAtLeast(10) / 10.0} MB"
        else -> "${(bytes + 500) / 1000} KB"
    }

    private suspend fun afterTrashChange(item: MediaItem) {
        val index = trashed.indexOfFirst { it.id == item.id }
        trashed = source.trashed()
        if (viewing?.id == item.id) viewing = trashed.getOrNull(index) ?: trashed.lastOrNull()
    }

    private fun readTrash() {
        change { trashed = source.trashed() }
    }

    // ---------------------------------------------------------------------------------------
    // G8: search and places.

    /** Whether the search shows (and not an album or a place opened from it). */
    val searchOpen: Boolean get() = nav.top == GalleryScreen.Search

    /** What the search looks for; empty shows the places. */
    var query: String by state("")

    /**
     * The places the photos were taken at, each an [Album] of the photos there, the place with
     * the most first. Filled while [placesState] is [PlacesState.Reading].
     */
    var places: List<Album> by state(emptyList())
        private set

    /** How far finding the places has got. */
    var placesState: PlacesState by state(PlacesState.Idle)
        private set

    /** How many photos were read for their positions in this round, of [placesTotal]. */
    var placesRead: Int by state(0)
        private set

    /** How many photos this round reads for their positions: those not read on an earlier start. */
    var placesTotal: Int by state(0)
        private set

    private val placeIndex = PlaceIndex(placesFile)
    private val search = MediaSearch(dates)
    private var indexing = false
    private var indexAgain = false

    // The place of each photo by id, for the search; built with [places].
    private var placeById: Map<Long, String> = emptyMap()

    /**
     * Whether the places go by the names of their towns ("Vienna") instead of their coordinates.
     * Off until the user turns it on with [showTownNames]: the names come from the platform's
     * geocoder, which on most phones is Google's and learns the places. Until then nothing
     * about where the photos were taken leaves the app.
     */
    var townNames: Boolean by state(settings.boolean(TOWN_NAMES) == true)
        private set

    /** Whether the platform can name towns, so that [townNames] is worth offering. */
    val canNameTowns: Boolean get() = source.canNameTowns

    /**
     * Turns [townNames] on or off, for later starts too. On asks for the towns of the places
     * found so far; off asks for no more, and shows the coordinates also where a town is known.
     */
    fun showTownNames(on: Boolean) {
        settings[TOWN_NAMES] = on
    }

    private fun townNamesChanged(on: Boolean) {
        if (on == townNames) return
        townNames = on
        // Nothing is looked for before the search opened, which then does as the setting says.
        if (placesState == PlacesState.Idle || placesState == PlacesState.NotAllowed) return
        showPlaces()
        if (on) findPlaces()
    }

    /** The town [item] was taken at, once it is found and while [townNames] is on; else `null`. */
    fun townOf(item: MediaItem): String? =
        if (!townNames) null
        else places.firstOrNull { place -> place.items.any { it.id == item.id } }?.name
            ?.takeIf { name -> placeIndex.positionOf(item)?.let { PlaceIndex.coarse(it) } != name }

    /** Opens the search, empty, and starts finding the places of the photos. */
    fun openSearch() {
        query = ""
        selected = emptySet()
        nav.push(GalleryScreen.Search)
        if (placesState == PlacesState.NotAllowed) placesState = PlacesState.Idle
        findPlaces()
    }

    // What the search knows besides the media: the places and the own albums, one object while
    // both stay the same.
    private class Known(val places: List<Album>, val own: List<OwnAlbum>, val names: Map<Long, String>)

    private var knownLast: Known? = null

    // The words of the place and of the own albums each photo is in.
    private fun known(): Known {
        knownLast?.let { if (it.places === places && it.own === own) return it }
        val names = HashMap(placeById)
        for (album in ownAlbums) for (item in album.items) names[item.id] = names[item.id]?.let { "$it ${album.name}" } ?: album.name
        return Known(places, own, names).also { knownLast = it }
    }

    // The search's results for the last media, what was known of them, and query.
    private var foundFor: Triple<List<MediaItem>, Known, String>? = null
    private var foundList: List<MediaItem> = emptyList()

    /** The media [query] finds, newest first; none for an empty query. */
    val found: List<MediaItem>
        get() {
            val key = Triple(media, known(), query)
            val last = foundFor
            if (last == null || last.first !== key.first || last.second !== key.second || last.third != key.third) {
                foundList = search.find(media, query, key.second) { key.second.names[it.id] }
                foundFor = key
            }
            return foundList
        }

    /** The albums and places whose names [query] names: "whats" finds WhatsApp Images. */
    val foundAlbums: List<Album>
        get() {
            if (search.tokens(query).isEmpty()) return emptyList()
            return (albums + places).filter { it.items.isNotEmpty() && search.names(it.name, query) }
        }

    // The search's grid rows for the last results and columns.
    private var foundRowsFor: List<MediaItem>? = null
    private var foundRowsColumns = 0
    private var foundRowList: List<GridRow> = emptyList()

    /** The rows of the search's results: each day's header, then its media. */
    fun foundRows(columns: Int): List<GridRow> {
        val items = found
        if (foundRowsFor === items && foundRowsColumns == columns) return foundRowList
        foundRowList = rowsOf(items, columns, dates.day(dates.now()))
        foundRowsFor = items
        foundRowsColumns = columns
        return foundRowList
    }

    /**
     * Reads where the photos not read before were taken, a batch at a time, and names the towns
     * there if the user wants that ([townNames]); [places] grows after each batch. What was read
     * is kept (see [PlaceIndex]), so a later start reads only the new photos. A call while it
     * reads reads again afterwards.
     */
    fun findPlaces() {
        if (indexing) {
            indexAgain = true
            return
        }
        if (!access.allowed) return
        indexing = true
        launch {
            try {
                if (!source.mayLocate()) {
                    placesState = PlacesState.NotAllowed
                    return@launch
                }
                withContext(work) { placeIndex.load() }
                showPlaces()
                val todo = media.filter { !it.video && !placeIndex.known(it) }
                placesRead = 0
                placesTotal = todo.size
                if (todo.isNotEmpty()) placesState = PlacesState.Reading
                val asked = HashSet<Long>()
                for (batch in todo.chunked(PLACES_BATCH)) {
                    val found = source.positions(batch)
                    for (i in batch.indices) placeIndex.record(batch[i], found.getOrNull(i))
                    nameTowns(found, asked)
                    withContext(work) { placeIndex.flush() }
                    placesRead += batch.size
                    showPlaces()
                }
                // Cells without a name yet get another try: the geocoder had no answer before (no
                // network then), or the names were off. All of them may be new, so they show as they come.
                nameTowns(media.mapNotNull { if (it.video) null else placeIndex.positionOf(it) }, asked) {
                    withContext(work) { placeIndex.flush() }
                    showPlaces()
                }
                val all = media
                withContext(work) { placeIndex.compact(all) }
                placesState = PlacesState.Done
                showPlaces()
            } finally {
                indexing = false
            }
            if (indexAgain) {
                indexAgain = false
                findPlaces()
            }
        }
    }

    // Asks the geocoder once per cell for the town at one of its positions, while the user wants
    // the names: turned off in the middle, the next cell is not asked for any more. [batch] runs
    // after every few names.
    private suspend fun nameTowns(positions: List<Position?>, asked: HashSet<Long>, batch: suspend () -> Unit = {}) {
        var named = 0
        for (p in positions) {
            if (!townNames) return
            if (p == null) continue
            val cell = PlaceIndex.cellOf(p)
            if (placeIndex.townOf(cell) != null || !asked.add(cell)) continue
            val town = source.townAt(p) ?: continue
            placeIndex.recordTown(cell, town)
            if (++named % TOWNS_BATCH == 0) batch()
        }
    }

    private fun showPlaces() {
        val next = placeIndex.places(media, townNames)
        if (next == places) return
        val byId = HashMap<Long, String>()
        for (place in next) for (item in place.items) byId[item.id] = place.name
        val open = album
        placeById = byId
        places = next
        // The place open got its town's name meanwhile: it stays open under that.
        if (open != null && open.key.startsWith("place:") && albumEmptied) {
            open.items.firstNotNullOfOrNull { byId[it.id] }?.let { nav.replace(GalleryScreen.OpenAlbum(Album.place(it))) }
        }
        // A place follows the media a moment after them: only now is it known to be gone.
        closeEmptiedAlbum()
    }

    /** Opens the editor on the photo shown. */
    fun edit() {
        val item = viewing ?: return
        if (!canEdit || editor != null) return
        // A phone has few decoders: the editor's player takes the viewer's place.
        if (item.video) stopVideo()
        editor = PhotoEditor(item, source, work, onSaved = ::saved)
    }

    /** Leaves the editor without saving. */
    fun closeEditor() {
        editor?.release()
        editor = null
        startVideo()
    }

    // A copy was saved, or the photo itself: leave the editor and show it once the media have it.
    private fun saved(id: Long) {
        if (id == editor?.item?.id && editor?.edit?.isNone == false) tell("Saved. \"Edit\" can bring the original back.")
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
                        // The album's last photo: it has no neighbour, and one of all the
                        // photos is not what the viewer was stepping through.
                        albumEmptied -> null
                        wasAt >= 0 -> shown.getOrNull(wasAt) ?: shown.lastOrNull()
                        else -> null
                    }
                }
                closeEmptiedAlbum()
                loaded = true
                // New photos have places too, once the places are looked for.
                if (placesState == PlacesState.Reading || placesState == PlacesState.Done) findPlaces()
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

/** How many [items] are, and what: "1 photo", "3 videos", "5 items" for both. */
internal fun countedMedia(items: List<MediaItem>): String = when {
    items.all { it.video } -> counted(items.size, "video")
    items.none { it.video } -> counted(items.size, "photo")
    else -> counted(items.size, "item")
}

// Keys of GalleryModel.stateSaver.
private const val SAVED_TAB = "tab"
private const val SAVED_VIEWING = "viewing"
private const val SAVED_SCREENS = "screens"
