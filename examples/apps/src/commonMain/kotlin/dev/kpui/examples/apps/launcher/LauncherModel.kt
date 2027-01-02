package dev.kpui.examples.apps.launcher

import dev.kpui.*
import dev.kpui.examples.apps.Access
import dev.kpui.examples.apps.AccessModel
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.Need
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.contacts.Contact
import dev.kpui.examples.apps.contacts.ContactSource
import dev.kpui.examples.apps.contacts.matches
import dev.kpui.examples.apps.files.FileIcons
import dev.kpui.examples.apps.maps.MapsIcons
import dev.kpui.examples.apps.settings.SettingsIcons
import dev.kpui.examples.apps.weather.WeatherIcons
import kotlin.math.pow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/**
 * An app the launcher can start. [id] is what the platform knows it by (a component name on
 * Android); [icon] is its picture, or `null` for a tile drawn from [hue] and the label's
 * initials, or its [sign] where it has one. [isWork] says that it belongs to the phone's work profile, where the same app can be
 * installed a second time, with accounts and data of its own.
 */
data class LauncherApp(
    val id: String,
    val label: String,
    val hue: Float,
    val icon: Image? = null,
    val isWork: Boolean = false,
    /** A sign for the tile instead of the initials, as an SVG path on a grid of 24; only without an [icon]. */
    val sign: String? = null,
)

/**
 * A shortcut into an app, such as "New message": what Android shows in a launcher's menu on the
 * app. [id] is the app's own name for it, [icon] its picture; without one the app's stands for it.
 */
data class AppShortcut(val id: String, val label: String, val icon: Image? = null)

/**
 * Where the apps come from and how they start: the platform's half of the launcher. On Android
 * it asks `LauncherApps`; [SampleCatalog] makes some up for the desktop and the tests.
 */
interface AppCatalog {
    /** The apps that can be started, in any order. */
    fun apps(): List<LauncherApp>

    /**
     * Whether the app [id], which is not in [apps], is installed all the same and will be back:
     * it is on a memory card that is not in the phone, or not ready yet after a start.
     */
    fun isAbsent(id: String): Boolean = false

    /**
     * Whether the work profile is paused: its apps do not run and say nothing until it is turned
     * on again. `null` where there is no such profile, or none that the launcher may pause.
     */
    fun workPaused(): Boolean? = null

    /** Pauses the work profile or turns it on; the system may ask for the profile's lock first. */
    fun pauseWork(paused: Boolean) {}

    /**
     * From now on the icons of [apps] are cut to [shape]. An icon that comes in one piece, as old
     * apps have them, keeps the form it has. Drawn that way once, a shape costs no frame anything.
     */
    fun shapeIcons(shape: IconShape) {}

    /** The icon packs that are installed, by name; `null` where there is no such thing. */
    fun iconPacks(): List<IconPack>? = null

    /**
     * From now on the icons of [apps] come from the icon pack [id], as far as it has them; `null`
     * for the apps' own, which also stand in for a pack that is no longer there.
     */
    fun useIconPack(id: String?) {}

    /** From now on the apps named in [icons] have these in [apps], before a pack's and before their own. */
    fun useOwnIcons(icons: Map<String, OwnIcon>) {}

    /**
     * The icons that show the time, drawn for this minute, by the ids of their apps. Asked for
     * every minute that the launcher is in sight; an app whose icon is always the same is not in it.
     */
    fun clockIcons(): Map<String, Image> = emptyMap()

    /** What pictures the icon pack [pack] has, to pick one for the app [app] ([IconPackPictures]). */
    suspend fun picturesOf(pack: String, app: String): PackPictures = PackPictures(null, emptyList())

    /** The picture [icon], as [apps] would have it, or `null` if there is none. */
    suspend fun picture(icon: OwnIcon): Image? = null

    /** Whether the user can take a picture of their own for an icon ([keepPicture]). */
    val takesPictures: Boolean get() = false

    /** Keeps the picture in the file [bytes] for an app's icon; `null` if it cannot be read. */
    suspend fun keepPicture(bytes: ByteArray): OwnIcon? = null

    /** Deletes a picture that [keepPicture] kept; no app has it any more. */
    fun forgetPicture(icon: OwnIcon) {}

    /**
     * Starts [app]. [from] is where its icon is in the window, for an animation that opens the
     * app out of it; `null` where there is none.
     */
    fun launch(app: LauncherApp, from: Rect? = null)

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

    /**
     * Opens the clock at its alarms, as a tap on a launcher's clock does: [app], the one the user
     * chose ([AppChoices]), or without it whichever the platform finds.
     */
    fun showClock(app: LauncherApp? = null) {}

    /** Opens the calendar at today, as a tap on a launcher's date does: [app] or, without it, the phone's. */
    fun showCalendar(app: LauncherApp? = null) {}

    /**
     * The installed apps that can do [job], the ones that came with the phone first. They need
     * not be in [apps]: the launcher itself can do [AppJob.Home]. Empty where the platform has
     * no apps to choose from, and then the launcher offers no choice.
     */
    fun appsFor(job: AppJob): List<LauncherApp> = emptyList()

    /** Whether [app] is one of kpui's own. */
    fun isKpui(app: LauncherApp): Boolean = false

    /** The id of the app that the system lets do [job], of those in [appsFor], or `null`. */
    fun systemChoice(job: AppJob): String? = null

    /**
     * Whether the system's question can be asked for [app] to do [job]. Android lets an app ask
     * for itself only, so not for one in another package.
     */
    fun canAskFor(job: AppJob, app: LauncherApp): Boolean = false

    /** Shows the system's own page where the user says which app does [job]. */
    fun openSystemChoice(job: AppJob) {}

    /**
     * Told which [apps] the user chose for what the launcher decides, as ids by [AppJob.name],
     * when it starts and after every change: kpui's other apps open the same ones.
     */
    fun chose(apps: Map<String, String>) {}

    /** Whether [get] leads somewhere: kpui has an app for [job] that this phone could install. */
    fun canGet(job: AppJob): Boolean = false

    /** Shows where kpui's app for [job] can be installed. */
    fun get(job: AppJob) {}

    /** Opens the system's wallpaper picker, from the home screen's edit mode. */
    fun pickWallpaper() {}

    /**
     * The ids of the apps a new home screen shows on its pages, beside the dock. Android's own
     * launchers start with an empty first page; the desktop's sample fills one.
     */
    fun defaultHome(): List<String> = emptyList()

    /**
     * Whether the launcher may read which apps have notifications, for the badges on their
     * icons. Android asks the user to allow it in the system's settings.
     */
    fun hasNotificationAccess(): Boolean = false

    /** Opens the system's page where the user allows the launcher to read notifications. */
    fun requestNotificationAccess() {}

    /** Whether the home button opens this launcher; `true` where there is no such choice. */
    fun isHomeApp(): Boolean = true

    /** Asks the user to make this launcher the one the home button opens. */
    fun requestHomeApp() {}

    /** Pulls down the system's notification shade, as a swipe down on a launcher does. */
    fun showNotifications() {}

    /**
     * Whether the launcher may lock the screen, for a double tap on the home screen. Android
     * lets only an accessibility service do that, which the user turns on in the system's
     * settings.
     */
    fun hasLockAccess(): Boolean = false

    /** Opens the system's page where the user turns on what [lockScreen] needs. */
    fun requestLockAccess() {}

    /** Locks the screen and turns it off, as the power button does; nothing without [hasLockAccess]. */
    fun lockScreen() {}

    /**
     * Whether kpui's own status bar lies over the system's (`statusbar/`), or `null` where the
     * platform cannot put one there. It needs the same accessibility service as [lockScreen].
     */
    fun statusBar(): Boolean? = null

    /** Turns kpui's status bar on or off. */
    fun setStatusBar(on: Boolean) {}

    /** The system's settings pages the drawer's search can find; none where the platform has no such pages. */
    fun settingsPages(): List<SettingsPage> = emptyList()

    /** Opens one of the [settingsPages]. */
    fun openSettings(page: SettingsPage) {}

    /**
     * What the search tells someone who develops on the device about it, as it is now. Asked again
     * every few seconds while the search shows one of them.
     */
    suspend fun deviceValues(): List<DeviceValue> = emptyList()

    /** Searches the web for [query] with [engine], in the user's browser. */
    fun searchWeb(query: String, engine: SearchEngine) {}

    /** Shows [contact] in the user's contacts app. */
    fun showContact(contact: Contact) {}

    /**
     * The shortcuts that apps pinned to the home screen through this launcher (Chrome's "Add to
     * home screen", a contact or a chat put there from its app), as entries whose ids start
     * with [LauncherModel.PIN]. [launch] starts one; [showDetails] shows its app. `null` when
     * the platform does not say (Android tells only the default home app): the pins on the home
     * screen then stay where they are.
     */
    fun pinnedShortcuts(): List<LauncherApp>? = emptyList()

    /** Tells the platform that [pin], one of the [pinnedShortcuts], is no longer on the home screen. */
    fun unpin(pin: LauncherApp) {}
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

    /**
     * Keeps [text] beside the layout under [name] (`v1`, `v7`, `unreadable`), unless a copy under
     * that name is kept already. The launcher calls it before it first writes over a layout of
     * another version or one it cannot read, so that neither an update nor going back to an
     * older build loses what was saved (UPDATES-ROADMAP.md, rules 4 and 5).
     */
    fun keep(name: String, text: String)
}

/** A [LauncherStore] that keeps the text in memory, for the tests and the desktop preview. */
class MemoryStore(private var text: String? = null) : LauncherStore {
    /** The copies [keep] made, by name. */
    val kept = LinkedHashMap<String, String>()

    override fun load(): String? = text

    override fun save(text: String) {
        this.text = text
    }

    override fun keep(name: String, text: String) {
        if (name !in kept) kept[name] = text
    }
}

/**
 * What the launcher saves: the dock, the home screen's pages, its widgets, its folders and the
 * settings. Written as lines of a key and its values, separated by spaces, under a version line;
 * ids never contain spaces (Android's component names cannot). Each page is a line of its own, an
 * empty one included, with its cells in reading order: an app's or a folder's id, or `-` for a
 * free cell (free cells at the end are left out). The widgets are one line of `name:page:row`,
 * with `:rows` after it for one that is not [LauncherModel.WIDGET_ROWS] high, and `:col:cols`
 * after that for one narrower than the page (the cells of a page and what its width is follow
 * from the grid, the setting `grid`: [HomeGrid]),
 * each folder a `folder` line with its id, its name (`n:` and the name with `%` escapes) and its
 * apps, each setting a `set` line with its key and value, and the drawer's own order (when the user
 * arranged it, [LauncherSettings.drawerOrder]) a `drawer` line of ids with a `drawer-folder` line
 * for each folder in it, written as a `folder` is, and `guide due` while the
 * first start's guide is not through. An app that the user gave a name or an icon has a `look` line
 * with its id, `n:` and the name (escaped) and `i:` and the icon, as `pack/picture`; without a
 * pack it is a picture of their own. Unknown keys are skipped, so an
 * older launcher reads a newer layout as far as it understands it. [pages] is `null` in a layout
 * from before pages (version 1), [widgets] in one from before widgets.
 */
data class LauncherLayout(
    val dock: List<String>,
    val pages: List<List<String?>>? = null,
    val widgets: Map<String, WidgetSpot>? = null,
    val settings: Map<String, String> = emptyMap(),
    val folders: List<LauncherFolder> = emptyList(),
    /** How often each app was opened, by id, for the search's order. */
    val launches: Map<String, Int> = emptyMap(),
    /** The drawer's apps and folders in the order the user arranged them; empty while they never did. */
    val drawer: List<String> = emptyList(),
    /** The folders in [drawer]. */
    val drawerFolders: List<LauncherFolder> = emptyList(),
    /** The kids mode: whether it is on, its PIN and its apps. */
    val kids: KidsState = KidsState(),
    /** Whether the guide of the first start ([LauncherGuide]) was begun and not ended yet. */
    val guideDue: Boolean = false,
    /** Which app the user chose for what the launcher decides, by [AppJob.name] ([AppChoices]). */
    val choices: Map<String, String> = emptyMap(),
    /** The user's own app from before kpui's took over, by [AppJob.name]. */
    val before: Map<String, String> = emptyMap(),
    /** The names and icons that the user gave apps, by id. */
    val looks: Map<String, AppLook> = emptyMap(),
    /** The commands that the user kept ([LauncherCommands.saved]). */
    val commands: List<String> = emptyList(),
) {
    /** The grid of the [pages], by the settings: cells in reading order mean nothing without it. */
    val grid: HomeGrid get() = HomeGrid.of(settings[LauncherSettings.GRID])

    /** The layout as the text [parse] reads. */
    fun write(): String = buildString {
        val columns = grid.columns
        append(HEADER).append(' ').append(VERSION).append('\n')
        append("dock")
        for (id in dock) append(' ').append(id)
        append('\n')
        for (page in pages.orEmpty()) {
            append("page")
            for (i in 0..page.indexOfLast { it != null }) append(' ').append(page[i] ?: FREE)
            append('\n')
        }
        if (widgets != null) {
            append("widgets")
            for ((name, spot) in widgets) {
                append(' ').append(name).append(':').append(spot.page).append(':').append(spot.row)
                val wide = spot.spans(columns)
                if (spot.rows != LauncherModel.WIDGET_ROWS || !wide) append(':').append(spot.rows)
                if (!wide) append(':').append(spot.col).append(':').append(spot.cols)
            }
            append('\n')
        }
        for (folder in folders) writeFolder("folder", folder)
        for ((key, value) in settings) append("set ").append(key).append(' ').append(value).append('\n')
        if (launches.isNotEmpty()) {
            append("launches")
            for ((id, count) in launches) append(' ').append(id).append(':').append(count)
            append('\n')
        }
        if (drawer.isNotEmpty()) {
            append("drawer")
            for (id in drawer) append(' ').append(id)
            append('\n')
        }
        for (folder in drawerFolders) writeFolder("drawer-folder", folder)
        for ((id, look) in looks) {
            append("look ").append(id)
            if (look.name != null) append(" n:").append(escape(look.name))
            if (look.icon != null) append(" i:").append(escape("${look.icon.pack.orEmpty()}/${look.icon.picture}"))
            append('\n')
        }
        for (command in commands) append("cmd ").append(escape(command)).append('\n')
        if (kids != KidsState()) {
            append("kids ").append(if (kids.active) "on" else "off").append(' ').append(kids.pin ?: FREE)
            for (id in kids.apps) append(' ').append(id)
            append('\n')
        }
        // Left out once it is over: a layout from before the guide has no such line either, and
        // its user knows the launcher.
        if (guideDue) append("guide due\n")
        for ((job, id) in choices) append("app ").append(job).append(' ').append(id).append('\n')
        for ((job, id) in before) append("app-before ").append(job).append(' ').append(id).append('\n')
    }

    private fun StringBuilder.writeFolder(key: String, folder: LauncherFolder) {
        append(key).append(' ').append(folder.id).append(" n:").append(escape(folder.name))
        for (app in folder.apps) append(' ').append(app)
        append('\n')
    }

    companion object {
        private const val HEADER = "kpui-launcher"

        /**
         * The version of the text [write] makes; [parse] reads this one and every older one. 3
         * has the grid: a launcher that knows only one keeps a copy before it writes over it.
         */
        const val VERSION = 3
        private const val FREE = "-"

        /**
         * The layout [text] without the parents' PIN of the kids mode, for a file that anyone who gets hold
         * of it can read. The apps chosen for it stay; it asks for a new PIN whenever it is turned on.
         */
        fun withoutPin(text: String): String = text.lineSequence().joinToString("\n") { line ->
            val parts = line.trim().split(' ').filter { it.isNotEmpty() }
            if (parts.firstOrNull() == "kids") (listOf("kids", "off", FREE) + parts.drop(3)).joinToString(" ") else line
        }

        // A name may hold spaces and be empty; written escaped behind a prefix, it is one word.
        private fun escape(name: String) = name.replace("%", "%25").replace(" ", "%20").replace("\n", "%0A")

        private fun unescape(word: String) = word.replace("%20", " ").replace("%0A", "\n").replace("%25", "%")

        /** The version on [text]'s first line, or `null` if it is not a layout's. */
        fun versionOf(text: String?): Int? {
            val first = text?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() } ?: return null
            val header = first.split(' ')
            return if (header.size == 2 && header[0] == HEADER) header[1].toIntOrNull() else null
        }

        /** The layout in [text], or `null` if it is not one this launcher wrote. */
        fun parse(text: String?): LauncherLayout? {
            val lines = text?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() } ?: return null
            if (versionOf(text) == null) return null
            // The widgets' line comes before the settings, and how wide a page is stands there.
            val gridLine = "set ${LauncherSettings.GRID} "
            val columns = HomeGrid.of(lines.lastOrNull { it.startsWith(gridLine) }?.removePrefix(gridLine)?.trim()).columns
            var dock: List<String>? = null
            val pages = ArrayList<List<String?>>()
            var widgets: Map<String, WidgetSpot>? = null
            val settings = LinkedHashMap<String, String>()
            val folders = ArrayList<LauncherFolder>()
            val launches = LinkedHashMap<String, Int>()
            var drawer = emptyList<String>()
            val drawerFolders = ArrayList<LauncherFolder>()
            var kids = KidsState()
            var guideDue = false
            val choices = LinkedHashMap<String, String>()
            val before = LinkedHashMap<String, String>()
            val looks = LinkedHashMap<String, AppLook>()
            val commands = ArrayList<String>()
            for (line in lines.drop(1)) {
                val parts = line.split(' ').filter { it.isNotEmpty() }
                when (parts.firstOrNull()) {
                    "dock" -> dock = parts.drop(1)
                    "page" -> pages.add(parts.drop(1).map { if (it == FREE) null else it })
                    "widgets" -> widgets = parts.drop(1).mapNotNull { entry ->
                        val fields = entry.split(':').takeIf { it.size == 3 || it.size == 4 || it.size == 6 } ?: return@mapNotNull null
                        val rows = if (fields.size >= 4) fields[3].toIntOrNull() ?: return@mapNotNull null else LauncherModel.WIDGET_ROWS
                        val col = if (fields.size == 6) fields[4].toIntOrNull() ?: return@mapNotNull null else 0
                        val cols = if (fields.size == 6) fields[5].toIntOrNull() ?: return@mapNotNull null else columns
                        if (cols < 1 || col < 0 || col + cols > columns) return@mapNotNull null
                        WidgetSpot(
                            fields[1].toIntOrNull() ?: return@mapNotNull null,
                            fields[2].toIntOrNull() ?: return@mapNotNull null,
                            rows,
                            col,
                            cols,
                        ).let { fields[0] to it }
                    }.toMap()
                    // Ids hold colons of their own (none of Android's do, but be safe): the count is after the last.
                    "launches" -> for (entry in parts.drop(1)) {
                        val colon = entry.lastIndexOf(':')
                        val count = entry.substring(colon + 1).toIntOrNull()
                        if (colon > 0 && count != null && count > 0) launches[entry.substring(0, colon)] = count
                    }
                    "drawer" -> drawer = parts.drop(1).distinct()
                    "guide" -> guideDue = parts.getOrNull(1) == "due"
                    "app" -> if (parts.size == 3) choices[parts[1]] = parts[2]
                    "app-before" -> if (parts.size == 3) before[parts[1]] = parts[2]
                    "kids" -> if (parts.size >= 3) {
                        val pin = parts[2].takeIf { it != FREE && it.length == KidsMode.PIN_LENGTH && it.all(Char::isDigit) }
                        kids = KidsState(parts[1] == "on", pin, parts.drop(3).distinct())
                    }
                    "cmd" -> if (parts.size == 2) commands.add(unescape(parts[1]))
                    "set" -> if (parts.size == 3) settings[parts[1]] = parts[2]
                    "look" -> if (parts.size >= 3) {
                        val name = parts.drop(2).firstOrNull { it.startsWith("n:") }?.removePrefix("n:")?.let(::unescape)
                        val icon = parts.drop(2).firstOrNull { it.startsWith("i:") }?.removePrefix("i:")?.let(::unescape)
                        val own = icon?.takeIf { '/' in it && !it.endsWith('/') }
                            ?.let { OwnIcon(it.substringBefore('/').ifEmpty { null }, it.substringAfter('/')) }
                        val look = AppLook(name?.takeIf { it.isNotBlank() }, own)
                        if (look != AppLook()) looks[parts[1]] = look
                    }
                    "folder", "drawer-folder" -> if (parts.size >= 3 && parts[2].startsWith("n:")) {
                        val into = if (parts[0] == "folder") folders else drawerFolders
                        into.add(LauncherFolder(parts[1], unescape(parts[2].removePrefix("n:")), parts.drop(3)))
                    }
                }
            }
            return LauncherLayout(
                dock ?: return null, pages.ifEmpty { null }, widgets, settings, folders, launches, drawer, drawerFolders,
                kids, guideDue, choices, before, looks, commands.distinct(),
            )
        }
    }
}

