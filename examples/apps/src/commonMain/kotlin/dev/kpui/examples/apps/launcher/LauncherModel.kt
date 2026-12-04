package dev.kpui.examples.apps.launcher

import dev.kpui.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/**
 * An app the launcher can start. [id] is what the platform knows it by (a component name on
 * Android); [icon] is its picture, or `null` for a tile drawn from [hue] and the label's
 * initials.
 */
data class LauncherApp(
    val id: String,
    val label: String,
    val hue: Float,
    val icon: Image? = null,
)

/**
 * A shortcut into an app, such as "New message": what Android shows in a launcher's menu on the
 * app. [id] is the app's own name for it.
 */
data class AppShortcut(val id: String, val label: String)

/**
 * Where the apps come from and how they start: the platform's half of the launcher. On Android
 * it asks `LauncherApps`; [SampleCatalog] makes some up for the desktop and the tests.
 */
interface AppCatalog {
    /** The apps that can be started, in any order. */
    fun apps(): List<LauncherApp>

    /** Starts [app]. */
    fun launch(app: LauncherApp)

    /** Shows the system's page about [app] (its storage, permissions, uninstall). */
    fun showDetails(app: LauncherApp) {}

    /** The ids of the apps the dock starts with: the phone's dialer, messages, browser and so on. */
    fun defaultDock(): List<String> = emptyList()

    /**
     * [app]'s shortcuts, the most important first. Empty when the platform has none or does not
     * show them to this launcher (Android only does to the default home app).
     */
    fun shortcuts(app: LauncherApp): List<AppShortcut> = emptyList()

    /** Starts one of [app]'s [shortcuts]. */
    fun startShortcut(app: LauncherApp, shortcut: AppShortcut) {}

    /** Whether the user can uninstall [app]; apps that came with the system cannot be. */
    fun canUninstall(app: LauncherApp): Boolean = false

    /** Asks the system to uninstall [app]; it asks the user first. */
    fun uninstall(app: LauncherApp) {}

    /** Opens the user's clock app at its alarms, as a tap on a launcher's clock does. */
    fun showClock() {}

    /** Opens the user's calendar at today, as a tap on a launcher's date does. */
    fun showCalendar() {}

    /** Opens the system's wallpaper picker, from the home screen's edit mode. */
    fun pickWallpaper() {}

    /**
     * The ids of the apps a new home screen shows on its pages, beside the dock. Android's own
     * launchers start with an empty first page; the desktop's sample fills one.
     */
    fun defaultHome(): List<String> = emptyList()
}

/**
 * Where the launcher keeps its layout between runs, as one text that [LauncherLayout] writes and
 * reads. Android keeps it in `SharedPreferences`, the desktop in `java.util.prefs`;
 * [MemoryStore] keeps it for the tests.
 */
interface LauncherStore {
    /** The text saved last, or `null` if nothing was saved yet. */
    fun load(): String?

    /** Replaces what is saved with [text]. */
    fun save(text: String)
}

/** A [LauncherStore] that keeps the text in memory, for the tests and the desktop preview. */
class MemoryStore(private var text: String? = null) : LauncherStore {
    override fun load(): String? = text

    override fun save(text: String) {
        this.text = text
    }
}

/**
 * What the launcher saves: the dock and the home screen's pages, later folders and settings
 * (LAUNCHER-ROADMAP.md). Written as lines of a key and its values, separated by spaces, under a
 * version line; ids never contain spaces (Android's component names cannot). Each page is a line
 * of its own, an empty one included, with its cells in reading order: an app's id, or `-` for a
 * free cell (free cells at the end are left out). Unknown keys are skipped, so an older launcher
 * reads a newer layout as far as it understands it. [pages] is `null` in a layout from before
 * pages (version 1).
 */
