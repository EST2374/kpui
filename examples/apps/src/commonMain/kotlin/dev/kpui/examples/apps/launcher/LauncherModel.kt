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
 * What the launcher saves: for now the dock, later its pages, folders and settings
 * (LAUNCHER-ROADMAP.md). Written as lines of a key and its values, separated by spaces, under a
 * version line; ids never contain spaces (Android's component names cannot). Unknown keys are
 * skipped, so an older launcher reads a newer layout as far as it understands it.
 */
data class LauncherLayout(val dock: List<String>) {
    /** The layout as the text [parse] reads. */
    fun write(): String = buildString {
        append(HEADER).append(' ').append(VERSION).append('\n')
        append("dock")
        for (id in dock) append(' ').append(id)
        append('\n')
    }

    companion object {
        private const val HEADER = "kpui-launcher"
        private const val VERSION = 1

        /** The layout in [text], or `null` if it is not one this launcher wrote. */
        fun parse(text: String?): LauncherLayout? {
            val lines = text?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() } ?: return null
            val header = lines.firstOrNull()?.split(' ') ?: return null
            if (header.size != 2 || header[0] != HEADER || header[1].toIntOrNull() == null) return null
            var dock: List<String>? = null
            for (line in lines.drop(1)) {
                val parts = line.split(' ').filter { it.isNotEmpty() }
                if (parts.firstOrNull() == "dock") dock = parts.drop(1)
            }
            return LauncherLayout(dock ?: return null)
        }
    }
}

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
 * The launcher's state: the apps, the ones in the dock, the app drawer and its search, and the
 * menu that a long press opens on an app. The dock comes from [store] when it holds a layout,
 * otherwise from [dock], and every change to it is saved there.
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
        get() = dockIds.mapNotNull { id -> apps.firstOrNull { it.id == id } }

    /** The drawer's apps: all, or those whose label contains [query]. */
    val visibleApps: List<LauncherApp>
        get() {
            val q = query.trim()
            return if (q.isEmpty()) apps else apps.filter { it.label.contains(q, ignoreCase = true) }
        }

    fun isInDock(app: LauncherApp): Boolean = app.id in dockIds

    /** Whether the dock has room for another app. */
    val dockIsFull: Boolean get() = dockIds.size >= DOCK_SIZE

    /** Asks the catalog again, after apps were installed or removed. */
    fun refresh() {
        apps = sorted(catalog.apps())
        val installed = dockIds.filter { id -> apps.any { it.id == id } }
        if (installed != dockIds) changeDock(installed)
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

    /** What the home button does when the launcher is already in front: back to the home screen. */
    fun goHome() = closeDrawer()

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
     * Puts [app] at the end of the dock, or takes it out. A full dock takes no more: the menu
     * offers no "Add to dock" there, instead of pushing another app out unasked.
     */
    fun toggleDock(app: LauncherApp) {
        when {
            app.id in dockIds -> changeDock(dockIds - app.id)
            !dockIsFull -> changeDock(dockIds + app.id)
        }
    }

    private fun changeDock(ids: List<String>) {
        dockIds = ids
        store.save(LauncherLayout(ids).write())
    }

    /** The saved dock if there is one, else [fallback], else the first apps; without uninstalled apps. */
    private fun initialDock(fallback: List<String>): List<String> {
        val ids = LauncherLayout.parse(store.load())?.dock ?: fallback.ifEmpty { apps.take(DOCK_SIZE).map { it.id } }
        return ids.filter { id -> apps.any { it.id == id } }.distinct().take(DOCK_SIZE)
    }

    companion object {
        /** How many apps the dock holds. */
        const val DOCK_SIZE = 5

        /** How many shortcuts an app's menu lists, as Android's own launcher does. */
        const val MAX_SHORTCUTS = 4

        private fun sorted(apps: List<LauncherApp>) = apps.sortedBy { it.label.lowercase() }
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