/** What a cell of a home page or of the drawer shows. */
sealed interface HomeCell {
    /** An app. */
    data class App(val app: LauncherApp) : HomeCell

    /** The place the dragged app would land on if the finger lifted now. */
    data object Landing : HomeCell

    /** Nothing: the wallpaper. */
    data object Free : HomeCell

    /** Under the widget [id], which spans [rows] rows of the page's width from this cell's row. */
    data class Widget(val id: String, val rows: Int) : HomeCell

    /** Where the dragged widget would land, [rows] rows from this cell's: free, and outlined. */
    data class WidgetLanding(val rows: Int) : HomeCell

    /** A folder, with [apps] as its icon shows them: without an app that is being dragged out. */
    data class Folder(val folder: LauncherFolder, val apps: List<LauncherApp>) : HomeCell
}

/**
 * A folder on the home screen or in the drawer: its [name] and its [apps], in order. A page's
 * cell holds its [id] as it would an app's; ids of folders start with `folder:`, those of the
 * drawer's with `drawer-folder:`, which no app's does. The two know nothing of each other: an
 * app may be in one of each.
 */
data class LauncherFolder(val id: String, val name: String, val apps: List<String>)

/**
 * Where a widget is: on page [page], from row [row] down, [rows] rows high, and from column
 * [col] over [cols] columns: the page's width unless the widget asks for less (a 2×2 widget may
 * stand left, in the middle or right, with apps beside it).
 */
data class WidgetSpot(
    val page: Int,
    val row: Int,
    val rows: Int = LauncherModel.WIDGET_ROWS,
    val col: Int = 0,
    val cols: Int = LauncherModel.COLUMNS,
) {
    /** Whether the widget covers cell [index] of its page, which is [columns] wide. */
    fun covers(index: Int, columns: Int): Boolean {
        val r = index / columns - row
        val c = index % columns - col
        return r in 0 until rows && c in 0 until cols
    }

    /** Whether it spans the width of a page of [columns]. */
    fun spans(columns: Int): Boolean = col == 0 && cols == columns
}

/**
 * The widget [id] being dragged: where the finger is ([at]) and where it would land ([over]),
 * or whether it is over "Remove" ([removing]). Neither: it goes back.
 */
data class WidgetDrag(val id: String, val at: Point, val over: WidgetSpot?, val removing: Boolean = false)

/** The side of a widget that the user pulls to give it another size. */
enum class WidgetEdge { Left, Top, Right, Bottom }

/**
 * The widget [id] being resized by its [edge]: where it was ([from]) and what it covers now
 * ([to]). It gets no smaller than [leastRows] by [leastCols] cells.
 */
data class WidgetResize(
    val id: String,
    val edge: WidgetEdge,
    val from: WidgetSpot,
    val to: WidgetSpot = from,
    val leastRows: Int = 1,
    val leastCols: Int = 1,
)

/** A page as a widget's landing leaves it: its [cells], and where the widgets it pushed aside go ([moved]). */
class Arrangement(val cells: List<String?>, val moved: Map<String, WidgetSpot>)

/** Where the app drawer's search field is: at the top, or at the bottom, where a thumb reaches it. */
enum class SearchBarPlace { Top, Bottom }

/**
 * How the drawer orders its apps: by name, filling its pages one after the other, or in an order
 * the user arranges by dragging them about its pages, as on the home screen (Samsung's launcher
 * calls it "custom order"). New apps come at the end of that order.
 */
enum class DrawerOrder { Alphabetical, Custom }

/** How the clock widget sets its time and date: from the left edge, or centred. */
enum class ClockAlign { Start, Center }

/** How large the clock widget's time is. */
enum class ClockSize { Normal, Large }

/** How large the launcher draws app icons, against its usual size. */
enum class IconSize(val scale: Float) { Small(0.86f), Normal(1f), Large(1.14f) }

/** How an icon shows that its app has notifications: their number, or only a dot. */
enum class BadgeStyle { Count, Dot }

/**
 * The colour of the status bar's clock and symbols over the home screen. [Auto] goes by the
 * wallpaper, as far as Android tells about it: of a live one it often says nothing, and there
 * only the user sees which of the two can be read.
 */
enum class StatusBarSigns(val label: String) { Auto("Auto"), White("White"), Dark("Dark") }

/**
 * The colour of the clock, the date and the labels on the home screen. [Auto] goes by the
 * wallpaper; the other two are for a wallpaper that says nothing about itself, as Samsung's own
 * live ones do, or says the wrong thing.
 */
enum class HomeText(val label: String) { Auto("Auto"), White("White"), Dark("Dark") }

/**
 * What the user can change in the launcher's settings (from the edit mode). Saved with the
 * layout as `set` lines; a value this launcher does not know keeps the default.
 */
data class LauncherSettings(
    val searchBar: SearchBarPlace = SearchBarPlace.Top,
    val clockAlign: ClockAlign = ClockAlign.Start,
    val clockSize: ClockSize = ClockSize.Normal,
    /** Whether app icons show how many notifications their app has. */
    val badges: Boolean = true,
    /** Whether a double tap on a free place of the home screen locks the screen. */
    val doubleTapLock: Boolean = false,
    /** How the drawer orders its apps. */
    val drawerOrder: DrawerOrder = DrawerOrder.Alphabetical,
    /** Whether the apps and folders of the home pages show their names; the drawer always does. */
    val homeLabels: Boolean = true,
    /** How large app icons are, everywhere. */
    val iconSize: IconSize = IconSize.Normal,
    /** How a badge looks, where [badges] are on. */
    val badgeStyle: BadgeStyle = BadgeStyle.Count,
    /** Where a search of the web goes. */
    val searchEngine: SearchEngine = SearchEngine.Startpage,
    /** The colour of the status bar's clock and symbols over the home screen. */
    val statusBarSigns: StatusBarSigns = StatusBarSigns.Auto,
    /** The colour of the clock, the date and the labels on the home screen. */
    val homeText: HomeText = HomeText.Auto,
    /** How many apps a home page holds. */
    val grid: HomeGrid = HomeGrid.FourByFive,
    /** How app icons are cut. */
    val iconShape: IconShape = IconShape.System,
    /** How many apps the dock takes, one of [DOCK_SIZES]; 0 hides it. */
    val dockSize: Int = LauncherModel.DOCK_SIZE,
    /** The [IconPack.id] of the pack the icons come from, `null` for the apps' own. */
    val iconPack: String? = null,
    /** The ids of the apps that the drawer and its search leave out; the home screen keeps them. */
    val hiddenApps: Set<String> = emptySet(),
    /** Whether a search that starts with `>` is a command ([LauncherCommands]). */
    val commands: Boolean = false,
) {
    /** The settings as the `set` lines of a [LauncherLayout]. */
    fun toMap(): Map<String, String> = linkedMapOf(
        "search" to searchBar.name.lowercase(),
        "clock-align" to clockAlign.name.lowercase(),
        "clock-size" to clockSize.name.lowercase(),
        "badges" to if (badges) "on" else "off",
        "double-tap" to if (doubleTapLock) "lock" else "off",
        "drawer-order" to drawerOrder.name.lowercase(),
        "labels" to if (homeLabels) "on" else "off",
        "icon-size" to iconSize.name.lowercase(),
        "badge-style" to badgeStyle.name.lowercase(),
        "search-engine" to searchEngine.name.lowercase(),
        "status-bar-signs" to statusBarSigns.name.lowercase(),
        "home-text" to homeText.name.lowercase(),
        GRID to grid.key,
        "icon-shape" to iconShape.name.lowercase(),
        "dock-size" to dockSize.toString(),
    ).also {
        if (iconPack != null) it["icon-pack"] = iconPack
        if (commands) it["commands"] = "on"
        if (hiddenApps.isNotEmpty()) it[HIDDEN_APPS] = hiddenApps.joinToString(",")
    }

    companion object {
        /** The key of [grid], which the layout's text needs to be read ([LauncherLayout.grid]). */
        const val GRID = "grid"

        /** The key of [hiddenApps], whose ids the move to the released launcher renames ([movedLayout]). */
        const val HIDDEN_APPS = "hidden-apps"

        /** What the settings offer for [dockSize]. Fewer than five need no choice: the dock spreads what is in it. */
        val DOCK_SIZES: List<Int> = listOf(0, LauncherModel.DOCK_SIZE, 6, LauncherModel.MAX_DOCK_SIZE)

        /** The settings in [map], with the default for every key it lacks or does not know. */
        fun of(map: Map<String, String>): LauncherSettings {
            val default = LauncherSettings()
            return LauncherSettings(
                searchBar = SearchBarPlace.entries.firstOrNull { it.name.lowercase() == map["search"] } ?: default.searchBar,
                clockAlign = ClockAlign.entries.firstOrNull { it.name.lowercase() == map["clock-align"] } ?: default.clockAlign,
                clockSize = ClockSize.entries.firstOrNull { it.name.lowercase() == map["clock-size"] } ?: default.clockSize,
                badges = map["badges"]?.let { it != "off" } ?: default.badges,
                doubleTapLock = map["double-tap"]?.let { it == "lock" } ?: default.doubleTapLock,
                drawerOrder = DrawerOrder.entries.firstOrNull { it.name.lowercase() == map["drawer-order"] } ?: default.drawerOrder,
                homeLabels = map["labels"]?.let { it != "off" } ?: default.homeLabels,
                iconSize = IconSize.entries.firstOrNull { it.name.lowercase() == map["icon-size"] } ?: default.iconSize,
                badgeStyle = BadgeStyle.entries.firstOrNull { it.name.lowercase() == map["badge-style"] } ?: default.badgeStyle,
                searchEngine = SearchEngine.entries.firstOrNull { it.name.lowercase() == map["search-engine"] } ?: default.searchEngine,
                statusBarSigns = StatusBarSigns.entries.firstOrNull { it.name.lowercase() == map["status-bar-signs"] } ?: default.statusBarSigns,
                homeText = HomeText.entries.firstOrNull { it.name.lowercase() == map["home-text"] } ?: default.homeText,
                grid = HomeGrid.of(map[GRID]),
                iconShape = IconShape.entries.firstOrNull { it.name.lowercase() == map["icon-shape"] } ?: default.iconShape,
                dockSize = map["dock-size"]?.toIntOrNull()?.takeIf { it in DOCK_SIZES } ?: default.dockSize,
                iconPack = map["icon-pack"]?.takeIf { it.isNotBlank() },
                hiddenApps = map[HIDDEN_APPS]?.split(',')?.filterTo(LinkedHashSet()) { it.isNotBlank() }.orEmpty(),
                commands = map["commands"] == "on",
            )
        }
    }
}

/** Where an app that is being dragged was picked up. */
enum class DragSource { Home, Dock, Drawer, Folder }

/** A place an app can be dropped on while it is dragged. */
sealed interface DropSlot {
    /**
     * Cell [index] of page [page]. A free cell takes the app; an app already there moves on to
     * the next free cell, and the apps between it and that cell with it.
     */
    data class Page(val page: Int, val index: Int) : DropSlot

    /** Before the dock's app at [index], counted without the dragged app. */
    data class Dock(val index: Int) : DropSlot

    /**
     * Onto the app or the folder in cell [index] of page [page]: two apps become a folder, an
     * app joins a folder.
     */
    data class Folder(val page: Int, val index: Int) : DropSlot

    /**
     * Before the drawer's app at [index] in the order the user arranges ([DrawerOrder.Custom]),
     * counted without the dragged app.
     */
    data class Drawer(val index: Int) : DropSlot

    /** Onto the app or the folder [id] in the drawer, in the user's order: into a folder, as on a page. */
    data class DrawerFolder(val id: String) : DropSlot

    /** Off the home screen and the dock; the app stays in the drawer. A folder of the drawer ends there. */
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
 * and the system bars' icons: dark ones on a [Light] wallpaper, light ones on a [Dark] one.
 *
 * Few pictures are one or the other all over. [Bright] is light for the most part, with places
 * that are not: the text is dark as on a light one, with a light glow around it for those places.
 * [Unknown] is in between, or says nothing (many live wallpapers report no colours): the text is
 * light, with a stronger shadow than a dark wallpaper needs, which keeps it readable on whatever
 * is there.
 */
enum class WallpaperTone {
    Dark, Light, Unknown, Bright;

    /** Whether text and signs on the wallpaper are dark. */
    val darkText: Boolean get() = this == Light || this == Bright

    companion object {
        // White text with a shadow is the look of a home screen, so it stays until the picture
        // is clearly light: on this luminance black has four times white's contrast.
        private const val BRIGHT = 0.45f
        private const val DARK = 0.18f

        // With more of it dark than this, a picture that is light on average is two pictures.
        private const val DARK_SHARE = 0.35f

        /**
         * The tone of a picture of which only the main colour's [luminance] is known (0 black,
         * 1 white), not whether it is that colour all over: never [Light].
         */
        fun ofMainColour(luminance: Float): WallpaperTone = when {
            luminance > BRIGHT -> Bright
            luminance < DARK -> Dark
            else -> Unknown
        }

        /**
         * The tone of a picture from its colours and how much of it each has: [shares] are pairs
         * of a colour as `0xRRGGBB` and its share in any unit, such as the pixels counted. `null`
         * where they say nothing, all shares being 0. Never [Light] either: a share says how much
         * of the picture is dark, not where.
         */
        fun ofShares(shares: List<Pair<Int, Int>>): WallpaperTone? {
            var all = 0.0
            var light = 0.0
            var dark = 0.0
            for ((colour, share) in shares) {
                if (share <= 0) continue
                val luminance = luminanceOf(colour)
                all += share
                light += share * luminance
                if (luminance < DARK) dark += share
            }
            if (all <= 0.0) return null
            val mean = (light / all).toFloat()
            return if (mean > BRIGHT && dark / all > DARK_SHARE) Unknown else ofMainColour(mean)
        }

        /** The luminance of the colour `0xRRGGBB` as WCAG counts it, from 0 (black) to 1 (white). */
        private fun luminanceOf(colour: Int): Double {
            fun part(value: Int): Double {
                val v = value / 255.0
                return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
            }
            return 0.2126 * part(colour shr 16 and 0xFF) + 0.7152 * part(colour shr 8 and 0xFF) + 0.0722 * part(colour and 0xFF)
        }
    }
}

/**
 * What the wallpaper has just behind one of the system's bars, which can differ from the
 * picture as a whole: a white sky over a dark wood. [Uneven] is light in one half and not in
 * the other, or lies between; white signs read there with a shade behind them.
 */
enum class BarGround {
    Dark, Light, Uneven;

    companion object {
        // Black is easier to read than white from a luminance of 0.18 on, by WCAG's contrast.
        private const val DARK = 0.18
        private const val LIGHT = 0.3

        /**
         * From the mean luminance of the strip's two halves. Each counts by itself: dark signs
         * on a dark half cannot be read.
         */
        fun of(first: Double, second: Double): BarGround = when {
            first > LIGHT && second > LIGHT -> Light
            first < DARK && second < DARK -> Dark
            else -> Uneven
        }
    }
}

/** The clock on the home screen: the time and the date as the platform writes them. */
fun interface LauncherClock {
    /** The time and the date now, e.g. `"09:41"` and `"Wednesday, 2 December"`. */
    fun now(): Pair<String, String>
}

/** Whether the drawer is open and whether it is on its way: [LauncherModel.drawerOpen]. */
private class DrawerMotion : Entity() {
    var open by state(false)
    var moving by state(false)