data class LauncherLayout(val dock: List<String>, val pages: List<List<String?>>? = null) {
    /** The layout as the text [parse] reads. */
    fun write(): String = buildString {
        append(HEADER).append(' ').append(VERSION).append('\n')
        append("dock")
        for (id in dock) append(' ').append(id)
        append('\n')
        for (page in pages.orEmpty()) {
            append("page")
            for (i in 0..page.indexOfLast { it != null }) append(' ').append(page[i] ?: FREE)
            append('\n')
        }
    }

    companion object {
        private const val HEADER = "kpui-launcher"
        private const val VERSION = 2
        private const val FREE = "-"

        /** The layout in [text], or `null` if it is not one this launcher wrote. */
        fun parse(text: String?): LauncherLayout? {
            val lines = text?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() } ?: return null
            val header = lines.firstOrNull()?.split(' ') ?: return null
            if (header.size != 2 || header[0] != HEADER || header[1].toIntOrNull() == null) return null
            var dock: List<String>? = null
            val pages = ArrayList<List<String?>>()
            for (line in lines.drop(1)) {
                val parts = line.split(' ').filter { it.isNotEmpty() }
                when (parts.firstOrNull()) {
                    "dock" -> dock = parts.drop(1)
                    "page" -> pages.add(parts.drop(1).map { if (it == FREE) null else it })
                }
            }
            return LauncherLayout(dock ?: return null, pages.ifEmpty { null })
        }
    }
}

/** What a cell of a home page shows. */
sealed interface HomeCell {
    /** An app. */
    data class App(val app: LauncherApp) : HomeCell

    /** The place the dragged app would land on if the finger lifted now. */
    data object Landing : HomeCell

    /** Nothing: the wallpaper. */
    data object Free : HomeCell
}

/** Where an app that is being dragged was picked up. */
enum class DragSource { Home, Dock, Drawer }

/** A place an app can be dropped on while it is dragged. */
sealed interface DropSlot {
    /**
     * Cell [index] of page [page]. A free cell takes the app; an app already there moves on to
     * the next free cell, and the apps between it and that cell with it.
     */
    data class Page(val page: Int, val index: Int) : DropSlot

    /** Before the dock's app at [index], counted without the dragged app. */
    data class Dock(val index: Int) : DropSlot

    /** Off the home screen and the dock; the app stays in the drawer. */
    data object Remove : DropSlot

    /** Asks the system to uninstall the app. */
    data object Uninstall : DropSlot
}

/**
 * An app that is being dragged: what it is, where it came from, where the finger is ([at], in
 * the window) and where it would land if the finger lifted now ([over]; `null` returns it).
 */
data class AppDrag(
    val app: LauncherApp,
    val source: DragSource,
    val at: Point,
    val over: DropSlot?,
    /** Whether [DropSlot.Uninstall] is offered: the app is not part of the system. */
    val canUninstall: Boolean,
)

/**
 * How light the wallpaper behind the home screen is. It picks the colour of the clock, the labels
 * and the system bars' icons: dark ones on a [Light] wallpaper, light ones on a [Dark] one. When
 * it is [Unknown] (many live wallpapers report no colours), the text is light and a soft shade at
 * the top and the bottom keeps it readable on whatever is there.
 */
enum class WallpaperTone { Dark, Light, Unknown }

/** The clock on the home screen: the time and the date as the platform writes them. */
fun interface LauncherClock {
    /** The time and the date now, e.g. `"09:41"` and `"Wednesday, 2 December"`. */
    fun now(): Pair<String, String>
}

/**
 * The launcher's state: the apps, the dock, the home screen's pages, the app drawer and its
 * search, the menu that a long press opens on an app, the edit mode and an app being dragged.
 * The dock and the pages come from [store] when it holds a layout, otherwise from [dock] and the
 * catalog's [AppCatalog.defaultHome], and every change to them is saved there.
 *
 * An app is in at most one place outside the drawer: on a page or in the dock.
 */