    /** How fast a finger left it, in ways a second, opening being positive; 0 without a finger. */
    var speed by state(0f)
}

/** Which page shows: [LauncherModel.page] and [LauncherModel.drawerPage]. */
private class ShownPage : Entity() {
    var index by state(0)
}

/**
 * The launcher's state: the apps, the dock, the home screen's pages, the app drawer and its
 * search, the menu that a long press opens on an app, the edit mode and an app being dragged.
 * The dock and the pages come from [store] when it holds a layout, otherwise from [dock] and the
 * catalog's [AppCatalog.defaultHome], and every change to them is saved there.
 *
 * An app is in at most one place outside the drawer: on a page, in a folder or in the dock.
 *
 * With [guideNewUsers] a launcher that finds nothing saved, one just installed, shows its
 * [guide].
 */
class LauncherModel(
    private val catalog: AppCatalog,
    private val clock: LauncherClock,
    dock: List<String> = catalog.defaultDock(),
    private val store: LauncherStore = MemoryStore(),
    private val widgetHost: LauncherWidgets = SampleWidgets(),
    private val contactSource: ContactSource? = null,
    asker: PlatformAsker? = null,
    guideNewUsers: Boolean = false,
    commandRunner: CommandRunner? = null,
    private val wallpaperHost: WallpaperHost? = null,
) : Entity() {
    // Reading the contacts needs the user's leave; without a source or an asker, the search
    // has no contacts at all (and no row that asks for them).
    private val contactsAccess = if (contactSource != null && asker != null) AccessModel(Need(listOf(READ_CONTACTS)), asker) else null

    /** The contacts, once read: on the first search the launcher may read them; `null` before. */
    private var contacts by state<List<Contact>?>(null)

    private var contactsWatch: Subscription? = null
    private var readingContacts = false

    // Asked once while the model is made; [refreshPins] asks again.
    private val firstPins = catalog.pinnedShortcuts()

    // First of all: the apps' icons are cut as it says, and the pages are read by its grid.
    /** What the user chose in the settings. */
    var settings by state(LauncherSettings.of(LauncherLayout.parse(store.load())?.settings.orEmpty()))
        private set

    /** The names and icons that the user gave apps, by id. An app that is gone keeps its own for its return. */
    var looks by state(LauncherLayout.parse(store.load())?.looks.orEmpty())
        private set

    init {
        if (settings.iconShape != IconShape.System) catalog.shapeIcons(settings.iconShape)
        if (settings.iconPack != null) catalog.useIconPack(settings.iconPack)
        if (looks.isNotEmpty()) catalog.useOwnIcons(ownIcons())
    }

    /** The commands of the search, `null` where there is no shell to run them. */
    val commands: LauncherCommands? = commandRunner?.let { runner ->
        LauncherCommands(runner, LauncherLayout.parse(store.load())?.commands.orEmpty()) { save() }
    }

    // Without a shell here, what the layout holds stays in it.
    private val otherCommands = if (commands == null) LauncherLayout.parse(store.load())?.commands.orEmpty() else emptyList()

    // What stands in for the apps that are installed and not there ([AppCatalog.isAbsent]), by id;
    // `null` for one that is gone. Asked once for each reading of the apps.
    private val absent = HashMap<String, LauncherApp?>()

    // The apps as the catalog last had them, by their own names.
    private var ownApps: List<LauncherApp> = emptyList()

    /** Every app, by label: the user's for it, or its own. */
    var apps by state(readApps())
        private set

    /** Whether the app [id] is on a memory card that is not there: its place shows it cannot be opened now. */
    fun isAbsent(id: String): Boolean = !isPin(id) && apps.none { it.id == id } && app(id) != null

    private fun ownIcons(): Map<String, OwnIcon> = looks.mapNotNull { (id, look) -> look.icon?.let { id to it } }.toMap()

    private fun readApps(): List<LauncherApp> {
        ownApps = catalog.apps()
        absent.clear()
        return namedApps()
    }

    private fun namedApps(): List<LauncherApp> = ownApps
        .map { app -> looks[app.id]?.name?.let { app.copy(label = it) } ?: app }
        .sortedBy { it.label.lowercase() }

    /**
     * The shortcuts pinned to the home screen ([AppCatalog.pinnedShortcuts]). They are placed as
     * apps are, on a page, in a folder or in the dock, but not in the drawer, and a pin that
     * leaves the home screen is unpinned: it has no other place.
     */
    var pins by state(firstPins.orEmpty())
        private set

    // Whether the catalog said which shortcuts are pinned. While it did not, a pin's id stands
    // for a shortcut that may well be there: the layout keeps it, under a stand-in.
    private var pinsKnown = firstPins != null

    /** The grid of the home pages, as the settings have it. */
    val grid: HomeGrid get() = settings.grid

    /**
     * The ids of the apps in the dock, left to right, at most as many as the settings say. A
     * hidden dock keeps its apps ([dockShown]). Apps that were uninstalled leave it when the apps
     * are read again ([refresh]).
     */
    var dockIds by state(initialDock(dock))
        private set

    /** The home screen's folders, by id; a page's cell holds the id of each. */
    var folders by state(initialFolders())
        private set

    /** The id of the folder that is open over the home screen, if one is. */
    var openFolder by state<String?>(null)
        private set

    /** The folder that closed last, for as long as the view shows it on its way out. */
    var closingFolder by state<LauncherFolder?>(null)
        private set
    private var folderJob: Job? = null

    /**
     * The home screen's pages, each the cells of the [grid] in reading order that hold an app's id, or
     * `null` where the cell is free; never no page. A page stays until "Remove page" takes it,
     * empty or not.
     */
    var pages by state(initialPages())
        private set

    /**
     * The home screen's widgets by id: the clock ([CLOCK]) and those of the [LauncherWidgets].
     * Each spans rows of its page, whose cells there stay free.
     */
    var widgets by state(initialWidgets())
        private set

    /** Where the clock widget is, `null` when the user took it off. */
    val clockSpot: WidgetSpot? get() = widgets[CLOCK]

    /** Whether the picker of widgets is open, over the edit mode. */
    var widgetPickerOpen by state(false)
        private set

    /** The widgets the picker offers, read when it opens. */
    var widgetProviders by state(emptyList<WidgetProvider>())
        private set

    /**
     * The app whose widgets the picker shows, with their previews, or `null` while it lists
     * the apps that have widgets.
     */
    var widgetPickerApp by state<String?>(null)
        private set

    /** How often an app's widgets were opened in the picker; each opening starts at the top. */
    var widgetAppVisits by state(0)
        private set

    /** What the widgets of [widgetPickerApp] look like, by provider id; read when it opens. */
    var widgetPreviews by state(emptyMap<String, Image?>())
        private set

    /** What a minus in the edit mode would take off the home screen, while the user is asked. */
    var pendingRemoval by state<Removal?>(null)
        private set

    /** Whether the settings are open, a page over the whole screen and the edit mode. */
    var settingsOpen by state(false)
        private set

    /** The pages of the settings, the list of them first. */
    val settingsNav = Nav(LauncherSettingsPage.List)

    /** Whether the settings show their page for the shape and the colour of the apps. */
    val lookOpen: Boolean get() = settingsOpen && settingsNav.top == LauncherSettingsPage.Look

    /** Whether they show their page for which app does what ([choices]). */
    val choicesOpen: Boolean get() = settingsOpen && settingsNav.top == LauncherSettingsPage.Apps

    /** The widget being dragged, if one is. */
    var widgetDrag by state<WidgetDrag?>(null)
        private set

    /** The widget being resized in the edit mode, or `null`. */
    var widgetResize by state<WidgetResize?>(null)
        private set

    /**
     * How many notifications each app has, by app id, as the platform reports them; apps
     * without any are left out. Shown on the icons when [LauncherSettings.badges] is on.
     */
    var badges by state(emptyMap<String, Int>())

    /** Whether the launcher may read notifications for the [badges], as the catalog says. */
    var notificationAccess by state(catalog.hasNotificationAccess())
        private set

    /** Whether the launcher may lock the screen on a double tap, as the catalog says. */
    var lockAccess by state(catalog.hasLockAccess())
        private set

    /** Whether kpui's own status bar is on; `null` where there can be none. Off until chosen. */
    var statusBar by state(catalog.statusBar())
        private set

    /** Whether the home button opens this launcher, as the catalog says. */
    var isHomeApp by state(catalog.isHomeApp())
        private set

    /** Asks the platform to make this the launcher the home button opens. */
    fun requestHomeApp() = catalog.requestHomeApp()

    /** Turns kpui's own status bar on or off. */
    fun chooseStatusBar(on: Boolean) {
        catalog.setStatusBar(on)
        // The service may have come up since the launcher last asked: the hint would be wrong.
        checkNotificationAccess()
    }

    /**
     * Counts each time the launcher was left for another app or the screen went off ([leave]).
     * The view keys what animates by it, so that coming back shows the home screen at once
     * instead of gliding there.
     */
    var visits by state(0)
        private set

    /**
     * Whether the launcher came back in front a moment ago ([arrive]). A finger that touches the
     * screen then is still on its way in: unlocking on the fingerprint sensor under the screen,
     * it rests where the home screen appears, and its long press must not start the edit mode.
     * Read by the view when a press starts; nothing is drawn from it.
     */
    var arriving = false
        private set

    /** Counts [arrive]: a press that was already down when the launcher came back is not its. */
    var arrivals = 0
        private set

    private var arriveJob: Job? = null

    // The page a drag at the screen's side added past the last one: it goes again if the app
    // lands elsewhere, since nobody asked for it.
    private var draggedOpenPage = -1

    // The pages shown are entities of their own, as the drawer's motion is: turning a page should
    // not build the apps on the pages again.
    private val homePage = ShownPage()

    /** The page the home screen shows, from 0. */
    var page: Int
        get() = homePage.index
        private set(value) { homePage.index = value }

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

    /**
     * The tone the home screen is drawn for: [wallpaperTone], unless the user has chosen the
     * text's colour. Text chosen against the wallpaper's own word gets the stronger ground
     * around it, since nobody knows what is behind it then.
     */
    val homeTone: WallpaperTone
        get() {
            val tone = wallpaperTone
            return when (settings.homeText) {
                HomeText.Auto -> tone
                HomeText.White -> if (tone.darkText) WallpaperTone.Unknown else tone
                HomeText.Dark -> if (tone.darkText) tone else WallpaperTone.Bright
            }
        }

    /**
     * The tone for a clock at the top of a page. Where nothing is known of the picture as a whole,
     * the strip behind the status bar just above it may be: the clock goes by that one, while the
     * labels below stay light, since the picture can be dark there.
     */
    val topTone: WallpaperTone
        get() = homeTone.let { tone ->
            if (settings.homeText == HomeText.Auto && tone == WallpaperTone.Unknown && behindStatusBar == BarGround.Light) WallpaperTone.Bright else tone
        }

    /**
     * What the wallpaper has behind the status bar and behind the system's buttons, or `null`
     * where the launcher may not look at the picture; its tone has to do then.
     */
    var behindStatusBar by state<BarGround?>(null)
    var behindButtons by state<BarGround?>(null)

    /** Whether kpui's own status bar lies over the launcher, which brings its own shade. */
    var ownStatusBar by state(false)

    /**
     * Whether the status bar's signs over the launcher are dark: on a light wallpaper or by the
     * user's choice, but not over the drawer's shade or the settings' dark page.
     */
    val darkSigns: Boolean get() = !drawerOpen && !settingsOpen && darkOnWallpaper

    private val darkOnWallpaper: Boolean
        get() = when (settings.statusBarSigns) {
            StatusBarSigns.Auto -> isLight(behindStatusBar)
            StatusBarSigns.White -> false
            StatusBarSigns.Dark -> true
        }

    /** [darkSigns] for the system's buttons, which always go by the wallpaper. */
    val darkButtons: Boolean get() = !drawerOpen && !settingsOpen && isLight(behindButtons)

    /**
     * Whether the status bar's white signs need a shade behind them: Android calls a picture
     * dark that has a white sky, and says nothing at all of many live ones.
     */
    val signsNeedShade: Boolean get() = behindStatusBar != BarGround.Dark && !darkOnWallpaper

    /** Whether the launcher draws that shade; kpui's own status bar does it itself. */
    val shadesStatusBar: Boolean get() = !ownStatusBar && signsNeedShade

    private fun isLight(ground: BarGround?): Boolean =
        if (ground == null) homeTone.darkText else ground == BarGround.Light

    // The drawer's motion is an entity of its own: a view that shows the apps reads this model,
    // and opening the drawer should not build them again.
    private val drawerMotion = DrawerMotion()

    /** Whether the app drawer covers the home screen. */
    var drawerOpen: Boolean
        get() = drawerMotion.open
        private set(value) { drawerMotion.open = value }

    /** Runs [onChange] when the drawer opens or closes, which observing this model does not tell. */
    fun observeDrawer(onChange: () -> Unit): Subscription = drawerMotion.observe(onChange)

    /**
     * Whether the drawer is gliding in or out: then the home screen and the drawer are both
     * shown, the one over the other.
     */
    var drawerMoving: Boolean
        get() = drawerMotion.moving
        private set(value) { drawerMotion.moving = value }

    /** The drawer's page, from 0; the view knows how many apps fit on one. */
    var drawerPage: Int
        get() = shownDrawerPage.index
        private set(value) { shownDrawerPage.index = value }

    private val shownDrawerPage = ShownPage()

    /** The speed a finger let go of the drawer at, in ways a second, opening being positive (H12). */
    val drawerSpeed: Float get() = drawerMotion.speed

    private var drawerJob: Job? = null

    /** What is typed into the drawer's search field. */
    var query by state("")

    /**
     * The ids of the drawer's apps and folders in the order the user arranged them; apps neither
     * it nor a folder has (new ones) follow by name. Empty until the user first moves an app there.
     */
    private var drawerIds by state(LauncherLayout.parse(store.load())?.drawer.orEmpty())

    /** The drawer's folders by id, which show in the user's order only. */
    private var drawerFolders by state(initialDrawerFolders())

    /** The kids mode: large tiles of the apps a parent chose, until the parents' PIN ends it. */
    val kids = KidsMode(LauncherLayout.parse(store.load())?.kids ?: KidsState()) { save() }

    /** The guide of the first start; the settings show it again. */
    val guide: LauncherGuide = LauncherGuide(guideNewUsers && isGuideDue(), { choices.jobs.isNotEmpty() }) { save() }

    /** Which app does what on this phone: kpui's or the one that was there. */
    val choices: AppChoices = LauncherLayout.parse(store.load()).let { saved ->
        AppChoices(
            catalog, asker, saved?.choices.orEmpty(), saved?.before.orEmpty(), newUser = guide.due,
            placed = { id -> id in dockIds || pages.any { id in it } || folders.values.any { id in it.apps } },
            shown = { choicesOpen }, exchange = ::exchange, save = ::save,
        )
    }

    // Only a launcher that never saved anything is new to its user: a text that cannot be read
    // was somebody's layout too.
    private fun isGuideDue(): Boolean = store.load().let { it.isNullOrBlank() || LauncherLayout.parse(it)?.guideDue == true }

    /** Shows the [guide] again, from the settings. */
    fun startGuide() {
        stopEditing()
        choices.lookOnce()
        guide.start()
    }

    private var guideLook: Job? = null

    // The guide moves on when the user has done what it explains. It looks once the change is
    // through: an app that is lifted out of its menu has neither for a moment.
    private fun showGuideWhatIsOpen() {
        if (!guide.due || guideLook != null) return
        guideLook = launch {
            guideLook = null
            guide.look(drawerOpen, appHeld = menu != null || drag != null, editing = editing, choosing = choicesOpen)
        }
    }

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

    init {
        observe(::showGuideWhatIsOpen)
        settingsNav.observe(::showGuideWhatIsOpen)
        drawerMotion.observe(::showGuideWhatIsOpen)
    }

    val dock: List<LauncherApp>
        get() = dockIds.mapNotNull { app(it) }

    /**
     * How often each app was opened from the launcher, by id; saved with the layout. The search
     * puts the apps opened most often first.
     */
    var launches by state(LauncherLayout.parse(store.load())?.launches.orEmpty())
        private set

    /**
     * The drawer's apps: all, by label or in the user's order ([LauncherSettings.drawerOrder]),
     * or while searching those whose label contains [query], ranked by [rankApps].
     */
    val visibleApps: List<LauncherApp>
        get() = if (arranging) drawerOrder().flatMap { if (it is HomeCell.Folder) it.apps else listOf((it as HomeCell.App).app) } else rankApps(drawerApps, query, launches)

    /**
     * The installed apps that are not hidden ([LauncherSettings.hiddenApps]), by label: the user's
     * own or those of the work profile ([drawerWork]), and both while searching.
     */
    private val drawerApps: List<LauncherApp>
        get() {
            val hidden = settings.hiddenApps
            val tabs = hasWork && query.isBlank()
            if (hidden.isEmpty() && !tabs) return apps
            val work = drawerWork
            return apps.filter { it.id !in hidden && (!tabs || it.isWork == work) }
        }

    /** Whether there are apps of a work profile, which the drawer then shows apart from the others. */
    val hasWork: Boolean get() = apps.any { it.isWork }

    private var workChosen by state(false)

    /** Whether the drawer shows the work profile's apps instead of the user's own. */
    val drawerWork: Boolean get() = workChosen && hasWork

    /** Shows the work profile's apps in the drawer, or the user's own, from their first page. */
    fun showWork(work: Boolean) {
        if (work == drawerWork) return
        workChosen = work
        showDrawerPage(0)
    }

    /** Whether the work profile is paused, or `null` where nothing can be paused ([AppCatalog.workPaused]). */
    var workPaused by state(catalog.workPaused())
        private set

    /** Pauses the work profile or turns it on; [refresh] tells once the system has done it. */
    fun pauseWork(paused: Boolean) = catalog.pauseWork(paused)

    /** Whether the drawer shows its apps in the user's order, which a drag there changes. */
    private val arranging: Boolean
        get() = settings.drawerOrder == DrawerOrder.Custom && query.isBlank()

    /**
     * The drawer's cells in the user's order: the arranged apps and folders, then the rest by
     * label. All but the app or folder [without], which is being moved.
     */
    private fun drawerOrder(without: String? = null): List<HomeCell> {
        if (drawerIds.isEmpty()) return drawerApps.mapNotNull { if (it.id == without) null else HomeCell.App(it) }
        val left = drawerApps.associateByTo(LinkedHashMap()) { it.id }
        left.remove(without)
        for (id in drawerIds) for (app in drawerFolders[id]?.apps.orEmpty()) left.remove(app)
        val listed = drawerIds.mapNotNull { id ->
            val folder = drawerFolders[id]
            when {
                id == without -> null
                folder != null -> if (isWork(folder) == drawerWork) HomeCell.Folder(folder, appsOf(folder).filter { it.id != without }) else null
                else -> left.remove(id)?.let { HomeCell.App(it) }
            }
        }
        return listed + left.values.map { HomeCell.App(it) }
    }

    // Its apps are all of one kind: only what the drawer shows together can be put together.
    private fun isWork(folder: LauncherFolder): Boolean = folder.apps.any { app(it)?.isWork == true }

    private fun idOf(cell: HomeCell): String = if (cell is HomeCell.Folder) cell.folder.id else (cell as HomeCell.App).app.id

    /**
     * Whether an app is being moved about the drawer's pages: dragged in the drawer while it
     * shows the user's order. Otherwise a drag out of the drawer carries the app home. A state of
     * its own and not read from [drawerOpen]: the drawer's apps would be built again whenever it
     * opens.
     */
    var dragInDrawer by state(false)
        private set

    /** Where the app moved about the drawer would land; -1 for one out of a folder, until it reaches a place. */
    private var drawerGap by state(-1)

    /**
     * What the drawer's cells show, in order: its apps and folders, and while one is moved about
     * them ([dragInDrawer]) the others without it and [HomeCell.Landing] where it would land.
     * That place stays while the app is over another's icon, or the icon would move from under it.
     */
    fun drawerEntries(): List<HomeCell> {
        val current = drag
        if (current == null || !dragInDrawer) return if (arranging) drawerOrder() else visibleApps.map { HomeCell.App(it) }
        val list = drawerOrder(without = current.app.id)
        if (drawerGap < 0) return list
        return ArrayList<HomeCell>(list.size + 1).apply { addAll(list); add(drawerGap.coerceIn(0, size), HomeCell.Landing) }
    }

    /** What is typed after the `>` of a command, or `null` while the query is a search. */
    val typedCommand: String? get() = if (commands != null && settings.commands) LauncherCommands.of(query) else null

    // Read by the first search that may name one of them; an old value shows for a moment at most.
    private var deviceValues by state<List<DeviceValue>>(emptyList())

    private var valuesJob: Job? = null

    private fun namedValues(): List<DeviceValue> =
        if (commands == null || !settings.commands || typedCommand != null) emptyList() else deviceValues.filter { it.matches(query) }

    /** Reads the device's values, and again and again for as long as the search shows one. */
    private fun readDeviceValues() {
        if (commands == null || !settings.commands || valuesJob?.isActive == true) return
        if (deviceValues.isNotEmpty() && namedValues().isEmpty()) return
        valuesJob = launch {
            do {
                deviceValues = catalog.deviceValues()
                if (namedValues().isEmpty()) break
                delay(VALUES_MILLIS)
            } while (namedValues().isNotEmpty())
        }
    }

    // The catalog's settings pages, read on the first search: most launches never search.
    private val settingsPages by lazy { catalog.settingsPages() }

    /**
     * What the search finds besides apps, in order: the answer when [query] is arithmetic, the
     * device's values and the settings pages it names, and the web. Empty while nothing is typed.
     */
    val searchResults: List<SearchResult>
        get() {
            val q = query.trim()
            if (q.isEmpty() || typedCommand != null) return emptyList()
            val results = ArrayList<SearchResult>()
            Calculator.evaluate(q)?.let { results.add(SearchResult.Calculation(Calculator.format(it))) }
            for (value in namedValues()) results.add(SearchResult.Device(value))
            when (contactsAccess?.access) {
                Access.Granted, Access.Partly ->
                    contacts?.filter { it.matches(q) }?.take(MAX_CONTACT_RESULTS)?.forEach { results.add(SearchResult.Person(it)) }
                // Only for a name: digits are a number or a sum, which the row would get in the way of.
                Access.Denied, Access.DeniedForGood -> if (q.count { it.isLetter() } >= 2) results.add(SearchResult.AllowContacts)
                else -> {}
            }
            for (page in matchSettings(settingsPages, q).take(MAX_SETTINGS_RESULTS)) results.add(SearchResult.Settings(page))
            results.add(SearchResult.Web(q))
            return results
        }

    /** Acts on a [result] of the search: opens the settings page, or searches the web. */
    fun open(result: SearchResult) {
        when (result) {
            is SearchResult.Calculation, is SearchResult.Device -> return
            is SearchResult.AllowContacts -> return askForContacts()
            is SearchResult.Person -> catalog.showContact(result.contact)
            is SearchResult.Settings -> catalog.openSettings(result.page)
            is SearchResult.Web -> catalog.searchWeb(result.query, settings.searchEngine)
        }
        closeSoon()
    }

    fun isInDock(app: LauncherApp): Boolean = app.id in dockIds

    /** Whether [app] is on one of the home screen's pages, or in a folder there. */
    fun isOnHome(app: LauncherApp): Boolean = pages.any { app.id in it } || folders.values.any { app.id in it.apps }

    /** Whether [id] is a folder's and not an app's. */
    fun isFolder(id: String): Boolean = folder(id) != null

    /** The folder [id], on the home screen or in the drawer. */
    fun folder(id: String): LauncherFolder? = folders[id] ?: drawerFolders[id]

    /** Whether [folder] is one of the drawer's. */
    fun isInDrawer(folder: LauncherFolder): Boolean = folder.id in drawerFolders

    /** The apps of [folder] that are installed, in its order. */
    fun appsOf(folder: LauncherFolder): List<LauncherApp> = folder.apps.mapNotNull { app(it) }

    /** How many notifications the apps of [folder] have together, as its badge shows them. */
    fun badge(folder: LauncherFolder): Int = folder.apps.sumOf { id -> app(id)?.let { badge(it) } ?: 0 }

    /**
     * [folder] as an app that can be dragged: a folder moves on the home screen as an app does,
     * under its own id.
     */
    fun asApp(folder: LauncherFolder): LauncherApp = LauncherApp(id = folder.id, label = folder.name, hue = 0f)

    /** How many notifications [app] has, as its badge shows them; 0 when badges are off. */
    fun badge(app: LauncherApp): Int = if (settings.badges) badges[app.id] ?: 0 else 0

    /** Whether the home screen has a dock: the settings can hide it. */
    val dockShown: Boolean get() = settings.dockSize > 0

    /** Whether the dock has no room for another app. */
    val dockIsFull: Boolean get() = dockIds.size >= settings.dockSize

    /**
     * What the cells of page [index] show, in reading order: without the app being dragged, and
     * with the other apps already moved aside where it would land.
     */
    fun pageCells(index: Int): List<HomeCell> {
        val cells = pages.getOrNull(index) ?: return emptyList()
        val current = drag
        // An app dragged within the dock keeps its copy on the pages, which the drop leaves.
        val movesHomeCopy = current != null && !(current.source == DragSource.Dock && current.over !is DropSlot.Page && current.over !is DropSlot.Folder)
        var shown = if (current == null || !movesHomeCopy) cells else withoutApp(cells, current.app.id)
        val over = current?.over as? DropSlot.Page
        if (over?.page == index) shown = place(shown, over.index, LANDING, blocked(index)) ?: shown
        val dragged = widgetDrag?.id ?: widgetResize?.id
        val onPage = shownWidgets(index).entries
        val landing = (widgetDrag?.over ?: widgetResize?.to)?.takeIf { it.page == index }
        // The apps and widgets where the widget would land are already moved aside, as for a dragged app.
        if (landing != null) shown = withWidget(landing, except = dragged)?.cells ?: shown
        return shown.mapIndexed { i, id ->
            val widget = onPage.firstOrNull { it.value.covers(i, grid.columns) }
            when {
                widget != null -> HomeCell.Widget(widget.key, widget.value.rows)
                landing != null && landing.covers(i, grid.columns) -> HomeCell.WidgetLanding(landing.rows)
                id == null -> HomeCell.Free
                id == LANDING -> HomeCell.Landing
                id in folders -> folders.getValue(id).let { folder ->
                    HomeCell.Folder(folder, appsOf(folder).filter { !movesHomeCopy || it.id != current?.app?.id })
                }
                else -> app(id)?.let { HomeCell.App(it) } ?: HomeCell.Free
            }
        }
    }

    /** Which cells of page [index] the widgets cover, except [except]'s (the dragged one's). */
    private fun blocked(index: Int, except: String? = widgetDrag?.id): BooleanArray {
        val blocked = BooleanArray(grid.size)
        for ((id, spot) in widgets) {
            if (spot.page != index || id == except) continue
            for (i in blocked.indices) if (spot.covers(i, grid.columns)) blocked[i] = true
        }
        return blocked
    }

    /** The first cell of page [index] that is free and not under a widget, or -1. */
    private fun firstFree(index: Int, cells: List<String?> = pages[index]): Int {
        val blocked = blocked(index)
        return cells.indices.firstOrNull { cells[it] == null && !blocked[it] } ?: -1
    }

    /**
     * What the dock shows, left to right: its apps without the one being dragged, and `null`
     * where that one would land. The dock has no free places between its apps.
     */
    fun dockEntries(): List<LauncherApp?> = entries(dockIds, (drag?.over as? DropSlot.Dock)?.index ?: -1)

    private fun entries(ids: List<String>, gap: Int): List<LauncherApp?> {
        // The dock stands apart from the pages and the folders: its copy of the dragged app
        // leaves it only when the drag starts there or ends there.
        val dragged = drag?.takeIf { it.source == DragSource.Dock || it.over is DropSlot.Dock }?.app?.id
        val list = ArrayList<LauncherApp?>(ids.size + 1)
        for (id in ids) if (id != dragged) app(id)?.let { list.add(it) }
        if (gap >= 0) list.add(gap.coerceAtMost(list.size), null)
        return list
    }

    /**
     * Asks the catalog whether the launcher may read notifications and lock the screen, which
     * the user may have changed in the system's settings.
     */
    fun checkNotificationAccess() {
        notificationAccess = catalog.hasNotificationAccess()
        lockAccess = catalog.hasLockAccess()
        statusBar = catalog.statusBar()
        isHomeApp = catalog.isHomeApp()
    }

    /** Asks the catalog again, after apps were installed or removed. */
    fun refresh() {
        checkNotificationAccess()
        apps = readApps()
        workPaused = catalog.workPaused()
        // A pack that was just installed joins the list the user came back to.
        if (settingsOpen) iconPacks = catalog.iconPacks()
        val installed = dockIds.filter { app(it) != null }
        val installedPages = pages.map { page -> page.map { id -> id?.takeIf { app(it) != null || it in folders } } }
        val installedFolders = folders.mapValues { (_, folder) -> folder.copy(apps = folder.apps.filter { app(it) != null }) }
        if (installed != dockIds || installedPages != pages || installedFolders != folders) {
            changeLayout(installed, installedPages, folders = installedFolders)
        }
        if (drawerFolders.values.any { folder -> folder.apps.any { app(it) == null } }) {
            changeDrawer(drawerIds, drawerFolders.mapValues { (_, folder) -> folder.copy(apps = folder.apps.filter { app(it) != null }) })
        }
        dropGoneWidgets()
        kids.keepOnly(kids.apps.filterTo(HashSet()) { app(it) != null })
        choices.appsChanged()
        refreshPins()
    }

    /**
     * Asks the catalog for the pinned shortcuts again: one that was just pinned goes on the first
     * free cell, and its page is shown; one that its app removed leaves the home screen.
     */
    fun refreshPins() {
        pins = catalog.pinnedShortcuts() ?: return
        pinsKnown = true
        val known = pins.mapTo(HashSet()) { it.id }
        val placed = placedPins(dockIds, pages, folders)
        if (placed.any { it !in known }) {
            changeLayout(
                dockIds.filter { !isPin(it) || it in known },
                pages.map { page -> page.map { id -> id?.takeIf { !isPin(it) || it in known } } },
                folders = folders.mapValues { (_, folder) -> folder.copy(apps = folder.apps.filter { !isPin(it) || it in known }) },
            )
        }
        for (pin in pins) if (pin.id !in placed) addToHome(pin)
    }

    /** Whether [id] is a pinned shortcut's and not an app's or a folder's. */
    fun isPin(id: String): Boolean = id.startsWith(PIN)

    /** The kids mode's apps that are installed, in its order. */
    val kidsApps: List<LauncherApp>
        get() = kids.apps.mapNotNull { app(it) }

    /** Opens the kids mode's setup from the settings, which close. */
    fun openKidsSetup() {
        settingsOpen = false
        editing = false
        kids.openSetup()
    }

    /**
     * Keeps [time] and [date] current, checking every few seconds while the launcher is in sight
     * ([leave], [arrive]). Call it once the window exists.
     */
    fun startClock() {
        clockStarted = true
        keepTime()
    }

    private var clockStarted = false

    // Not out of sight: the home app's process is never put to sleep, and would be woken all day
    // for a clock that nobody sees.
    private fun keepTime() {
        if (!clockStarted || away || ticker != null) return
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
        turnClocks()
    }

    // The time the clocks among the icons show, and whether nobody sees them.
    private var clocksAt = time
    private var away = false

    private fun turnClocks() {
        if (away || clocksAt == time) return
        clocksAt = time
        val turned = catalog.clockIcons()
        if (turned.isEmpty()) return
        fun List<LauncherApp>.turned() = map { app -> turned[app.id]?.let { app.copy(icon = it) } ?: app }
        ownApps = ownApps.turned()
        apps = apps.turned()
    }

    /**
     * Opens the drawer at the page it showed last, as Android's launchers do; it glides in, from
     * [speed] on if a finger let go of it (see [drawerSpeed]).
     */
    fun openDrawer(speed: Float = 0f) {
        // The kids mode shows only its tiles: nothing else of the launcher opens under it.
        if (kids.active) return
        menu = null
        moveDrawer(true, speed)
    }

    /** Closes the drawer, which glides out from [speed] on, and forgets the search. */
    fun closeDrawer(speed: Float = 0f) {
        if (drawerOpen) moveDrawer(false, speed)
        query = ""
        commands?.close()
        menu = null
    }

    /**
     * Lets the drawer glide to where it is, open or closed: after a finger pulled it part of
     * the way and let go at [speed].
     */
    fun settleDrawer(speed: Float = 0f) = moveDrawer(drawerOpen, speed)

    private fun moveDrawer(open: Boolean, speed: Float) {
        drawerOpen = open
        drawerMotion.speed = speed
        drawerMoving = true
        drawerJob?.cancel()
        drawerJob = launch {
            delay(DRAWER_REST_MILLIS)
            drawerMoving = false
        }
    }

    /** Shows page [index] of the drawer. */
    fun showDrawerPage(index: Int) {
        drawerPage = index.coerceAtLeast(0)
    }

    /** Searches the drawer for [text], from its first page. */
    fun search(text: String) {
        query = text
        drawerPage = 0
        if (text.isNotBlank() && typedCommand == null) {
            readContacts()
            readDeviceValues()
        }
    }

    /**
     * Looks whether the launcher may read the contacts, which the user may have changed in the
     * system's settings: on start and each time the launcher comes back.
     */
    fun checkContactsAccess() {
        val access = contactsAccess ?: return
        access.check {
            if (!access.allowed) {
                contacts = null
                contactsWatch?.cancel()
                contactsWatch = null
            } else if (query.isNotBlank()) {
                readContacts()
            }
        }
    }

    private fun askForContacts() {
        contactsAccess?.request { readContacts() }
    }

    /** Reads the contacts once the launcher may, and again whenever they change. */
    private fun readContacts() {
        val source = contactSource ?: return
        if (contactsAccess?.allowed != true || contacts != null || readingContacts) return
        if (contactsWatch == null) contactsWatch = source.observe { launch { contacts = source.contacts() } }
        readingContacts = true
        launch {
            try {
                contacts = source.contacts()
            } finally {
                readingContacts = false
            }
        }
    }

    /**
     * What the home button does when the launcher is already in front: back to the home screen
     * and its first page, out of the edit mode; what is open glides away. Pressed in an app, it
     * brings the launcher back as it was left ([leave]); a second press then comes here.
     */
    fun goHome() {
        closeDrawer()
        cancelDrag()
        letFolderGo()
        closeSettings()
        choices.stopPicking()
        if (editing) stopEditing()
        page = 0
    }

    /**
     * The launcher came in front again, or got the input back from the lock screen or another
     * window: for [ARRIVE_MILLIS] a press is taken as one still on its way ([arriving]).
     */
    fun arrive() {
        if (away) {
            away = false
            tick()
        }
        keepTime()
        arrivals++
        arriving = true
        choices.cameBack()
        arriveJob?.cancel()
        arriveJob = launch {
            delay(ARRIVE_MILLIS)
            // Once more: Android switches the keyboard a moment after its list has closed.
            choices.cameBack()
            arriving = false
            arriveJob = null
        }
    }

    /**
     * The launcher went out of sight: an app came in front, the screen went off, or the recent
     * apps were shown. Coming back shows it where the user left it, at once, with nothing
     * gliding there: the page, the drawer and its page, an open folder. What only made sense
     * in the moment ends: the edit mode, a menu, a drag, a question, a command, a search (the
     * drawer then starts at its first page), the settings, unless their page "Your apps" sent the user off.
     */
    fun leave() {
        away = true
        ticker?.cancel()
        ticker = null
        drawerJob?.cancel()
        drawerJob = null
        // An app started from the drawer leaves it open: that is where its user comes back to.
        launchJob?.cancel()
        launchJob = null
        drawerMoving = false
        if (query.isNotEmpty()) {
            query = ""
            drawerPage = 0
        }
        commands?.close()
        menu = null
        cancelDrag()
        // The user comes back from the picker of pictures to the page that asked for one.
        if (!pickingPicture && !choices.away) closeSettings()
        closeWidgetPicker()
        pendingRemoval = null
        editing = false
        kids.leave()
        visits++
    }

    /**
     * The launcher's window is gone for good: everything that still runs ends with it, or it would
     * keep the window and its pictures in memory.
     */
    override fun release() {
        super.release()
        clockStarted = false
        ticker = null
        contactsWatch?.cancel()
        contactsWatch = null
        contactsAccess?.release()
        commands?.close()
        commands?.release()
        appLook?.release()
        guide.release()
        kids.release()
        choices.release()
    }

    private var launchJob: Job? = null

    /**
     * Starts [app], opening it out of its icon at [from] where the platform can. The drawer
     * stays until the app covers it ([leave]), or closes after a moment where nothing does (the
     * desktop): closing it at once would show the home screen before the app.
     */
    fun open(app: LauncherApp, from: Rect? = null) {
        if (kids.active && !kids.allows(app.id)) return
        menu = null
        catalog.launch(app, from)
        launches = launches + (app.id to (launches[app.id] ?: 0) + 1)
        save()
        closeSoon()
    }

    private fun closeSoon() {
        if (!drawerOpen) return
        launchJob?.cancel()
        launchJob = launch {
            delay(LEAVE_MILLIS)
            launchJob = null
            closeDrawer()
        }
    }

    /**
     * Enter in the search field: launches the first app the search finds, or, where none
     * matches, does what the first other result does (the web search, as a last resort). A
     * command runs.
     */
    fun launchFirstMatch() {
        if (query.isBlank()) return
        typedCommand?.let { command ->
            commands?.start(command)
            return
        }
        val app = visibleApps.firstOrNull()
        if (app != null) open(app) else searchResults.firstOrNull { it !is SearchResult.Calculation && it !is SearchResult.Device }?.let { open(it) }
    }

    fun openMenu(app: LauncherApp, at: Point) {
        // The kids mode shows only its tiles: nothing else of the launcher opens under it.
        if (kids.active) return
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
        closeSoon()
    }

    /** A tap on the clock. */
    fun openClock() = catalog.showClock(choices.toOpen(AppJob.Clock))

    /** A tap on the date. */
    fun openCalendar() = catalog.showCalendar(choices.toOpen(AppJob.Calendar))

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
     * Puts [app] at the end of the dock, or takes it out of the dock. The dock stands apart from
     * the pages and the folders: an app may be in the dock and on a page or in a folder as well
     * (the phone in the dock and in a folder of calls), and either place leaves the other
     * alone. A full dock takes no more: the menu offers no "Add to dock" there, instead of
     * pushing another app out unasked.
     */
    fun toggleDock(app: LauncherApp) {
        when {
            app.id in dockIds -> changeLayout(dockIds - app.id, pages)
            !dockIsFull -> changeLayout(dockIds + app.id, pages)
        }
    }

    /**
     * Puts [app] on the first free cell, from the first page on, or on a new page when every
     * page is full; a copy in the dock stays. Shows that page.
     */
    fun addToHome(app: LauncherApp) {
        menu = null
        if (isOnHome(app)) return
        val newPages = withApp(pages, app.id)
        changeLayout(dockIds, newPages)
        page = newPages.indexOfFirst { app.id in it }
    }

    /** [pages] with the app [id] on the first free cell, or on a new page when every one is full. */
    private fun withApp(pages: List<List<String?>>, id: String): List<List<String?>> {
        val target = pages.indices.firstOrNull { firstFree(it, pages[it]) >= 0 }
            ?: return pages + listOf(emptyPage().toMutableList().apply { set(0, id) })
        return pages.mapIndexed { i, cells -> if (i == target) cells.toMutableList().apply { set(firstFree(i, cells), id) } else cells }
    }

    /**
     * Takes [app] off the pages and out of its folder, or with [fromDock] out of the dock only;
     * it stays in the drawer, its cell stays free. A folder's id takes the folder away, and its
     * apps with it.
     */
    fun removeFromHome(app: LauncherApp, fromDock: Boolean = false) {
        menu = null
        if (fromDock) {
            changeLayout(dockIds - app.id, pages)
        } else {
            changeLayout(dockIds, pages.map { withoutApp(it, app.id) }, folders = foldersWithout(app.id))
        }
    }

    /**
     * Puts [to] wherever [from] is on the home screen. Where both are there they change places,
     * so that doing it the other way round brings everything back. The dock and the pages each
     * do this for themselves, as an app may stand in both.
     */
    private fun exchange(from: String, to: String) {
        // The home screen itself has no icon, and a pin is not an app.
        if (app(to) == null) return
        fun swap(id: String?) = when (id) {
            from -> to
            to -> from
            else -> id
        }
        val dock = if (from in dockIds) dockIds.map { swap(it)!! } else dockIds
        val onPages = pages.any { from in it } || folders.values.any { from in it.apps }
        changeLayout(
            dock,
            if (onPages) pages.map { page -> page.map(::swap) } else pages,
            save = false,
            folders = if (onPages) folders.mapValues { (_, folder) -> folder.copy(apps = folder.apps.map { swap(it)!! }) } else folders,
        )
    }

    // -----------------------------------------------------------------------------------------
    // Folders
    // -----------------------------------------------------------------------------------------

    /** Opens the folder [id] over the home screen or the drawer. */
    fun openFolder(id: String) {
        menu = null
        if (!isFolder(id)) return
        folderJob?.cancel()
        closingFolder = null
        openFolder = id
    }

    fun closeFolder() {
        menu = null
        letFolderGo()
    }

    /** Closes the open folder, which glides out: at once it is in nobody's way. */
    private fun letFolderGo() {
        val id = openFolder ?: return
        openFolder = null
        folderJob?.cancel()
        // One that is a folder no more, its apps gone, has nothing left to show.
        closingFolder = folder(id) ?: return
        folderJob = launch {
            // The way out begins with the next frame, and once it is over nothing shows.
            delay(FOLDER_OUT_MILLIS * 2)
            closingFolder = null
        }
    }

    /** Gives the folder [id] the name [name], as the user types it. */
    fun renameFolder(id: String, name: String) {
        val folder = folder(id) ?: return
        if (folder.name == name) return
        if (isInDrawer(folder)) return changeDrawer(drawerIds, drawerFolders + (id to folder.copy(name = name)))
        changeLayout(dockIds, pages, folders = folders + (id to folder.copy(name = name)))
    }

    private fun foldersWithout(id: String, folders: Map<String, LauncherFolder> = this.folders): Map<String, LauncherFolder> =
        folders.mapValues { (_, folder) -> if (id in folder.apps) folder.copy(apps = folder.apps - id) else folder }

    private fun newFolderId(prefix: String = FOLDER, folders: Map<String, LauncherFolder> = this.folders): String {
        val taken = folders.keys.mapNotNull { it.removePrefix(prefix).toIntOrNull() }
        return prefix + ((taken.maxOrNull() ?: 0) + 1)
    }

    /**
     * Gives the drawer the order [ids] and the [folders], and saves them. A folder of one app is
     * that app again, one of none is gone, and so is one that [ids] lacks.
     */
    private fun changeDrawer(ids: List<String>, folders: Map<String, LauncherFolder>) {
        drawerIds = ids.mapNotNull { id -> folders[id]?.let { if (it.apps.size > 1) id else it.apps.firstOrNull() } ?: id.takeIf { it !in folders } }
        drawerFolders = folders.filter { (id, folder) -> folder.apps.size > 1 && id in ids }
        if (openFolder?.let { isFolder(it) } == false) letFolderGo()
        save()
    }

    private fun isWork(id: String): Boolean = drawerFolders[id]?.let { isWork(it) } ?: (app(id)?.isWork == true)

    /** The moved app or folder [id] lands in the drawer at [over]. */
    private fun dropInDrawer(id: String, over: DropSlot) {
        val order = drawerOrder(without = id).mapTo(ArrayList()) { idOf(it) }
        val moved = drawerFolders[id]
        val others = foldersWithout(id, drawerFolders)
        // What the other half of the drawer has, the user's own apps or those for work, stays as it is.
        val shown = order.toHashSet().also { it += id; it += moved?.apps.orEmpty() }
        val elsewhere = drawerIds.filter { it !in shown && isWork(it) != drawerWork }
        when (over) {
            is DropSlot.Drawer -> {
                order.add(over.index.coerceIn(0, order.size), id)
                changeDrawer(order + elsewhere, others)
            }
            is DropSlot.DrawerFolder -> {
                val into = others[over.id]
                if (into != null) return changeDrawer(order + elsewhere, others + (into.id to into.copy(apps = into.apps + id)))
                val made = LauncherFolder(newFolderId(DRAWER_FOLDER, drawerFolders), DEFAULT_FOLDER_NAME, listOf(over.id, id))
                val at = order.indexOf(over.id)
                if (at < 0) return
                order[at] = made.id
                changeDrawer(order + elsewhere, others + (made.id to made))
            }
            // The folder ends, and its apps stand where it stood.
            DropSlot.Remove -> if (moved != null) {
                val at = drawerOrder().indexOfFirst { idOf(it) == id }.coerceIn(0, order.size)
                order.addAll(at, moved.apps)
                changeDrawer(order + elsewhere, others - id)
            }
            else -> {}
        }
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
        // The kids mode shows only its tiles: nothing else of the launcher opens under it.
        if (kids.active) return
        menu = null
        editing = true
    }

    /** Leaves the edit mode, and the settings and the widget picker with it. */
    fun stopEditing() {
        editing = false
        settingsOpen = false
        widgetPickerOpen = false
        pendingRemoval = null
    }

    /** Asks before [removal] happens: a minus is easily touched by mistake. */
    fun askRemoval(removal: Removal) {
        menu = null
        pendingRemoval = removal
    }

    /** Does what the user was asked about. */
    fun confirmRemoval() {
        when (val removal = pendingRemoval ?: return) {
            is Removal.App -> (app(removal.id) ?: folders[removal.id]?.let { asApp(it) })?.let { removeFromHome(it, removal.fromDock) }
            is Removal.Widget -> removeWidget(removal.id)
            is Removal.Page -> removePage(removal.index)
        }
        pendingRemoval = null
    }

    fun cancelRemoval() {
        pendingRemoval = null
    }

    /** Opens the settings, in the edit mode. */
    fun openSettings() {
        // The kids mode shows only its tiles: nothing else of the launcher opens under it.
        if (kids.active) return
        editing = true
        if (settingsOpen) return
        // Not when they close: the page would change while it still slides out.
        settingsNav.reset(listOf(LauncherSettingsPage.List))
        choices.lookOnce()
        iconPacks = catalog.iconPacks()
        settingsOpen = true
    }

    fun closeSettings() {
        settingsOpen = false
        appLook?.closePack()
    }

    /** Opens the settings' page for the shape and the colour. */
    fun openLook() {
        if (kids.active) return
        openSettings()
        if (!lookOpen) settingsNav.push(LauncherSettingsPage.Look)
    }

    /** The installed icon packs, as the settings found them when they opened; `null` where there are none to have. */
    var iconPacks by state<List<IconPack>?>(null)
        private set

    /** Opens the settings' page of the icon packs. */
    fun openIconPacks() {
        if (kids.active) return
        openSettings()
        if (iconPacks == null) return
        if (settingsNav.top != LauncherSettingsPage.IconPacks) settingsNav.push(LauncherSettingsPage.IconPacks)
    }

    /** All apps for the page of the hidden ones: those hidden when it was opened first, so that they are found. */
    var appsToHide by state<List<LauncherApp>>(emptyList())
        private set

    /** Opens the settings' page of the hidden apps. */
    fun openHiddenApps() {
        if (kids.active) return
        openSettings()
        appsToHide = apps.sortedBy { it.id !in settings.hiddenApps }
        if (settingsNav.top != LauncherSettingsPage.HiddenApps) settingsNav.push(LauncherSettingsPage.HiddenApps)
    }

    /** How many of the installed apps are hidden. */
    val hiddenCount: Int get() = settings.hiddenApps.count { id -> apps.any { it.id == id } }

    /**
     * Hides the app [id] from the drawer and its search, or shows it there again. A hidden app
     * leaves its place in the drawer's order and its folder there; shown again, it comes last.
     */
    fun setHidden(id: String, hidden: Boolean) {
        if (hidden == id in settings.hiddenApps) return
        changeSettings { it.copy(hiddenApps = if (hidden) it.hiddenApps + id else it.hiddenApps - id) }
        if (hidden && drawerIds.isNotEmpty()) changeDrawer(drawerIds - id, foldersWithout(id, drawerFolders))
    }

    /** The page "Name and icon" of an app, while it is open or on its way out. */
    var appLook by state<AppLookPage?>(null)
        private set

    /**
     * Opens the page of [app] for its name and its icon, from its menu: over what is open, and
     * without the edit mode, since back leads to where the app was held.
     */
    fun openAppLook(app: LauncherApp) {
        menu = null
        if (kids.active) return
        val own = ownApps.firstOrNull { it.id == app.id } ?: return
        appLook?.release()
        appLook = AppLookPage(own.id, own.label, catalog)
        settingsNav.reset(listOf(LauncherSettingsPage.AppLook))
        iconPacks = catalog.iconPacks()
        settingsOpen = true
    }

    /** Whether an app's icon can be a picture from the phone. */
    val takesPictures: Boolean get() = catalog.takesPictures

    /** Shows the pictures of [pack] to pick the app's icon from. */
    fun openPackPictures(pack: IconPack) {
        val page = appLook ?: return
        page.openPack(pack, apps.firstOrNull { it.id == page.id }?.label ?: page.ownLabel)
        settingsNav.push(LauncherSettingsPage.PackPictures)
    }

    /** Calls the app [id] [name]; blank, it has its own name again. */
    fun renameApp(id: String, name: String) = changeLook(id) { it.copy(name = name.takeIf(String::isNotBlank)) }

    /** Gives the app [id] the [icon], or with `null` the one it has without. */
    fun setIcon(id: String, icon: OwnIcon?) = changeLook(id) { it.copy(icon = icon) }

    private var pickingPicture = false

    /** Asks for a picture from the phone and makes it the icon of the page's app. */
    fun pickPicture(window: Window) {
        val page = appLook ?: return
        launch {
            pickingPicture = true
            val file = try {
                window.pickFiles(listOf("image/*")).firstOrNull() ?: return@launch
            } finally {
                pickingPicture = false
            }
            val kept = try {
                // A film passed off as a picture would not fit into the memory.
                if ((file.size ?: 0) > MAX_PICTURE_BYTES) null else catalog.keepPicture(file.read())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            page.pictureFailed = kept == null
            if (kept != null) setIcon(page.id, kept)
        }
    }

    private fun changeLook(id: String, change: (AppLook) -> AppLook) {
        val before = looks[id] ?: AppLook()
        val look = change(before)
        if (look == before) return
        looks = if (look == AppLook()) looks - id else looks + (id to look)
        // Asking the system for all apps takes too long for every letter of a name.
        if (look.icon != before.icon) {
            catalog.useOwnIcons(ownIcons())
            appLook?.pictureFailed = false
            apps = readApps()
        } else {
            apps = namedApps()
        }
        save()
        // Only now: should the save fail, the layout still names it.
        before.icon?.takeIf { it.pack == null && it != look.icon }?.let(catalog::forgetPicture)
    }

    /** Closes the page on top, and with the last one the settings. */
    fun closeSettingsPage() {
        if (!settingsNav.pop()) closeSettings()
    }

    /** Closes that page, back to the list of settings. */
    fun closeLook() {
        settingsNav.pop()
    }

    /**
     * Opens the page where the user says which app does what: over the list of settings when that
     * is open, else by itself, for the guide, whose home screen it then goes back to.
     */
    fun showChoices() {
        if (kids.active || choicesOpen) return
        choices.look()
        if (settingsOpen) {
            settingsNav.push(LauncherSettingsPage.Apps)
        } else {
            settingsNav.reset(listOf(LauncherSettingsPage.Apps))
            settingsOpen = true
        }
    }

    /** Leaves that page, to where it was opened from. */
    fun closeChoices() {
        choices.stopPicking()
        if (!settingsNav.pop()) closeSettings()
    }

    /** Changes the settings and saves them. */
    fun changeSettings(change: (LauncherSettings) -> LauncherSettings) {
        val before = settings
        settings = change(settings)
        if (settings.iconShape != before.iconShape || settings.iconPack != before.iconPack) {
            catalog.shapeIcons(settings.iconShape)
            catalog.useIconPack(settings.iconPack)
            apps = readApps()
        }
        val inDock = if (dockShown) dockIds.take(settings.dockSize) else dockIds
        if (grid == before.grid && inDock.size == dockIds.size) return save()
        // The pages and the widgets go along with the grid.
        var newPages = pages
        if (grid != before.grid) {
            val moved = regrid(pages, widgets, before.grid, grid)
            widgets = moved.widgets
            newPages = moved.pages
        }
        // What a smaller dock has no room for goes to the pages, unless it is there already.
        for (id in dockIds.drop(inDock.size)) if (app(id)?.let { isOnHome(it) } == false) newPages = withApp(newPages, id)
        changeLayout(inDock, newPages)
    }

    /** Asks the platform to let the launcher read notifications, for the badges. */
    fun requestNotificationAccess() = catalog.requestNotificationAccess()

    /** Pulls down the system's notification shade: a swipe down on the home screen. */
    fun showNotifications() = catalog.showNotifications()

    /** Asks the platform for what locking the screen needs, from the settings. */
    fun requestLockAccess() = catalog.requestLockAccess()

    /**
     * Whether a double tap just failed to lock for want of access: a short hint says so, with
     * the way to the setting, and goes by itself after [LOCK_HINT_MILLIS].
     */
    var lockHint by state(false)
        private set

    /** Whether the hint is on the screen: [lockHint], or on its way out after it. */
    var lockHintShown by state(false)
        private set
    private var lockHintJob: Job? = null

    /**
     * A double tap on a free place of the home screen: locks the screen where the settings say
     * so and the platform allows it. Without the access it shows [lockHint] instead of doing
     * nothing: the access goes away unseen (Android stops the service when the launcher is
     * updated), and a gesture that silently stops working looks broken. A hint that goes by
     * itself does not surprise someone who tapped twice by chance as a dialog would.
     */
    fun doubleTapped() {
        if (!settings.doubleTapLock || editing || drawerOpen || kids.active) return
        lockAccess = catalog.hasLockAccess()
        if (lockAccess) {
            catalog.lockScreen()
            return
        }
        lockHint = true
        lockHintShown = true
        lockHintJob?.cancel()
        lockHintJob = launch {
            delay(LOCK_HINT_MILLIS)
            lockHint = false
            // It fades out instead of vanishing.
            delay(LOCK_HINT_FADE_MILLIS)
            lockHintShown = false
        }
    }

    /** Opens the system's page for the access the lock needs, from [lockHint]. */
    fun fixLockAccess() {
        lockHintJob?.cancel()
        lockHint = false
        lockHintShown = false
        catalog.requestLockAccess()
    }

    // -----------------------------------------------------------------------------------------
    // Widgets
    // -----------------------------------------------------------------------------------------

    /** What widget [id] is, for the place it takes; `null` for the clock and for unknown ones. */
    fun widgetInfo(id: String): WidgetInfo? = if (id == CLOCK) null else widgetHost.describe(id)

    /** Opens the settings of widget [id] (an app's widget that has some), from the edit mode. */
    fun configureWidget(id: String) {
        if (id in widgets && id != CLOCK) widgetHost.configure(id)
    }

    /** Takes the clock widget off the home screen; the settings bring it back. */
    fun removeClock() = removeWidget(CLOCK)

    /** Takes widget [id] off the home screen. The host frees it; the clock comes back from the settings. */
    fun removeWidget(id: String) {
        if (id !in widgets) return
        changeWidgets(widgets - id)
        save()
    }

    /**
     * Frees the places of the widgets that the host does not know any more: their app was
     * uninstalled or turned off. The host calls it when it hears of that.
     */
    fun dropGoneWidgets() {
        val gone = widgets.keys.filter { it != CLOCK && widgetHost.describe(it) == null }
        if (gone.isEmpty()) return
        // One under the finger would be put down again.
        if (widgetDrag?.id in gone || widgetResize?.id in gone) cancelDrag()
        changeWidgets(widgets - gone.toSet())
        save()
    }

    /**
     * Puts the clock widget back: on the first page with [WIDGET_ROWS] free rows, or on a new
     * page after the last. Shows that page.
     */
    fun addClock() {
        if (CLOCK !in widgets) addWidget(CLOCK, WIDGET_ROWS, from = 0)
    }

    /** Opens the picker of widgets, in the edit mode. */
    fun openWidgetPicker() {
        widgetProviders = widgetHost.providers().sortedWith(compareBy({ it.app.lowercase() }, { it.label.lowercase() }))
        widgetPickerApp = null
        widgetPreviews = emptyMap()
        settingsOpen = false
        editing = true
        widgetPickerOpen = true
    }

    fun closeWidgetPicker() {
        widgetPickerOpen = false
        widgetPickerApp = null
        widgetPreviews = emptyMap()
    }

    /** The apps that have widgets, in the picker's order, each with its widgets. */
    val widgetApps: List<Pair<String, List<WidgetProvider>>>
        get() = widgetProviders.groupBy { it.app }.toList()

    /**
     * Shows the widgets of [app] in the picker, with previews. Only one app's are drawn at a
     * time: an app's previews are its own layouts, which take a moment each to build.
     */
    fun openWidgetApp(app: String) {
        widgetPreviews = widgetProviders.filter { it.app == app }.associate { it.id to widgetHost.preview(it) }
        widgetPickerApp = app
        widgetAppVisits++
    }

    /** Back from one app's widgets to the list of apps. */
    fun closeWidgetApp() {
        widgetPickerApp = null
        widgetPreviews = emptyMap()
    }

    /**
     * Adds a widget of [provider] to the page shown, or the next with room. The host may ask the
     * user first; the widget comes once it is made, and not if the user said no.
     */
    fun pickWidget(provider: WidgetProvider) {
        closeWidgetPicker()
        val from = page
        widgetHost.create(provider) { id ->
            if (id != null) addWidget(id, provider, from)
        }
    }

    /**
     * Adds widget [id] of the provider [providerId], which the user picked on page [from] of a
     * launcher that Android ended while the widget's settings were open: the one that asked for
     * it in [pickWidget] is gone. A provider that is gone too takes its widget with it.
     */
    fun addMadeWidget(id: String, providerId: String, from: Int) {
        if (id in widgets) return
        val provider = widgetHost.providers().firstOrNull { it.id == providerId } ?: return widgetHost.delete(id)
        addWidget(id, provider, from)
    }

    private fun addWidget(id: String, provider: WidgetProvider, from: Int) =
        addWidget(id, provider.rows.coerceIn(1, grid.rows), from, columnsOf(provider))

    /**
     * How many columns a widget of [provider] gets: what is as wide as a page of the usual grid
     * spans a page of any, and a narrower one takes the columns it asks for.
     */
    fun columnsOf(provider: WidgetProvider): Int = if (provider.cols >= COLUMNS) grid.columns else provider.cols.coerceAtLeast(1)

    /**
     * Puts widget [id], [rows] high and [cols] wide, on page [from] or the first page after it
     * with room, from the top and the left, or on a new page after the last; shows that page.
     * A page whose free cells are elsewhere takes it too: at the top, with its apps moved aside
     * ([withWidget]), as Samsung's home screen does.
     */
    private fun addWidget(id: String, rows: Int, from: Int, cols: Int = grid.columns) {
        val order = (from.coerceIn(0, pages.lastIndex)..pages.lastIndex) + (0 until from.coerceIn(0, pages.lastIndex))
        var spot = order.firstNotNullOfOrNull { p -> firstSpot(p, rows, cols) }
        var cells: List<String?>? = null
        if (spot == null) {
            for (p in order) {
                spot = shovedSpot(p, rows, cols) ?: continue
                cells = withWidget(spot, moveWidgets = false)?.cells
                break
            }
        }
        if (spot == null) {
            pages = pages + listOf(emptyPage())
            spot = WidgetSpot(pages.lastIndex, 0, rows, 0, cols)
        }
        changeWidgets(widgets + (id to spot))
        val moved = cells
        if (moved != null) {
            val at = spot.page
            changeLayout(dockIds, pages.mapIndexed { i, p -> if (i == at) moved else p })
        }
        page = spot.page
        save()
    }

    /** The highest, then leftmost place on page [page] for a widget [rows] high and [cols] wide with its apps moved aside, or `null`. */
    private fun shovedSpot(page: Int, rows: Int, cols: Int): WidgetSpot? {
        for (row in 0..grid.rows - rows) for (col in 0..grid.columns - cols) {
            val spot = WidgetSpot(page, row, rows, col, cols)
            if (withWidget(spot, moveWidgets = false) != null) return spot
        }
        return null
    }

    /** The highest, then leftmost place on page [page] where a widget [rows] high and [cols] wide fits, or `null`. */
    private fun firstSpot(page: Int, rows: Int, cols: Int, except: String? = null): WidgetSpot? {
        for (row in 0..grid.rows - rows) for (col in 0..grid.columns - cols) {
            val spot = WidgetSpot(page, row, rows, col, cols)
            if (fitsWidget(spot, except)) return spot
        }
        return null
    }

    /** Whether the cells [spot] would cover hold no app and no widget but [except]. */
    private fun fitsWidget(spot: WidgetSpot, except: String? = null): Boolean {
        val cells = pages.getOrNull(spot.page) ?: return false
        if (!onPage(spot)) return false
        val blocked = blocked(spot.page, except)
        return cells.indices.all { !spot.covers(it, grid.columns) || (cells[it] == null && !blocked[it]) }
    }

    /** Whether [spot] lies within the grid. */
    private fun onPage(spot: WidgetSpot): Boolean =
        spot.rows >= 1 && spot.row >= 0 && spot.row <= grid.rows - spot.rows && spot.col >= 0 && spot.col <= grid.columns - spot.cols

    /**
     * Page [spot]'s cells and widgets with widget [except] at [spot]: the widgets it would cover
     * move to the nearest place that is free of widgets, and the apps under any of them move
     * aside, onward in reading order as a dropped app moves them. With [moveWidgets] false a
     * widget in the way makes it `null`, as does a spot off the page or a page without room.
     */
    private fun withWidget(spot: WidgetSpot, except: String? = null, moveWidgets: Boolean = true): Arrangement? {
        val cells = pages.getOrNull(spot.page) ?: return null
        if (!onPage(spot)) return null
        val others = widgets.filter { (id, s) -> s.page == spot.page && id != except }
        val hit = others.filter { (_, s) -> overlaps(s, spot) }
        if (hit.isNotEmpty() && !moveWidgets) return null
        // Taken: the new spot and the widgets that stay where they are.
        val taken = BooleanArray(grid.size) { spot.covers(it, grid.columns) }
        for ((id, s) in others) if (id !in hit) for (i in taken.indices) if (s.covers(i, grid.columns)) taken[i] = true
        val moved = LinkedHashMap<String, WidgetSpot>()
        for ((id, s) in hit.entries.sortedBy { it.value.row * grid.columns + it.value.col }) {
            val place = nearestFree(s, taken, grid) ?: return null
            moved[id] = place
            for (i in taken.indices) if (place.covers(i, grid.columns)) taken[i] = true
        }
        val shoved = shove(cells, taken, BooleanArray(grid.size)) ?: return null
        return Arrangement(shoved, moved)
    }

    private fun emptyPage(): List<String?> = List(grid.size) { null }

    private fun overlaps(a: WidgetSpot, b: WidgetSpot): Boolean =
        a.page == b.page && a.row < b.row + b.rows && b.row < a.row + a.rows && a.col < b.col + b.cols && b.col < a.col + a.cols

    /**
     * The widgets of page [index] as the screen shows them: while a widget is dragged, without
     * it, one that is resized in its new size, and the ones it pushes aside where they would go.
     */
    fun shownWidgets(index: Int): Map<String, WidgetSpot> {
        widgetResize?.takeIf { it.to.page == index }?.let { resize ->
            val onPage = widgets.filterValues { it.page == index } + (resize.id to resize.to)
            return onPage + withWidget(resize.to, except = resize.id)?.moved.orEmpty()
        }
        val drag = widgetDrag
        val onPage = widgets.filter { (id, spot) -> spot.page == index && id != drag?.id }
        val landing = drag?.over?.takeIf { it.page == index } ?: return onPage
        val moved = withWidget(landing, except = drag.id)?.moved ?: return onPage
        return onPage + moved
    }

    /**
     * The widgets become [new]: the host shows those and frees the ones that are gone. The
     * clock is the launcher's own.
     */
    private fun changeWidgets(new: Map<String, WidgetSpot>) {
        val gone = widgets.keys - new.keys
        widgets = new
        for (id in gone) if (id != CLOCK) widgetHost.delete(id)
        if (gone.isNotEmpty() || new.size != gone.size) widgetHost.show(new.keys - CLOCK)
    }

    /** Lifts widget [id] (the clock unless said otherwise), the finger at [at]. It would land where it was. */
    fun startWidgetDrag(at: Point, id: String = CLOCK) {
        // The kids mode shows only its tiles: nothing else of the launcher opens under it.
        if (kids.active) return
        val spot = widgets[id] ?: return
        menu = null
        editing = true
        draggedOpenPage = -1
        widgetDrag = WidgetDrag(id, at, spot)
    }

    /** Takes widget [id] by its [edge], to give it another size of at least [leastRows] by [leastCols] cells. */
    fun startWidgetResize(id: String, edge: WidgetEdge, leastRows: Int = 1, leastCols: Int = 1) {
        val spot = widgets[id] ?: return
        if (kids.active || !editing) return
        widgetResize = WidgetResize(id, edge, spot, leastRows = leastRows.coerceIn(1, spot.rows), leastCols = leastCols.coerceIn(1, spot.cols))
    }

    /**
     * The edge that [startWidgetResize] took is [cells] cells to the right of where it was, or
     * below it (less than 0: to the left, or above). The widget takes that size, or the nearest
     * one that the page has room for: apps and other widgets move aside as for a dragged one.
     * Returns whether its size changed.
     */
    fun resizeWidget(cells: Int): Boolean {
        val resize = widgetResize ?: return false
        val from = resize.from
        // Towards the size it had, which fits.
        val step = if (cells > 0) -1 else 1
        var by = cells
        while (by != 0) {
            val spot = resized(resize, by)
            if (spot == from || withWidget(spot, except = resize.id) != null) break
            by += step
        }
        val to = resized(resize, by)
        if (to == resize.to) return false
        widgetResize = resize.copy(to = to)
        return true
    }

    /** What the widget of [resize] covers with its edge [by] cells further right or down, within the page and its least size. */
    private fun resized(resize: WidgetResize, by: Int): WidgetSpot {
        val from = resize.from
        return when (resize.edge) {
            WidgetEdge.Right -> from.copy(cols = (from.cols + by).coerceIn(resize.leastCols, grid.columns - from.col))
            WidgetEdge.Bottom -> from.copy(rows = (from.rows + by).coerceIn(resize.leastRows, grid.rows - from.row))
            WidgetEdge.Left -> {
                val col = (from.col + by).coerceIn(0, from.col + from.cols - resize.leastCols)
                from.copy(col = col, cols = from.col + from.cols - col)
            }
            WidgetEdge.Top -> {
                val row = (from.row + by).coerceIn(0, from.row + from.rows - resize.leastRows)
                from.copy(row = row, rows = from.row + from.rows - row)
            }
        }
    }

    /**
     * Where the dragged widget lands with the finger over cell [index] of page [page]: the band
     * of rows that starts at the finger's row, or the one that ends there, and for a narrow
     * widget the columns that start at the finger's, or end there. Apps there move aside
     * ([withWidget]), and so do widgets, to the nearest free place; `null` if the page has no
     * room for them.
     */
    private fun widgetSpotAt(drag: WidgetDrag, page: Int, index: Int): WidgetSpot? {
        val spot = widgets[drag.id] ?: return null
        val row = (index / grid.columns).coerceAtMost(grid.rows - spot.rows)
        val col = (index % grid.columns).coerceAtMost(grid.columns - spot.cols)
        for (r in listOf(row, row - spot.rows + 1).distinct()) {
            for (c in listOf(col, col - spot.cols + 1).distinct()) {
                val candidate = WidgetSpot(page, r, spot.rows, c, spot.cols)
                if (withWidget(candidate, except = drag.id) != null) return candidate
            }
        }
        return null
    }

    /** How many apps and folders, and how many widgets, page [index] holds: what removing it takes away. */
    fun pageContents(index: Int): Pair<Int, Int> {
        val apps = pages.getOrNull(index)?.count { it != null } ?: 0
        return apps to widgets.values.count { it.page == index }
    }

    /** Adds an empty page after the last one and shows it; it stays until it is removed. */
    fun addPage() {
        changeLayout(dockIds, pages + listOf(emptyPage()))
        page = pages.lastIndex
    }

    /**
     * Removes page [removed] (the one shown unless said), with its apps (they stay in the
     * drawer) and its widgets. The last page stays, emptied. The edit mode's button asks first
     * ([askRemoval] with [Removal.Page]): the page's apps and widgets would be gone at a touch.
     */
    fun removePage(removed: Int = page) {
        if (removed !in pages.indices) return
        val rest = pages.filterIndexed { i, _ -> i != removed }.ifEmpty { listOf(emptyPage()) }
        changeWidgets(
            widgets.filterValues { it.page != removed }
                .mapValues { (_, spot) -> if (spot.page > removed) spot.copy(page = spot.page - 1) else spot },
        )
        changeLayout(dockIds, rest)
        page = removed.coerceAtMost(rest.lastIndex)
    }

    /** Opens the system's wallpaper picker. */
    fun pickWallpaper() = catalog.pickWallpaper()

    // What the wallpaper was told last: it hears of a change, not of every frame.
    private var wallpaperPosition = Float.NaN
    private var wallpaperPages = 0
    private var wallpaperCover = Float.NaN

    /**
     * Told by the view where it has drawn the home screen's pages: [position] in pages from the
     * first, of [count] ([WallpaperHost.pagesAt]). The model's [page] is where they are going;
     * a wallpaper moves with where they are.
     */
    fun pagesShownAt(position: Float, count: Int) {
        val host = wallpaperHost ?: return
        if (position == wallpaperPosition && count == wallpaperPages) return
        wallpaperPosition = position
        wallpaperPages = count
        host.pagesAt(position, count)
    }

    /** Told by the view how far it has drawn the drawer over the wallpaper, from 0 to 1 ([WallpaperHost.covered]). */
    fun wallpaperCoveredBy(amount: Float) {
        val host = wallpaperHost ?: return
        val cover = amount.coerceIn(0f, 1f)
        if (cover == wallpaperCover) return
        wallpaperCover = cover
        host.covered(cover)
    }

    /** A tap at [at] on a free place of the home screen, which a live wallpaper may answer. */
    fun tappedFreePlace(at: Point) {
        wallpaperHost?.tapped(at)
    }

    /** An app or a widget landed on the home screen at [at]. */
    fun droppedAt(at: Point) {
        wallpaperHost?.dropped(at)
    }

    // -----------------------------------------------------------------------------------------
    // Dragging
    // -----------------------------------------------------------------------------------------

    /**
     * Lifts [app] from where it is ([source]) with the finger at [at]. It would land where it
     * was until the finger reaches another place. From the drawer, the drawer closes and the
     * app is carried onto the home screen.
     */
    fun startDrag(app: LauncherApp, source: DragSource, at: Point) {
        // The kids mode shows only its tiles: nothing else of the launcher opens under it.
        if (kids.active) return
        menu = null
        // In the user's order the app moves about the drawer, which stays; otherwise it closes
        // at once, without gliding: the places under the finger must take the app now.
        val inDrawer = source == DragSource.Drawer && arranging && drawerOpen
        if (source == DragSource.Drawer && !inDrawer) {
            drawerJob?.cancel()
            drawerOpen = false
            drawerMoving = false
            query = ""
        }
        // Out of a folder: it closes, and the app leaves it where it lands.
        letFolderGo()
        val home = pages.indexOfFirst { app.id in it }
        val origin = when {
            // An app out of one of the drawer's folders has no place there yet, and goes back.
            inDrawer -> drawerOrder().indexOfFirst { idOf(it) == app.id }.takeIf { it >= 0 }?.let { DropSlot.Drawer(it) }
            source == DragSource.Dock && app.id in dockIds -> DropSlot.Dock(dockIds.indexOf(app.id))
            source == DragSource.Home && home >= 0 -> {
                page = home
                DropSlot.Page(home, pages[home].indexOf(app.id))
            }
            else -> null
        }
        draggedOpenPage = -1
        dragInDrawer = inDrawer
        drawerGap = (origin as? DropSlot.Drawer)?.index ?: -1
        drag = AppDrag(app, source, at, origin, !isFolder(app.id) && catalog.canUninstall(app))
    }

    /**
     * The app moved about the drawer goes onto the home screen instead: the drawer closes under
     * it, at once, and the drag goes on there as one out of the drawer does.
     */
    fun carryHome() {
        val current = drag ?: return
        // The drawer's folders are its own.
        if (!dragInDrawer || isFolder(current.app.id)) return
        drawerJob?.cancel()
        drawerOpen = false
        drawerMoving = false
        query = ""
        dragInDrawer = false
        drag = current.copy(over = null)
    }

    /**
     * Shows the drawer's page in [direction] (-1 or 1) while an app is moved about the drawer and
     * rests at the screen's side; [count] is how many pages the view made.
     */
    fun dragToDrawerPage(direction: Int, count: Int) {
        if (!dragInDrawer) return
        // From the page shown, which is the last one when there are fewer than there were.
        val target = drawerPage.coerceIn(0, (count - 1).coerceAtLeast(0)) + direction
        if (target in 0 until count) drawerPage = target
    }

    /** The finger moved to [at] while dragging. */
    fun dragTo(at: Point) {
        drag = drag?.copy(at = at)
        widgetDrag = widgetDrag?.copy(at = at)
    }

    /**
     * The dragged app is over [slot]: it would land there, in a place that has room. A page
     * without a free cell, or a full dock, takes it nowhere.
     */
    fun dragOver(slot: DropSlot) {
        widgetDrag?.let { widget ->
            widgetDrag = when (slot) {
                is DropSlot.Page -> widget.copy(over = widgetSpotAt(widget, slot.page, slot.index), removing = false)
                DropSlot.Remove -> widget.copy(over = null, removing = true)
                else -> widget.copy(over = null, removing = false)
            }
        }
        val current = drag ?: return
        val over = fit(slot, current.app.id)
        if (over is DropSlot.Drawer) drawerGap = over.index
        drag = current.copy(over = over)
    }

    /** The dragged app left [slot]: lifted there it would go back. */
    fun dragOut(slot: DropSlot) {
        widgetDrag?.let { widget ->
            val left = when (slot) {
                is DropSlot.Page -> widget.over != null && widget.over == widgetSpotAt(widget, slot.page, slot.index)
                DropSlot.Remove -> widget.removing
                else -> false
            }
            if (left) widgetDrag = widget.copy(over = null, removing = false)
        }
        val current = drag ?: return
        // Between the drawer's cells the app keeps its place: it lands where it was shown last.
        if (slot is DropSlot.Drawer) return
        // Off the icon it was over it has the place again that it came from.
        val back = if (slot is DropSlot.DrawerFolder && drawerGap >= 0) DropSlot.Drawer(drawerGap) else null
        if (current.over != null && current.over == fit(slot, current.app.id)) drag = current.copy(over = back)
    }

    /**
     * Shows the page in [direction] (-1 or 1) while an app or a widget is dragged to the
     * screen's edge. Past the last page a new one appears, unless the last holds nothing but
     * what is dragged; it goes again if that lands elsewhere. Where it would land is the cell
     * under the finger, which the view reports once the page is there.
     */
    fun dragToPage(direction: Int) {
        val current = drag
        val widget = widgetDrag
        if (current == null && widget == null) return
        val target = page + direction
        if (target < 0) return
        if (target > pages.lastIndex) {
            val lastIsEmpty = pages.last().all { it == null || it == current?.app?.id } &&
                widgets.none { (id, spot) -> spot.page == pages.lastIndex && id != widget?.id }
            if (lastIsEmpty) return
            changeLayout(dockIds, pages + listOf(emptyPage()), save = false)
            draggedOpenPage = target
        }
        page = target
        if (current != null) drag = current.copy(over = null)
        if (widget != null) widgetDrag = widget.copy(over = null, removing = false)
    }

    /** Lifts the finger: the app lands where [AppDrag.over] says, or goes back. */
    fun drop() {
        widgetResize?.let { resize ->
            widgetResize = null
            val landed = withWidget(resize.to, except = resize.id)
            if (resize.to == resize.from || landed == null) return
            changeWidgets(widgets + landed.moved + (resize.id to resize.to))
            changeLayout(dockIds, pages.mapIndexed { i, p -> if (i == resize.to.page) landed.cells else p })
            return
        }
        widgetDrag?.let { widget ->
            widgetDrag = null
            when {
                widget.removing -> changeWidgets(widgets - widget.id)
                widget.over != null -> {
                    val landed = withWidget(widget.over, except = widget.id)
                    if (landed != null) {
                        changeWidgets(widgets + landed.moved + (widget.id to widget.over))
                        changeLayout(dockIds, withoutDraggedOpenPage(pages.mapIndexed { i, p -> if (i == widget.over.page) landed.cells else p }))
                        page = widget.over.page
                        return
                    }
                }
            }
            changeLayout(dockIds, withoutDraggedOpenPage(pages))
            return
        }
        val current = drag ?: return
        val inDrawer = dragInDrawer
        drag = null
        dragInDrawer = false
        val id = current.app.id
        if (inDrawer && current.over != null && current.over != DropSlot.Uninstall) return dropInDrawer(id, current.over)
        val off = pages.map { withoutApp(it, id) }
        // The app leaves the folder it came out of, wherever it lands (not when it goes back).
        val offFolders = foldersWithout(id)
        // The dock stands apart: its copy leaves only when the app is dragged out of the dock,
        // and the copy on the pages or in a folder only when that one is dragged (or the app
        // comes from the drawer to a page or folder, where it may be once).
        val dock = if (current.source == DragSource.Dock) dockIds - id else dockIds
        when (val over = current.over) {
            is DropSlot.Page -> {
                val placed = off.getOrNull(over.page)?.let { place(it, over.index, id, blocked(over.page)) }
                if (placed != null) {
                    val newPages = off.mapIndexed { i, cells -> if (i == over.page) placed else cells }
                    changeLayout(dock, withoutDraggedOpenPage(newPages), folders = offFolders)
                    page = over.page.coerceAtMost(pages.lastIndex)
                } else {
                    changeLayout(dockIds, withoutDraggedOpenPage(pages))
                }
            }
            is DropSlot.Folder -> {
                val target = off.getOrNull(over.page)?.getOrNull(over.index)
                val folder = target?.let { offFolders[it] }
                when {
                    target == null -> changeLayout(dockIds, withoutDraggedOpenPage(pages))
                    folder != null -> changeLayout(
                        dock, withoutDraggedOpenPage(off),
                        folders = offFolders + (target to folder.copy(apps = folder.apps + id)),
                    )
                    else -> {
                        val made = LauncherFolder(newFolderId(), DEFAULT_FOLDER_NAME, listOf(target, id))
                        val newPages = off.mapIndexed { i, cells ->
                            if (i == over.page) cells.toMutableList().apply { set(over.index, made.id) } else cells
                        }
                        changeLayout(dock, withoutDraggedOpenPage(newPages), folders = offFolders + (made.id to made))
                    }
                }
                page = over.page.coerceAtMost(pages.lastIndex)
            }
            is DropSlot.Dock -> {
                val newDock = (dockIds - id).toMutableList().apply { add(over.index.coerceAtMost(size), id) }
                // From a page or a folder the app moves into the dock; from the drawer a copy
                // goes there and the one on the home screen stays.
                if (current.source == DragSource.Home || current.source == DragSource.Folder) {
                    changeLayout(newDock, withoutDraggedOpenPage(off), folders = offFolders)
                } else {
                    changeLayout(newDock, withoutDraggedOpenPage(pages))
                }
            }
            DropSlot.Remove -> if (current.source == DragSource.Dock) {
                changeLayout(dockIds - id, withoutDraggedOpenPage(pages))
            } else if (current.source != DragSource.Drawer) {
                changeLayout(dockIds, withoutDraggedOpenPage(off), folders = offFolders)
            } else {
                changeLayout(dockIds, withoutDraggedOpenPage(pages))
            }
            DropSlot.Uninstall -> {
                changeLayout(dockIds, withoutDraggedOpenPage(pages))
                catalog.uninstall(current.app)
            }
            // The drawer's places take only what is moved about it, which landed above.
            is DropSlot.Drawer, is DropSlot.DrawerFolder, null -> changeLayout(dockIds, withoutDraggedOpenPage(pages))
        }
    }

    /** Puts the dragged app back where it was, as back does. */
    fun cancelDrag() {
        widgetResize = null
        if (drag == null && widgetDrag == null) return
        drag = null
        dragInDrawer = false
        widgetDrag = null
        changeLayout(dockIds, withoutDraggedOpenPage(pages))
    }

    /** [slot] as the drop would use it: within the place, or `null` where it has no room. */
    private fun fit(slot: DropSlot, id: String): DropSlot? = when (slot) {
        is DropSlot.Page -> {
            val cells = pages.getOrNull(slot.page)
            val index = slot.index.coerceIn(0, grid.size - 1)
            if (cells == null || blocked(slot.page)[index] || firstFree(slot.page, withoutApp(cells, id)) < 0) null
            else DropSlot.Page(slot.page, index)
        }
        is DropSlot.Dock -> {
            val count = dockIds.count { it != id }
            if (count >= settings.dockSize || id in folders) null else DropSlot.Dock(slot.index.coerceIn(0, count))
        }
        is DropSlot.Folder -> {
            // An app onto another app or a folder; a folder goes into nothing, and an app back
            // into its own folder is no change.
            val target = pages.getOrNull(slot.page)?.getOrNull(slot.index)
            when {
                target == null || target == id || id in folders -> null
                folders[target]?.apps?.contains(id) == true -> null
                else -> slot
            }
        }
        is DropSlot.Drawer -> if (!dragInDrawer) null else {
            DropSlot.Drawer(slot.index.coerceIn(0, drawerOrder(without = id).size))
        }
        // As on a page: a folder goes into nothing, and an app back into its own is no change.
        is DropSlot.DrawerFolder -> slot.takeIf {
            dragInDrawer && slot.id != id && !isFolder(id) && drawerFolders[slot.id]?.apps?.contains(id) != true
        }
        DropSlot.Remove, DropSlot.Uninstall -> slot
    }

    /** [pages] without the page a drag added at the side, if nothing landed there. */
    private fun withoutDraggedOpenPage(pages: List<List<String?>>): List<List<String?>> {
        val added = draggedOpenPage
        draggedOpenPage = -1
        if (added !in pages.indices || pages[added].any { it != null } || widgets.values.any { it.page == added }) return pages
        return pages.filterIndexed { i, _ -> i != added }
    }

    private fun changeLayout(
        dock: List<String>,
        pages: List<List<String?>>,
        save: Boolean = true,
        folders: Map<String, LauncherFolder> = this.folders,
    ) {
        val (tidyPages, tidyFolders) = tidy(pages, folders)
        val before = placedPins(dockIds, this.pages, this.folders)
        val after = placedPins(dock, tidyPages, tidyFolders)
        dockIds = dock
        this.folders = tidyFolders
        this.pages = tidyPages
        if (openFolder?.let { isFolder(it) } == false) letFolderGo()
        page = page.coerceIn(0, tidyPages.lastIndex)
        if (save) save()
        for (id in before) if (id !in after) app(id)?.let { catalog.unpin(it) }
    }

    /** The ids of the pins in [dock], on [pages] and in [folders]. */
    private fun placedPins(dock: List<String>, pages: List<List<String?>>, folders: Map<String, LauncherFolder>): Set<String> {
        val placed = HashSet<String>()
        for (id in dock) if (isPin(id)) placed.add(id)
        for (page in pages) for (id in page) if (id != null && isPin(id)) placed.add(id)
        for (folder in folders.values) for (id in folder.apps) if (isPin(id)) placed.add(id)
        return placed
    }

    /**
     * [pages] and [folders] with every folder of fewer than two apps turned back into its app,
     * or into a free cell, and the folders that no cell holds forgotten (their apps stay in the
     * drawer).
     */
    private fun tidy(
        pages: List<List<String?>>,
        folders: Map<String, LauncherFolder>,
    ): Pair<List<List<String?>>, Map<String, LauncherFolder>> {
        val kept = LinkedHashMap<String, LauncherFolder>()
        val tidyPages = pages.map { cells ->
            cells.map { id ->
                val folder = id?.let { folders[it] }
                when {
                    folder == null -> id
                    folder.apps.isEmpty() -> null
                    folder.apps.size == 1 -> folder.apps[0]
                    else -> {
                        kept[folder.id] = folder
                        id
                    }
                }
            }
        }
        return tidyPages to kept
    }

    // Whether what the store held before this model first saved has been looked at.
    private var lookedBeforeSaving = false

    private fun save() {
        if (!lookedBeforeSaving) {
            lookedBeforeSaving = true
            keepOtherVersion()
        }
        store.save(LauncherLayout(dockIds, pages, widgets, settings.toMap(), folders.values.toList(), launches, drawerIds, drawerFolders.values.toList(), kids.saved, guide.due, choices.chosen, choices.before, looks, commands?.saved ?: otherCommands).write())
    }

    // The first save writes over what an older or a newer launcher left, or over a text this one
    // cannot read: a copy of it stays in the store, so that nothing it held is lost for good.
    private fun keepOtherVersion() {
        val before = store.load()?.takeIf { it.isNotBlank() } ?: return
        val version = LauncherLayout.versionOf(before)
        when {
            version == null || LauncherLayout.parse(before) == null -> store.keep("unreadable", before)
            version != LauncherLayout.VERSION -> store.keep("v$version", before)
        }
    }

    private fun app(id: String): LauncherApp? = when {
        !isPin(id) -> apps.firstOrNull { it.id == id } ?: absentApp(id)
        else -> pins.firstOrNull { it.id == id } ?: if (pinsKnown) null else LauncherApp(id, label = "Shortcut", hue = 0f)
    }

    private fun absentApp(id: String): LauncherApp? {
        if (id !in absent) absent[id] = if (catalog.isAbsent(id)) LauncherApp(id, label = looks[id]?.name ?: "On the SD card", hue = 0f) else null
        return absent[id]
    }

    /** The saved dock if there is one, else [fallback], else the first apps; without uninstalled apps. */
    private fun initialDock(fallback: List<String>): List<String> {
        val ids = LauncherLayout.parse(store.load())?.dock ?: fallback.ifEmpty { apps.take(DOCK_SIZE).map { it.id } }
        // A hidden dock still has its apps, however many they were.
        val size = if (settings.dockSize > 0) settings.dockSize else MAX_DOCK_SIZE
        return ids.filter { id -> app(id) != null }.distinct().take(size)
    }

    /** The drawer's saved folders that its order has, each app in the first that names it. */
    private fun initialDrawerFolders(): Map<String, LauncherFolder> {
        val seen = HashSet<String>()
        return LauncherLayout.parse(store.load())?.drawerFolders.orEmpty()
            .filter { it.id.startsWith(DRAWER_FOLDER) && it.id in drawerIds }
            .associate { folder -> folder.id to folder.copy(apps = folder.apps.filter { app(it) != null && seen.add(it) }) }
            .filterValues { it.apps.isNotEmpty() }
    }

    /** The saved folders, with their installed apps that are not in another folder (the dock may hold them too). */
    private fun initialFolders(): Map<String, LauncherFolder> {
        val seen = HashSet<String>()
        return LauncherLayout.parse(store.load())?.folders.orEmpty()
            .filter { it.id.startsWith(FOLDER) }
            .associate { folder -> folder.id to folder.copy(apps = folder.apps.filter { app(it) != null && seen.add(it) }) }
    }

    /**
     * The saved pages if there are some, else the catalog's first page, each as large as the [grid];
     * uninstalled apps, apps in a folder and an app's second place leave their cells free (one
     * in the dock may be on a page too). A folder left with one app is that app again.
     */
    private fun initialPages(): List<List<String?>> {
        // A new home screen has the clock widget at the top of its first page and the apps below.
        val saved = LauncherLayout.parse(store.load())?.pages
            ?: (List<String?>(WIDGET_ROWS * grid.columns) { null } + catalog.defaultHome()).chunked(grid.size)
        val seen = HashSet<String>()
        for (folder in folders.values) seen.addAll(folder.apps)
        val pages = saved.map { page ->
            List(grid.size) { i -> page.getOrNull(i)?.takeIf { id -> (app(id) != null || id in folders) && seen.add(id) } }
        }
        val (tidyPages, tidyFolders) = tidy(pages.ifEmpty { listOf(emptyPage()) }, folders)
        folders = tidyFolders
        return tidyPages
    }

    /**
     * The saved widgets that still fit where they were and that the host still knows; the host
     * frees the others. The clock goes to the first page with room if it does not fit, and a
     * layout from before widgets, when the clock stood above the pages, puts it there too.
     */
    private fun initialWidgets(): Map<String, WidgetSpot> {
        // Read while `widgets` is not set yet: what fits is checked against those taken so far.
        val saved = LauncherLayout.parse(store.load())?.widgets
        val taken = LinkedHashMap<String, WidgetSpot>()
        fun fits(spot: WidgetSpot): Boolean {
            val cells = pages.getOrNull(spot.page) ?: return false
            if (!onPage(spot)) return false
            return cells.indices.all { i ->
                !spot.covers(i, grid.columns) || (cells[i] == null && taken.values.none { it.page == spot.page && it.covers(i, grid.columns) })
            }
        }
        for ((id, spot) in saved.orEmpty()) {
            when {
                id != CLOCK && widgetHost.describe(id) == null -> {}
                fits(spot) -> taken[id] = spot
                id != CLOCK -> widgetHost.delete(id)
            }
        }
        if (saved == null || (CLOCK in saved && CLOCK !in taken)) {
            val spot = pages.indices.firstNotNullOfOrNull { p ->
                (0..grid.rows - WIDGET_ROWS).map { WidgetSpot(p, it, cols = grid.columns) }.firstOrNull { fits(it) }
            } ?: run {
                pages = pages + listOf(emptyPage())
                WidgetSpot(pages.lastIndex, 0, cols = grid.columns)
            }
            taken[CLOCK] = spot
        }
        widgetHost.show(taken.keys - CLOCK)
        return taken
    }

    companion object {
        /** How many apps the dock takes, unless the settings say something else. */
        const val DOCK_SIZE = 5

        /** The most apps the settings let the dock take: seven icons still tell apart on a small phone. */
        const val MAX_DOCK_SIZE = 7

        /** How long the hint of a double tap that could not lock stays. */
        const val LOCK_HINT_MILLIS = 4_000L

        /** How long the hint takes to fade in and out. */
        const val LOCK_HINT_FADE_MILLIS = 180L

        /** How long a closed folder takes to glide out. */
        const val FOLDER_OUT_MILLIS = 120L

        /** The columns of a home page in the usual grid ([HomeGrid.FourByFive]): how wide widgets count a page. */
        const val COLUMNS = 4

        /** The rows of a home page in the usual grid. */
        const val ROWS = 5

        /** How many apps a home page holds in the usual grid. */
        const val PAGE_SIZE = COLUMNS * ROWS

        /** How many shortcuts an app's menu lists, as Android's own launcher does. */
        const val MAX_SHORTCUTS = 4

        /** How many contacts the search lists at most. */
        const val MAX_CONTACT_RESULTS = 3

        private const val READ_CONTACTS = "android.permission.READ_CONTACTS"

        /** How many settings pages the search lists at most. */
        const val MAX_SETTINGS_RESULTS = 3

        // Often enough to watch a battery warm up, and a few reads a search.
        const val VALUES_MILLIS = 3000L

        /** How many rows of a page the clock widget spans. */
        const val WIDGET_ROWS = 2

        /** Takes a page into place, from a finger's speed or from rest (H12). */
        val PAGE_SPRING = Spring(370)

        /** How long the drawer takes to glide in or out. */
        const val DRAWER_MILLIS = 320

        /** Takes the drawer in or out. */
        val DRAWER_SPRING = Spring(DRAWER_MILLIS)

        // When it has arrived even if the finger let go of it on the way back.
        private const val DRAWER_REST_MILLIS = DRAWER_MILLIS + 80L

        /** How long the drawer stays after an app was started from it, where nothing covers it. */
        const val LEAVE_MILLIS = 500L

        /**
         * How long after the launcher came back a press that starts is no long press: an
         * unlocking finger lands well within it, a deliberate press after looking at the home
         * screen well after.
         */
        const val ARRIVE_MILLIS = 600L

        /** The id of the launcher's own clock widget. */
        const val CLOCK = "clock"

        /** The key of the platform view that shows widget [id] (K2). */
        fun widgetKey(id: String): String = "widget:$id"

        private const val FOLDER = "folder:"
        private const val DRAWER_FOLDER = "drawer-folder:"

        /** How the ids of pinned shortcuts start ([AppCatalog.pinnedShortcuts]); no app's or folder's does. */
        const val PIN = "pin:"

        private const val MAX_PICTURE_BYTES = 64L * 1024 * 1024

        /** What a new folder is called until the user names it. */
        const val DEFAULT_FOLDER_NAME = "Folder"

        // Stands for the dragged app in pageCells; ids never contain spaces.
        private const val LANDING = " landing"

        private fun withoutApp(cells: List<String?>, id: String) = cells.map { if (it == id) null else it }

        /**
         * [cells] with [id] in cell [at]. An app already there moves on, with the ones after it,
         * up to the next free cell; with none after it, the ones before it move back. `null`
         * when no cell is free.
         */
        /**
         * [cells] with the apps under [spot] moved out: each goes on in reading order and pushes
         * the apps after it along, as far as the next free cell (cells under [blocked] are
         * skipped); what finds none there takes the free cells before the widget, from its end.
         * `null` if the page has too few free cells.
         */
        internal fun shove(cells: List<String?>, spot: WidgetSpot, blocked: BooleanArray, columns: Int = COLUMNS): List<String?>? =
            shove(cells, BooleanArray(cells.size) { spot.covers(it, columns) }, blocked)

        /** [shove] with the cells to empty given one by one: the cells of several widgets. */
        internal fun shove(cells: List<String?>, covered: BooleanArray, blocked: BooleanArray): List<String?>? {
            val result = cells.toMutableList()
            val moving = ArrayDeque<String>()
            for (i in result.indices) {
                if (blocked[i]) continue
                if (covered[i]) {
                    result[i]?.let { moving.addLast(it) }
                    result[i] = null
                    continue
                }
                if (moving.isEmpty()) continue
                val here = result[i]
                result[i] = moving.removeFirst()
                if (here != null) moving.addLast(here)
            }
            // Left over at the page's end: back into the gaps before, the nearest first, so the
            // order stays as it was.
            for (i in result.indices.reversed()) {
                if (moving.isEmpty()) break
                if (blocked[i] || covered[i] || result[i] != null) continue
                // Everything between this gap and the end moves one back to keep the order.
                var j = i
                var k = i + 1
                while (k < result.size) {
                    if (!blocked[k] && !covered[k]) {
                        result[j] = result[k]
                        j = k
                    }
                    k++
                }
                result[j] = moving.removeFirst()
            }
            return if (moving.isEmpty()) result else null
        }

        private fun place(cells: List<String?>, at: Int, id: String, blocked: BooleanArray): List<String?>? {
            if (blocked[at]) return null
            val result = cells.toMutableList()
            // The cells apps may move through, in reading order: the widget's are skipped.
            val open = result.indices.filter { !blocked[it] }
            val k = open.indexOf(at)
            if (result[at] != null) {
                val after = (k + 1 until open.size).firstOrNull { result[open[it]] == null }
                val before = (k - 1 downTo 0).firstOrNull { result[open[it]] == null }
                when {
                    after != null -> for (j in after downTo k + 1) result[open[j]] = result[open[j - 1]]
                    before != null -> for (j in before until k) result[open[j]] = result[open[j + 1]]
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
 * what was launched. With [suite], kpui's apps are installed beside the phone's own, as after
 * downloading them all, and the user can choose between the two ([AppChoices]).
 */
class SampleCatalog(private val suite: Boolean = false) : AppCatalog {
    /** The ids of the apps launched so far, oldest first; a shortcut as `app#shortcut`. */
    val launched = ArrayList<String>()

    /** The ids of the apps that are on a memory card which is not in the phone. */
    var onMissingCard: Set<String> = emptySet()

    /** The ids of the apps the user asked to uninstall. */
    val uninstalled = ArrayList<String>()

    /** The labels of the apps that a work profile has too; there is none while this is empty. */
    var workLabels: List<String> = emptyList()

    override fun apps(): List<LauncherApp> = installed().filter { it.id !in onMissingCard }

    override fun isAbsent(id: String): Boolean = id in onMissingCard

    private fun installed(): List<LauncherApp> = sampleLabels.map { label ->
        LauncherApp(id = idOf(label), label = label, hue = hueOf(label), icon = icons[idOf(label)], sign = sampleSigns[label]?.second)
    } + kpuiApps.filter { it.id != kpuiId(AppJob.Home) && it.id != kpuiId(AppJob.Keyboard) } + workLabels.map { label ->
        LauncherApp(id = idOf(label) + WORK, label = label, hue = hueOf(label), icon = icons[idOf(label)], isWork = true, sign = sampleSigns[label]?.second)
    }

    private fun hueOf(label: String): Float = sampleSigns[label]?.first ?: ((sampleLabels.indexOf(label) * 47f) % 360f)

    /** The pictures of the apps by id, where the host has some; without one an app shows its initials. */
    var icons: Map<String, Image> = emptyMap()

    /** The jobs whose app of kpui's is not installed, for the tests and the pictures. */
    var missing: Set<AppJob> = emptySet()

    /** What the made-up system lets do each job that it decides. */
    val systemChoices: MutableMap<AppJob, String> =
        AppJob.entries.filter { it.decider == JobDecider.System }.associateWithTo(HashMap()) { phoneId(it) }

    private fun kpuiId(job: AppJob) = "kpui.${job.name.lowercase()}"

    private fun phoneId(job: AppJob) = idOf(phoneLabels[job] ?: job.title)

    private val kpuiApps: List<LauncherApp>
        get() = if (!suite) emptyList() else AppJob.entries.filter { it !in missing }.map { job ->
            LauncherApp(kpuiId(job), "kpui " + (if (job == AppJob.Home) "Launcher" else job.title), hue = 140f, icon = icons[kpuiId(job)])
        }

    override fun appsFor(job: AppJob): List<LauncherApp> {
        if (!suite) return emptyList()
        // The phone's own launcher and keyboard have no icon among the apps.
        val phones = apps().firstOrNull { it.id == phoneId(job) } ?: LauncherApp(phoneId(job), phoneLabels[job] ?: job.title, hue = job.ordinal * 47f % 360f, icon = icons[phoneId(job)])
        return listOf(phones) + kpuiApps.filter { it.id == kpuiId(job) }
    }

    override fun isKpui(app: LauncherApp): Boolean = app.id.startsWith("kpui.")

    override fun systemChoice(job: AppJob): String? = systemChoices[job]

    override fun canAskFor(job: AppJob, app: LauncherApp): Boolean = isKpui(app)

    override fun openSystemChoice(job: AppJob) {
        launched.add("choose:${job.name}")
    }

    /** What [chose] was told last. */
    var told: Map<String, String> = emptyMap()

    override fun chose(apps: Map<String, String>) {
        told = apps
    }

    override fun canGet(job: AppJob): Boolean = suite

    override fun get(job: AppJob) {
        launched.add("get:${job.name}")
    }

    private var paused = false

    override fun workPaused(): Boolean? = if (workLabels.isEmpty()) null else paused

    override fun pauseWork(paused: Boolean) {
        this.paused = paused
    }

    // The app's own, whatever the user calls it.
    private fun labelOf(app: LauncherApp) = sampleLabels.firstOrNull { idOf(it) == app.id.removeSuffix(WORK) }

    private fun idOf(label: String) = "sample.${label.lowercase().replace(' ', '.')}"

    override fun launch(app: LauncherApp, from: Rect?) {
        launched.add(app.id)
    }

    private var bar = false

    override fun statusBar(): Boolean = bar

    override fun setStatusBar(on: Boolean) {
        bar = on
    }

    override fun settingsPages(): List<SettingsPage> = listOf(
        SettingsPage("wifi", "Wi-Fi", listOf("WLAN", "Network")),
        SettingsPage("bluetooth", "Bluetooth"),
        SettingsPage("display", "Display", listOf("Brightness", "Dark mode")),
        SettingsPage("sound", "Sound", listOf("Volume", "Ringtone")),
        SettingsPage("battery", "Battery"),
    )

    override suspend fun deviceValues(): List<DeviceValue> = listOf(
        DeviceValue("IP address", "192.168.178.24", listOf("Network", "Wi-Fi")),
        DeviceValue("Battery temperature", "31.4 °C"),
        DeviceValue("Free memory", "3.4 of 7.6 GB", listOf("RAM")),
    )

    override fun openSettings(page: SettingsPage) {
        launched.add("settings:${page.id}")
    }

    override fun searchWeb(query: String, engine: SearchEngine) {
        launched.add("web:${engine.address(query) ?: query}")
    }

    override fun showContact(contact: Contact) {
        launched.add("contact:${contact.id}")
    }

    /** Whether this is the home app; the tests and the desktop say yes. */
    var homeApp = true

    override fun isHomeApp(): Boolean = homeApp

    override fun requestHomeApp() {
        launched.add("home-app")
    }

    /** Whether the user allowed the badges; the tests and the desktop say yes. */
    var notificationAccess = true

    override fun hasNotificationAccess(): Boolean = notificationAccess

    override fun requestNotificationAccess() {
        launched.add("notification-access")
    }

    override fun showNotifications() {
        launched.add("notifications")
    }

    /** Whether the user turned on what locking the screen needs; the tests and the desktop say yes. */
    var lockAccess = true

    override fun hasLockAccess(): Boolean = lockAccess

    override fun requestLockAccess() {
        launched.add("lock-access")
    }

    override fun lockScreen() {
        launched.add("lock")
    }

    override fun defaultDock(): List<String> =
        listOf("Phone", "Messages", "Browser", "Camera", "Music").map { idOf(it) }

    override fun shortcuts(app: LauncherApp): List<AppShortcut> =
        sampleShortcuts[labelOf(app)].orEmpty().map { AppShortcut(it.lowercase().replace(' ', '-'), it) }

    override fun startShortcut(app: LauncherApp, shortcut: AppShortcut) {
        launched.add("${app.id}#${shortcut.id}")
    }

    // The phone's own apps stay, as on a phone.
    override fun canUninstall(app: LauncherApp): Boolean = labelOf(app) !in systemLabels

    override fun uninstall(app: LauncherApp) {
        uninstalled.add(app.id)
    }

    override fun showClock(app: LauncherApp?) {
        launched.add(if (app == null) "clock" else "clock:${app.id}")
    }

    override fun showCalendar(app: LauncherApp?) {
        launched.add(if (app == null) "calendar" else "calendar:${app.id}")
    }

    override fun pickWallpaper() {
        launched.add("wallpaper")
    }

    override fun defaultHome(): List<String> =
        listOf("Mail", "Calendar", "Maps", "Notes", "Weather", "Gallery", "Clock", "Settings").map { idOf(it) }

    /** The shortcuts pinned so far, as [pin] adds them; a test removes one as its app would. */
    val pinned = ArrayList<LauncherApp>()

    /** The ids of the pinned shortcuts the launcher let go of, oldest first. */
    val unpinned = ArrayList<String>()

    /**
     * Pins a shortcut called [label], as an app would after the user said yes to a [PinRequest]:
     * the launcher places it when it asks again ([LauncherModel.refreshPins]).
     */
    fun pin(label: String): LauncherApp {
        val shortcut = LauncherApp(
            id = LauncherModel.PIN + "sample.browser/" + label.lowercase().replace(' ', '-'),
            label = label,
            hue = (label.hashCode() and 0xFFFF) % 360f,
        )
        pinned.add(shortcut)
        return shortcut
    }

    /** Whether the platform tells the launcher its pins; a test says no, as Android does to a launcher that is not the home app. */
    var pinsKnown = true

    override fun pinnedShortcuts(): List<LauncherApp>? = if (pinsKnown) pinned.toList() else null

    override fun unpin(pin: LauncherApp) {
        pinned.removeAll { it.id == pin.id }
        unpinned.add(pin.id)
    }

    private companion object {
        const val WORK = "@work"
        val sampleLabels = listOf(
            "Phone", "Messages", "Camera", "Browser", "Mail", "Calendar", "Clock", "Calculator",
            "Contacts", "Files", "Gallery", "Maps", "Music", "Notes", "Podcasts", "Recorder",
            "Settings", "Store", "Weather", "Wallet", "Translate", "Fitness", "News", "Terminal",
        )
        // A colour and a sign for each made-up app. Initials on colours counted by the list's
        // order gave two "M" and two "C" on one page, and three greens side by side; here no
        // two apps share a sign, and those that stand together are far apart in colour.
        val sampleSigns: Map<String, Pair<Float, String>> = mapOf(
            "Phone" to (128f to AppIcons.Call),
            "Messages" to (208f to AppIcons.Chat),
            "Camera" to (338f to SettingsIcons.Camera),
            "Browser" to (172f to SettingsIcons.Globe),
            "Mail" to (222f to "M4 6h16v12H4zM4.5 7l7.5 6 7.5-6"),
            "Calendar" to (4f to "M5 5.5h14V20H5zM5 10h14M9 3.5v4M15 3.5v4"),
            "Clock" to (250f to AppIcons.Clock),
            "Calculator" to (96f to SettingsIcons.Calculator),
            "Contacts" to (160f to AppIcons.Contacts),
            "Files" to (40f to FileIcons.Folder),
            "Gallery" to (318f to AppIcons.Photo),
            "Maps" to (148f to MapsIcons.Pin),
            "Music" to (290f to FileIcons.Audio),
            "Notes" to (52f to SettingsIcons.Note),
            "Podcasts" to (276f to AppIcons.Mic),
            "Recorder" to (356f to "M5 10v4M8.5 7v10M12 4.5v15M15.5 8v8M19 10.5v3"),
            "Settings" to (300f to "M4 7h9M17 7h3M4 17h3M11 17h9M15 5a2 2 0 1 1 0 4a2 2 0 1 1 0-4M9 15a2 2 0 1 1 0 4a2 2 0 1 1 0-4"),
            "Store" to (16f to "M5 8.5h14l-1 11.5H6zM9 8.5V7a3 3 0 0 1 6 0v1.5"),
            "Weather" to (186f to WeatherIcons.Sun),
            "Wallet" to (112f to "M4 7h14a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2zM4 7V6a2 2 0 0 1 2-2h10v3M16 13.5h.1"),
            "Translate" to (196f to "M4 6.5h9M8.5 4.5v2M11 6.5c-.6 3.5-3 6-6.5 7.5M6.5 9.5c1 2 2.8 3.5 5 4.5M13 20l3.5-9l3.5 9M14.2 17h4.6"),
            "Fitness" to (346f to AppIcons.Heart),
            "News" to (70f to "M5 5h11v14H5zM16 9h3v8a2 2 0 0 1-2 2H6M8 9h5M8 12.5h5M8 16h3"),
            "Terminal" to (236f to "M5 7l5 5l-5 5M12 18h7"),
        )
        /** What the made-up phone calls its app for a job, where that is not the job's name. */
        val phoneLabels = mapOf(AppJob.Home to "Old home screen", AppJob.Keyboard to "Old keyboard", AppJob.Photos to "Gallery")
        val systemLabels = setOf("Phone", "Messages", "Camera", "Settings", "Contacts", "Clock", "Files")
        val sampleShortcuts = mapOf(
            "Messages" to listOf("New message", "Mia", "Family"),
            "Camera" to listOf("Take a selfie", "Record a video"),
            "Maps" to listOf("Home", "Work", "Saved places", "Share location", "Offline maps"),
            "Music" to listOf("Shuffle all", "Liked songs"),
        )
    }
}

/** Something a minus in the edit mode takes off the home screen. */
sealed class Removal {
    /** An app or a folder (by its id), from a page or a folder, or with [fromDock] from the dock. */
    data class App(val id: String, val label: String, val fromDock: Boolean = false) : Removal()

    /** A widget, the clock included. */
    data class Widget(val id: String, val label: String) : Removal()

    /** A page (by its index), with what is on it. */
    data class Page(val index: Int) : Removal()
}