class LauncherModel(
    private val catalog: AppCatalog,
    private val clock: LauncherClock,
    dock: List<String> = catalog.defaultDock(),
    private val store: LauncherStore = MemoryStore(),
) : Entity() {
    /** Every app, by label. */
    var apps by state(sorted(catalog.apps()))
        private set

    /**
     * The ids of the apps in the dock, left to right, at most [DOCK_SIZE]. Apps that were
     * uninstalled leave it when the apps are read again ([refresh]).
     */
    var dockIds by state(initialDock(dock))
        private set

    /**
     * The home screen's pages, each [PAGE_SIZE] cells in reading order that hold an app's id, or
     * `null` where the cell is free; never no page. A page stays until "Remove page" takes it,
     * empty or not.
     */
    var pages by state(initialPages())
        private set

    // The page a drag at the screen's side added past the last one: it goes again if the app
    // lands elsewhere, since nobody asked for it.
    private var draggedOpenPage = -1

    /** The page the home screen shows, from 0. */
    var page by state(0)
        private set

    /**
     * Whether the home screen is in its edit mode (a long press on an empty place): the pages
     * get an outline, apps a button that takes them off, and a press that moves drags an app at
     * once; a bar offers the wallpaper and adding and removing pages.
     */
    var editing by state(false)
        private set

    /** The app being dragged, if one is. */
    var drag by state<AppDrag?>(null)
        private set

    /**
     * How light the wallpaper is. Android sets it from the wallpaper's colours and keeps it
     * current; the desktop's own wallpaper is dark unless a caller sets it.
     */
    var wallpaperTone by state(WallpaperTone.Dark)

    /** Whether the app drawer covers the home screen. */
    var drawerOpen by state(false)
        private set

    /** What is typed into the drawer's search field. */
    var query by state("")

    /** The app whose menu is open, and where. */
    var menu by state<Pair<String, Point>?>(null)
        private set

    /** The shortcuts of the app whose menu is open, at most [MAX_SHORTCUTS], read when it opens. */
    var menuShortcuts by state(emptyList<AppShortcut>())
        private set

    /** Whether the app whose menu is open can be uninstalled, read when it opens. */
    var menuCanUninstall by state(false)
        private set

    var time by state(clock.now().first)
        private set
    var date by state(clock.now().second)
        private set

    private var ticker: Job? = null

    val dock: List<LauncherApp>
        get() = dockIds.mapNotNull { app(it) }

    /** The drawer's apps: all, or those whose label contains [query]. */
    val visibleApps: List<LauncherApp>
        get() {
            val q = query.trim()
            return if (q.isEmpty()) apps else apps.filter { it.label.contains(q, ignoreCase = true) }
        }

    fun isInDock(app: LauncherApp): Boolean = app.id in dockIds

    /** Whether [app] is on one of the home screen's pages. */
    fun isOnHome(app: LauncherApp): Boolean = pages.any { app.id in it }

    /** Whether the dock has room for another app. */
    val dockIsFull: Boolean get() = dockIds.size >= DOCK_SIZE

    /**
     * What the cells of page [index] show, in reading order: without the app being dragged, and
     * with the other apps already moved aside where it would land.
     */
    fun pageCells(index: Int): List<HomeCell> {
        val cells = pages.getOrNull(index) ?: return emptyList()
        val current = drag
        var shown = if (current == null) cells else withoutApp(cells, current.app.id)
        val over = current?.over as? DropSlot.Page
        if (over?.page == index) shown = place(shown, over.index, LANDING) ?: shown
        return shown.map { id ->
            when (id) {
                null -> HomeCell.Free
                LANDING -> HomeCell.Landing
                else -> app(id)?.let { HomeCell.App(it) } ?: HomeCell.Free
            }
        }
    }

    /**
     * What the dock shows, left to right: its apps without the one being dragged, and `null`
     * where that one would land. The dock has no free places between its apps.
     */
    fun dockEntries(): List<LauncherApp?> = entries(dockIds, (drag?.over as? DropSlot.Dock)?.index ?: -1)

    private fun entries(ids: List<String>, gap: Int): List<LauncherApp?> {
        val dragged = drag?.app?.id
        val list = ArrayList<LauncherApp?>(ids.size + 1)
        for (id in ids) if (id != dragged) app(id)?.let { list.add(it) }
        if (gap >= 0) list.add(gap.coerceAtMost(list.size), null)
        return list
    }

    /** Asks the catalog again, after apps were installed or removed. */
    fun refresh() {
        apps = sorted(catalog.apps())
        val installed = dockIds.filter { app(it) != null }
        val installedPages = pages.map { page -> page.map { id -> id?.takeIf { app(it) != null } } }
        if (installed != dockIds || installedPages != pages) changeLayout(installed, installedPages)
    }

    /** Keeps [time] and [date] current, checking every few seconds. Call it once the window exists. */
    fun startClock() {
        if (ticker != null) return
        ticker = launch {
            while (true) {
                tick()
                delay(5_000)
            }
        }
    }

    /** Reads the clock once. */
    fun tick() {
        val (t, d) = clock.now()
        time = t
        date = d
    }

    fun openDrawer() {
        menu = null
        drawerOpen = true
    }

    fun closeDrawer() {
        drawerOpen = false
        query = ""
        menu = null
    }

    /**
     * What the home button does when the launcher is already in front: back to the home screen
     * and its first page, out of the edit mode.
     */
    fun goHome() {
        closeDrawer()
        drag = null
        if (editing) stopEditing()
        page = 0
    }

    fun open(app: LauncherApp) {
        menu = null
        catalog.launch(app)
        // Coming back to the launcher shows the home screen, as launchers do.
        closeDrawer()
    }

    /** Launches the first app the search finds, for Enter in the search field. */
    fun launchFirstMatch() {
        if (query.isNotBlank()) visibleApps.firstOrNull()?.let { open(it) }
    }

    fun openMenu(app: LauncherApp, at: Point) {
        menuShortcuts = catalog.shortcuts(app).take(MAX_SHORTCUTS)
        menuCanUninstall = catalog.canUninstall(app)
        menu = app.id to at
    }

    fun closeMenu() {
        menu = null
    }

    fun startShortcut(app: LauncherApp, shortcut: AppShortcut) {
        menu = null
        catalog.startShortcut(app, shortcut)
        closeDrawer()
    }

    /** A tap on the clock. */
    fun openClock() = catalog.showClock()

    /** A tap on the date. */
    fun openCalendar() = catalog.showCalendar()

    fun uninstall(app: LauncherApp) {
        menu = null
        // The app leaves the list and the dock when the launcher is resumed (refresh).
        catalog.uninstall(app)
    }

    fun showDetails(app: LauncherApp) {
        menu = null
        catalog.showDetails(app)
    }

    /**
     * Puts [app] at the end of the dock, off the pages, or takes it out of the dock. A full dock
     * takes no more: the menu offers no "Add to dock" there, instead of pushing another app out
     * unasked.
     */
    fun toggleDock(app: LauncherApp) {
        when {
            app.id in dockIds -> changeLayout(dockIds - app.id, pages)
            !dockIsFull -> changeLayout(dockIds + app.id, pages.map { withoutApp(it, app.id) })
        }
    }

    /**
     * Puts [app] on the first free cell, from the first page on, or on a new page when every
     * page is full; it leaves the dock. Shows that page.
     */
    fun addToHome(app: LauncherApp) {
        menu = null
        if (isOnHome(app)) return
        val target = pages.indexOfFirst { null in it }
        val newPages = if (target >= 0) {
            pages.mapIndexed { i, cells -> if (i == target) place(cells, cells.indexOf(null), app.id)!! else cells }
        } else {
            pages + listOf(place(emptyPage(), 0, app.id)!!)
        }
        changeLayout(dockIds - app.id, newPages)
        page = if (target >= 0) target else newPages.lastIndex
    }

    /** Takes [app] off the home screen and out of the dock; it stays in the drawer, its cell stays free. */
    fun removeFromHome(app: LauncherApp) {
        menu = null
        changeLayout(dockIds - app.id, pages.map { withoutApp(it, app.id) })
    }

    // -----------------------------------------------------------------------------------------
    // Pages and the edit mode
    // -----------------------------------------------------------------------------------------

    /** Shows page [index], when there is one. */
    fun showPage(index: Int) {
        if (index in pages.indices) page = index
    }

    /** Enters the edit mode, from a long press on an empty place. */
    fun startEditing() {
        menu = null
        editing = true
    }

    /** Leaves the edit mode. */
    fun stopEditing() {
        editing = false
    }

    /** Adds an empty page after the last one and shows it; it stays until it is removed. */
    fun addPage() {
        changeLayout(dockIds, pages + listOf(emptyPage()))
        page = pages.lastIndex
    }

    /** Removes the page shown, with its apps (they stay in the drawer). The last page stays, emptied. */
    fun removePage() {
        val rest = pages.filterIndexed { i, _ -> i != page }.ifEmpty { listOf(emptyPage()) }
        changeLayout(dockIds, rest)
        page = page.coerceAtMost(rest.lastIndex)
    }

    /** Opens the system's wallpaper picker. */
    fun pickWallpaper() = catalog.pickWallpaper()

    // -----------------------------------------------------------------------------------------
    // Dragging
    // -----------------------------------------------------------------------------------------

    /**
     * Lifts [app] from where it is ([source]) with the finger at [at]. It would land where it
     * was until the finger reaches another place. From the drawer, the drawer closes and the
     * app is carried onto the home screen.
     */
    fun startDrag(app: LauncherApp, source: DragSource, at: Point) {
        menu = null
        if (source == DragSource.Drawer) closeDrawer()
        val home = pages.indexOfFirst { app.id in it }
        val origin = when {
            source == DragSource.Dock && app.id in dockIds -> DropSlot.Dock(dockIds.indexOf(app.id))
            source == DragSource.Home && home >= 0 -> {
                page = home
                DropSlot.Page(home, pages[home].indexOf(app.id))
            }
            else -> null
        }
        draggedOpenPage = -1
        drag = AppDrag(app, source, at, origin, catalog.canUninstall(app))
    }

    /** The finger moved to [at] while dragging. */
    fun dragTo(at: Point) {
        drag = drag?.copy(at = at)
    }

    /**
     * The dragged app is over [slot]: it would land there, in a place that has room. A page
     * without a free cell, or a full dock, takes it nowhere.
     */
    fun dragOver(slot: DropSlot) {
        val current = drag ?: return
        drag = current.copy(over = fit(slot, current.app.id))
    }

    /** The dragged app left [slot]: lifted there it would go back. */
    fun dragOut(slot: DropSlot) {
        val current = drag ?: return
        if (current.over != null && current.over == fit(slot, current.app.id)) drag = current.copy(over = null)
    }

    /**
     * Shows the page in [direction] (-1 or 1) while an app is dragged to the screen's edge. Past
     * the last page a new one appears, unless the last holds nothing but the dragged app; it
     * goes again if the app lands elsewhere. The app would land on the page's first free cell.
     */
    fun dragToPage(direction: Int) {
        val current = drag ?: return
        val target = page + direction
        if (target < 0) return
        if (target > pages.lastIndex) {
            if (pages.last().all { it == null || it == current.app.id }) return
            changeLayout(dockIds, pages + listOf(emptyPage()), save = false)
            draggedOpenPage = target
        }
        page = target
        val free = withoutApp(pages[target], current.app.id).indexOf(null)
        drag = current.copy(over = if (free < 0) null else DropSlot.Page(target, free))
    }

    /** Lifts the finger: the app lands where [AppDrag.over] says, or goes back. */
    fun drop() {
        val current = drag ?: return
        drag = null
        val id = current.app.id
        val off = pages.map { withoutApp(it, id) }
        when (val over = current.over) {
            is DropSlot.Page -> {
                val placed = off.getOrNull(over.page)?.let { place(it, over.index, id) }
                if (placed != null) {
                    val newPages = off.mapIndexed { i, cells -> if (i == over.page) placed else cells }
                    changeLayout(dockIds - id, withoutDraggedOpenPage(newPages))
                    page = over.page.coerceAtMost(pages.lastIndex)
                } else {
                    changeLayout(dockIds, withoutDraggedOpenPage(pages))
                }
            }
            is DropSlot.Dock -> {
                val newDock = (dockIds - id).toMutableList().apply { add(over.index.coerceAtMost(size), id) }
                changeLayout(newDock, withoutDraggedOpenPage(off))
            }
            DropSlot.Remove -> if (current.source != DragSource.Drawer) {
                changeLayout(dockIds - id, withoutDraggedOpenPage(off))
            } else {
                changeLayout(dockIds, withoutDraggedOpenPage(pages))
            }
            DropSlot.Uninstall -> {
                changeLayout(dockIds, withoutDraggedOpenPage(pages))
                catalog.uninstall(current.app)
            }
            null -> changeLayout(dockIds, withoutDraggedOpenPage(pages))
        }
    }

    /** Puts the dragged app back where it was, as back does. */
    fun cancelDrag() {
        if (drag == null) return
        drag = null
        changeLayout(dockIds, withoutDraggedOpenPage(pages))
    }

    /** [slot] as the drop would use it: within the place, or `null` where it has no room. */
    private fun fit(slot: DropSlot, id: String): DropSlot? = when (slot) {
        is DropSlot.Page -> {
            val cells = pages.getOrNull(slot.page)
            if (cells == null || cells.none { it == null || it == id }) null
            else DropSlot.Page(slot.page, slot.index.coerceIn(0, PAGE_SIZE - 1))
        }
        is DropSlot.Dock -> {
            val count = dockIds.count { it != id }
            if (count >= DOCK_SIZE) null else DropSlot.Dock(slot.index.coerceIn(0, count))
        }
        DropSlot.Remove, DropSlot.Uninstall -> slot
    }

    /** [pages] without the page a drag added at the side, if nothing landed there. */
    private fun withoutDraggedOpenPage(pages: List<List<String?>>): List<List<String?>> {
        val added = draggedOpenPage
        draggedOpenPage = -1
        if (added !in pages.indices || pages[added].any { it != null }) return pages
        return pages.filterIndexed { i, _ -> i != added }
    }

    private fun changeLayout(dock: List<String>, pages: List<List<String?>>, save: Boolean = true) {
        dockIds = dock
        this.pages = pages
        page = page.coerceIn(0, pages.lastIndex)
        if (save) store.save(LauncherLayout(dock, pages).write())
    }

    private fun app(id: String): LauncherApp? = apps.firstOrNull { it.id == id }

    /** The saved dock if there is one, else [fallback], else the first apps; without uninstalled apps. */
    private fun initialDock(fallback: List<String>): List<String> {
        val ids = LauncherLayout.parse(store.load())?.dock ?: fallback.ifEmpty { apps.take(DOCK_SIZE).map { it.id } }
        return ids.filter { id -> apps.any { it.id == id } }.distinct().take(DOCK_SIZE)
    }

    /**
     * The saved pages if there are some, else the catalog's first page, each [PAGE_SIZE] cells;
     * uninstalled apps, apps in the dock and an app's second place leave their cells free.
     */
    private fun initialPages(): List<List<String?>> {
        val saved = LauncherLayout.parse(store.load())?.pages ?: catalog.defaultHome().chunked(PAGE_SIZE)
        val seen = HashSet<String>(dockIds)
        val pages = saved.map { page ->
            List(PAGE_SIZE) { i -> page.getOrNull(i)?.takeIf { id -> app(id) != null && seen.add(id) } }
        }
        return pages.ifEmpty { listOf(emptyPage()) }
    }

    companion object {
        /** How many apps the dock holds. */
        const val DOCK_SIZE = 5

        /** The columns of a home page's grid. */
        const val COLUMNS = 4

        /** The rows of a home page's grid. */
        const val ROWS = 5

        /** How many apps a home page holds. */
        const val PAGE_SIZE = COLUMNS * ROWS

        /** How many shortcuts an app's menu lists, as Android's own launcher does. */
        const val MAX_SHORTCUTS = 4

        private fun sorted(apps: List<LauncherApp>) = apps.sortedBy { it.label.lowercase() }

        // Stands for the dragged app in pageCells; ids never contain spaces.
        private const val LANDING = " landing"

        private fun emptyPage(): List<String?> = List(PAGE_SIZE) { null }

        private fun withoutApp(cells: List<String?>, id: String) = cells.map { if (it == id) null else it }

        /**
         * [cells] with [id] in cell [at]. An app already there moves on, with the ones after it,
         * up to the next free cell; with none after it, the ones before it move back. `null`
         * when no cell is free.
         */
        private fun place(cells: List<String?>, at: Int, id: String): List<String?>? {
            val result = cells.toMutableList()
            if (result[at] != null) {
                val after = (at + 1 until result.size).firstOrNull { result[it] == null }
                val before = (at - 1 downTo 0).firstOrNull { result[it] == null }
                when {
                    after != null -> for (i in after downTo at + 1) result[i] = result[i - 1]
                    before != null -> for (i in before until at) result[i] = result[i + 1]
                    else -> return null
                }
            }
            result[at] = id
            return result
        }
    }
}

/**
 * Made-up apps for the desktop and the tests, which have no installed apps to show. It records
 * what was launched.
 */
class SampleCatalog : AppCatalog {
    /** The ids of the apps launched so far, oldest first; a shortcut as `app#shortcut`. */
    val launched = ArrayList<String>()

    /** The ids of the apps the user asked to uninstall. */
    val uninstalled = ArrayList<String>()

    override fun apps(): List<LauncherApp> = sampleLabels.mapIndexed { i, label ->
        LauncherApp(id = idOf(label), label = label, hue = (i * 47f) % 360f)
    }

    private fun idOf(label: String) = "sample.${label.lowercase().replace(' ', '.')}"

    override fun launch(app: LauncherApp) {
        launched.add(app.id)
    }

    override fun defaultDock(): List<String> =
        listOf("Phone", "Messages", "Browser", "Camera", "Music").map { idOf(it) }

    override fun shortcuts(app: LauncherApp): List<AppShortcut> =
        sampleShortcuts[app.label].orEmpty().map { AppShortcut(it.lowercase().replace(' ', '-'), it) }

    override fun startShortcut(app: LauncherApp, shortcut: AppShortcut) {
        launched.add("${app.id}#${shortcut.id}")
    }

    // The phone's own apps stay, as on a phone.
    override fun canUninstall(app: LauncherApp): Boolean = app.label !in systemLabels

    override fun uninstall(app: LauncherApp) {
        uninstalled.add(app.id)
    }

    override fun showClock() {
        launched.add("clock")
    }

    override fun showCalendar() {
        launched.add("calendar")
    }

    override fun pickWallpaper() {
        launched.add("wallpaper")
    }

    override fun defaultHome(): List<String> =
        listOf("Mail", "Calendar", "Maps", "Notes", "Weather", "Gallery", "Clock", "Settings").map { idOf(it) }

    private companion object {
        val sampleLabels = listOf(
            "Phone", "Messages", "Camera", "Browser", "Mail", "Calendar", "Clock", "Calculator",
            "Contacts", "Files", "Gallery", "Maps", "Music", "Notes", "Podcasts", "Recorder",
            "Settings", "Store", "Weather", "Wallet", "Translate", "Fitness", "News", "Terminal",
        )
        val systemLabels = setOf("Phone", "Messages", "Camera", "Settings", "Contacts", "Clock", "Files")
        val sampleShortcuts = mapOf(
            "Messages" to listOf("New message", "Mia", "Family"),
            "Camera" to listOf("Take a selfie", "Record a video"),
            "Maps" to listOf("Home", "Work", "Saved places", "Share location", "Offline maps"),
            "Music" to listOf("Shuffle all", "Liked songs"),
        )
    }
}
