package dev.kpui.examples.apps.isle

import dev.kpui.*
import dev.kpui.examples.apps.Follows
import dev.kpui.examples.apps.KpuiGreen
import dev.kpui.examples.apps.kpuiThemes
import dev.kpui.examples.apps.launcher.AppCatalog
import dev.kpui.examples.apps.launcher.AppShortcut
import dev.kpui.examples.apps.launcher.LauncherApp
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.withAppNavigation
import dev.kpui.examples.apps.withAppSnackbars
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/** The four places of the launcher. All of them are one scene, looked at from elsewhere. */
enum class IslePage { Island, Apps, Sky, Studio }

/** The weather over the island; the user picks it, it is not the weather outside. */
enum class IsleWeather { Clear, Clouds, Rain, Snow, Storm }

/** What the trees and the grass look like. */
enum class IsleSeason {
    Spring, Summer, Autumn, Winter;

    companion object {
        /** The season of [month] (1 to 12) on the northern half of the world. */
        fun of(month: Int): IsleSeason = when (month) {
            3, 4, 5 -> Spring
            6, 7, 8 -> Summer
            9, 10, 11 -> Autumn
            else -> Winter
        }
    }
}

/** The accent of every component, light and dark, each with the colour of the text on it. */
enum class IsleAccent(val light: Color, val dark: Color, val onDark: Color) {
    Green(KpuiGreen.Light, KpuiGreen.Dark, KpuiGreen.OnDark),
    Lagoon(rgb(0x0F6A7D), rgb(0x55BFD3), rgb(0x04222A)),
    Coral(rgb(0xA8432F), rgb(0xF0937C), rgb(0x34100A)),
    Amber(rgb(0x7F5A06), rgb(0xE3B04B), rgb(0x2B1E02)),
}

/** What is on the island and can be tapped. */
enum class IsleLandmark { Lighthouse, Campfire, Windmill }

/** The colours of an app's icon, for the 3D tile it becomes. */
fun interface AppPixels {
    /** [app]'s icon as [side] × [side] ARGB values, row by row from the top; `null` without one. */
    fun of(app: LauncherApp, side: Int): IntArray?

    /**
     * Whether an app's icon can lie on its tile as it is. Before Android 10 nothing draws a
     * picture on triangles; the tile is a mosaic of these colours there.
     */
    val pictures: Boolean get() = true
}

/** What kind of app one is, for the constellation it belongs to. */
fun interface AppKinds {
    /** The kind's name as it is shown (`Games`), or `null` when nobody knows. */
    fun of(app: LauncherApp): String?
}

/** The kinds of the made-up apps, for the desktop and the tests. */
val SampleKinds = AppKinds { app ->
    when (app.label) {
        "Phone", "Messages", "Mail", "Contacts" -> "People"
        "Camera", "Gallery", "Music", "Podcasts", "Recorder" -> "Media"
        "Calendar", "Clock", "Calculator", "Files", "Notes", "Translate", "Terminal" -> "Work"
        "Maps", "Weather", "Wallet", "Fitness" -> "On the way"
        else -> null
    }
}

/** A line about what just happened, with a way back where there is one. */
class IsleNotice(val text: String, val undo: (() -> Unit)? = null)

/**
 * The state of the isle launcher: where the user is, the hour, the weather and the season on
 * the island, the dock, and which sheets and dialogs are open. The apps come from an
 * [AppCatalog], as the everyday launcher's do; nothing else is shared with it, and it keeps its
 * own [settings].
 *
 * What moves by itself (the camera, the ring of apps, the sea) is not in here: that is
 * [IsleStage], which glides to what this says.
 */
class IsleModel(
    private val catalog: AppCatalog,
    private val clock: LauncherClock,
    /** The minute of the day now, 0 to 1439. */
    private val minuteNow: () -> Int,
    val today: CalendarDate,
    settings: SettingsStore = SettingsStore.inMemory(),
    val pixels: AppPixels = AppPixels { _, _ -> null },
    private val kinds: AppKinds = AppKinds { null },
) : Entity() {
    /** Every app but those without a name, from A to Z. */
    var apps by state(sorted())
        private set

    /** What the phone itself would put in the dock; asked once, since it means asking the system. */
    private var ownDock by state(catalog.defaultDock())

    var page by state(IslePage.Island)
        private set

    /** The app at the front of the ring, an index into [apps]. */
    var front by state(0)
        private set

    // --- The sky
    /** The apps as the sky shows them, a constellation for each group. */
    internal val groups: List<AppGroup>
        get() {
            if (grouped !== apps) { grouped = apps; madeGroups = groupsOf(apps, kinds) }
            return madeGroups
        }
    private var grouped: List<LauncherApp>? = null
    private var madeGroups: List<AppGroup> = emptyList()

    /** The constellation in the middle of the sky, an index into [groups]. */
    var constellation by state(0)

    /** Whether one sees the whole sky at once, from afar. */
    var wholeSky by state(false)

    // The home screen's clock.
    var time by state("")
        private set
    var date by state("")
        private set
    private var minuteRead by state(0)

    // The island. Choices are saved as they are made; what a slider moves through many values
    // is saved together, once it rests (see keepLook).
    var weather by saved("weather", IsleWeather.Clear, settings, { it.name }, { name -> IsleWeather.entries.find { it.name == name } })
    private var seasonChosen by saved("season", IsleSeason.of(today.month), settings, { it.name }, { name -> IsleSeason.entries.find { it.name == name } })
    private var accentChosen by saved("accent", IsleAccent.Green, settings, { it.name }, { name -> IsleAccent.entries.find { it.name == name } })
    private var follows by saved("follow-clock", true, settings)
    var lighthouse by saved("lighthouse", true, settings)
    var campfire by saved("campfire", true, settings)
    var ringTurns by saved("ring-turns", true, settings)
    var moves by saved("moves", true, settings)
    private var look by saved("look", "", settings)
    // A dash is the phone's own choice: an empty text is a dock the user emptied.
    private var dockIds: List<String>? by saved<List<String>?>(
        "dock", null, settings,
        encode = { it?.joinToString("\n") ?: "-" },
        decode = { text -> if (text == "-") null else text.split('\n').filter { it.isNotEmpty() } },
    )

    /** How often each app was opened from here, by id: its star shines the brighter. */
    var opened: Map<String, Int> by saved(
        "opened", emptyMap(), settings,
        encode = { map -> map.entries.joinToString("\n") { "${it.value} ${it.key}" } },
        decode = { text ->
            text.split('\n').mapNotNull { line ->
                val count = line.substringBefore(' ').toIntOrNull()
                if (count == null) null else line.substringAfter(' ') to count
            }.toMap()
        },
    )
        private set

    private var chosenMinute by state(720)
    private var windChosen by state(0.35f)
    private var hazeChosen by state(0.3f)
    private var shadowChosen by state(0.6f)
    private var softnessChosen by state(0.12f)

    /** Whether the names of what is drawn hang over it. */
    var labels by state(false)

    // What is open.
    var search by state(false)
        private set
    var query by state("")
    var tour by state(false)
        private set
    var tourPage by state(0)
    var timeOpen by state(false)
        private set
    var timePart by state(TimePart.Hours)
    var dateOpen by state(false)
        private set
    var day by state(today)
        private set
    var month by state(today)
    var resetOpen by state(false)
    var accentOpen by state(false)

    /** Where the menu hangs, in the window, and the app it is about; without one it is the island's. */
    var menuAt by state<Point?>(null)
        private set
    var menuApp by state<LauncherApp?>(null)
        private set

    var notice by state<IsleNotice?>(null)
        private set

    val themes: Themes = kpuiThemes(ThemeMode.Light, follows = Follows.Shape) { it.isle() }

    /** Whether a whole day is passing over the island in a few seconds. */
    var playing by state(false)
        private set

    private var ticker: Job? = null
    private var day24: Job? = null
    private var noticed: Job? = null
    private var keeping: Job? = null

    init {
        val numbers = look.split(' ').mapNotNull { it.toFloatOrNull() }
        if (numbers.size == 5) {
            chosenMinute = numbers[0].toInt().coerceIn(0, 1439)
            windChosen = numbers[1].coerceIn(0f, 1f)
            hazeChosen = numbers[2].coerceIn(0f, 1f)
            shadowChosen = numbers[3].coerceIn(0f, 1f)
            softnessChosen = numbers[4].coerceIn(0f, MAX_SOFTNESS)
        }
        tick()
        paintThemes()
    }

    // --- The apps ---------------------------------------------------------------------------

    private fun sorted(): List<LauncherApp> =
        catalog.apps().filter { it.label.isNotBlank() }.sortedBy { it.label.lowercase() }

    /** Reads the installed apps again; the app at the front stays there if it is still installed. */
    fun refresh() {
        val was = apps.getOrNull(front)?.id
        val now = sorted()
        if (now == apps) return
        apps = now
        ownDock = catalog.defaultDock()
        constellation = constellation.coerceIn(0, (groups.size - 1).coerceAtLeast(0))
        front = now.indexOfFirst { it.id == was }.coerceAtLeast(0)
    }

    val frontApp: LauncherApp? get() = apps.getOrNull(front)

    /**
     * The apps whose name holds what is typed: those that start with it first, then those in
     * which a word does, and among equals what is opened more often from here.
     */
    val found: List<LauncherApp>
        get() {
            val text = query.trim()
            if (text.isEmpty()) return apps
            fun rank(label: String): Int = when {
                label.startsWith(text, ignoreCase = true) -> 0
                label.contains(" $text", ignoreCase = true) -> 1
                else -> 2
            }
            return apps.filter { it.label.contains(text, ignoreCase = true) }
                .sortedWith(compareBy<LauncherApp> { rank(it.label) }.thenByDescending { opened[it.id] ?: 0 })
        }

    /** What a search in the sky found, for its stars to gather; `null` while nobody searches there. */
    val skyHits: List<LauncherApp>?
        get() = if (search && page == IslePage.Sky && query.isNotBlank()) found else null

    fun launch(app: LauncherApp, from: Rect? = null) {
        opened = opened + (app.id to (opened[app.id] ?: 0) + 1)
        catalog.launch(app, from)
    }

    fun shortcuts(app: LauncherApp): List<AppShortcut> = catalog.shortcuts(app)

    fun startShortcut(app: LauncherApp, shortcut: AppShortcut) = catalog.startShortcut(app, shortcut)

    fun showDetails(app: LauncherApp) = catalog.showDetails(app)

    fun showClock() = catalog.showClock()

    fun showCalendar() = catalog.showCalendar()

    // --- The dock ---------------------------------------------------------------------------

    /** The dock's apps, at most [DOCK]; the phone's own choice until the user changes it. */
    val dock: List<LauncherApp>
        get() = (dockIds ?: ownDock).mapNotNull { id -> apps.find { it.id == id } }.take(DOCK)

    fun inDock(app: LauncherApp): Boolean = dock.any { it.id == app.id }

    /** Puts [app] in the dock, or takes it out, and offers to undo it. */
    fun toggleDock(app: LauncherApp) {
        val before = dockIds
        val ids = dock.map { it.id }
        when {
            app.id in ids -> {
                dockIds = ids - app.id
                say("${app.label} left the dock") { dockIds = before }
            }
            ids.size >= DOCK -> say("The dock is full: $DOCK apps fit")
            else -> {
                dockIds = ids + app.id
                say("${app.label} is in the dock") { dockIds = before }
            }
        }
    }

    // --- Places -----------------------------------------------------------------------------

    /** Goes to [to]; for [IslePage.Apps], with [front] the app the ring shows first. */
    fun show(to: IslePage, front: Int = this.front) {
        closeMenu()
        if (to == IslePage.Apps && page != IslePage.Apps) bringToFront(front)
        if (to != page) { wholeSky = false; search = false }
        page = to
        paintThemes()
    }

    /** The home button and back: closes what is open, then goes to the island. */
    fun goHome() {
        closeSearch(); tour = false; timeOpen = false; dateOpen = false; resetOpen = false; accentOpen = false
        show(IslePage.Island)
    }

    /** Turns the ring to app [index]; past either end it goes on at the other. */
    fun bringToFront(index: Int) {
        if (apps.isNotEmpty()) front = index.mod(apps.size)
    }

    // --- The island -------------------------------------------------------------------------

    var season: IsleSeason
        get() = seasonChosen
        set(value) {
            seasonChosen = value
        }

    var accent: IsleAccent
        get() = accentChosen
        set(value) {
            accentChosen = value
            paintThemes()
        }

    /** Whether the hour on the island is the hour outside. */
    var followClock: Boolean
        get() = follows
        set(value) {
            stopDay()
            // Without the clock the island stays at the hour it had.
            if (!value) chosenMinute = minuteRead
            follows = value
            paintThemes()
            keepLook()
        }

    /** The minute of the day on the island. Setting it lets go of the clock. */
    var minute: Int
        get() = if (follows) minuteRead else chosenMinute
        set(value) {
            stopDay()
            goTo(value.coerceIn(0, 1439))
            keepLook()
        }

    private fun goTo(value: Int) {
        chosenMinute = value
        follows = false
        paintThemes()
    }

    /** Lets the island go through a day from the hour it has, and stops a day that is passing. */
    fun playDay() {
        if (playing) return stopDay()
        val followed = follows
        val from = minute
        playing = true
        day24 = launch {
            var passed = 0
            while (passed < 1440) {
                delay(33)
                passed += 6
                goTo((from + passed) % 1440)
            }
            playing = false
            if (followed) followClock = true
        }
    }

    private fun stopDay() {
        day24?.cancel()
        playing = false
    }

    var wind: Float
        get() = windChosen
        set(value) { windChosen = value.coerceIn(0f, 1f); keepLook() }

    var haze: Float
        get() = hazeChosen
        set(value) { hazeChosen = value.coerceIn(0f, 1f); keepLook() }

    var shadow: Float
        get() = shadowChosen
        set(value) { shadowChosen = value.coerceIn(0f, 1f); keepLook() }

    var softness: Float
        get() = softnessChosen
        set(value) { softnessChosen = value.coerceIn(0f, MAX_SOFTNESS); keepLook() }

    /** Whether the island lies in the dark, and the components with it. */
    val night: Boolean get() = isNight(minute)

    /** Whether what is behind the components is dark: at night, and up in the sky at any hour. */
    val dark: Boolean get() = night || page == IslePage.Sky

    /** The hour, the weather and the season in a line. */
    val summary: String get() = "${clockText(minute)} on the island · ${weather.name.lowercase()} · ${season.name.lowercase()}"

    fun touch(landmark: IsleLandmark) = when (landmark) {
        IsleLandmark.Lighthouse -> {
            lighthouse = !lighthouse
            say(if (lighthouse) "The lighthouse is on" else "The lighthouse is off")
        }
        IsleLandmark.Campfire -> {
            campfire = !campfire
            say(if (campfire) "The campfire burns" else "The campfire is out")
        }
        IsleLandmark.Windmill -> {
            val before = wind
            wind = if (wind < 0.95f) 1f else 0.2f
            say(if (wind > before) "A gust of wind" else "The wind drops") { wind = before }
        }
    }

    /** Everything as it was on the first start. */
    fun reset() {
        weather = IsleWeather.Clear
        season = IsleSeason.of(today.month)
        accent = IsleAccent.Green
        followClock = true
        lighthouse = true; campfire = true; ringTurns = true; moves = true; labels = false
        windChosen = 0.35f; hazeChosen = 0.3f; shadowChosen = 0.6f; softnessChosen = 0.12f
        dockIds = null
        day = today
        resetOpen = false
        keepLook()
        say("The island is as it was")
    }

    private fun keepLook() {
        keeping?.cancel()
        keeping = launch {
            delay(400)
            look = "$chosenMinute $windChosen $hazeChosen $shadowChosen $softnessChosen"
        }
    }

    // --- Sheets, dialogs and the menu -------------------------------------------------------

    /** Opens the search: a sheet with a list, and in the sky the stars themselves. */
    fun openSearch(with: String = "") { closeMenu(); wholeSky = false; query = with; search = true }

    /** Opens the first of what the search found, and ends the search. */
    fun openFound() {
        val app = found.firstOrNull() ?: return
        closeSearch()
        launch(app)
    }

    fun closeSearch() { search = false }

    fun openTour() { closeMenu(); tourPage = 0; tour = true }

    fun closeTour() { tour = false }

    fun openTime() { timePart = TimePart.Hours; timeOpen = true }

    fun closeTime() { timeOpen = false }

    fun openDate() { month = day; dateOpen = true }

    fun closeDate() { dateOpen = false }

    /** A day of the year picks its season. */
    fun chooseDay(value: CalendarDate) {
        day = value
        month = value
        season = IsleSeason.of(value.month)
    }

    fun openMenu(at: Point, app: LauncherApp?) { menuApp = app; menuAt = at }

    fun closeMenu() { menuAt = null }

    /** Shows [text] for a few seconds, with an Undo button when there is an [undo]. */
    fun say(text: String, undo: (() -> Unit)? = null) {
        notice = IsleNotice(text, undo)
        noticed?.cancel()
        noticed = launch {
            delay(NOTICE_MILLIS)
            notice = null
        }
    }

    fun undoNotice() {
        val undo = notice?.undo
        notice = null
        undo?.invoke()
    }

    // --- The clock --------------------------------------------------------------------------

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
        val m = minuteNow().coerceIn(0, 1439)
        if (m != minuteRead) {
            minuteRead = m
            paintThemes()
        }
    }

    /** The components in the accent, light by day and dark at night on the island. */
    private fun paintThemes() {
        val made = kpuiThemes(
            ThemeMode.Light, accentLight = accent.light, accentDark = accent.dark, onAccentDark = accent.onDark,
        ) { it.isle() }
        // Assigned only when they differ: every assignment renders whatever reads the theme.
        if (made.light.palette != themes.light.palette) {
            themes.light = made.light
            themes.dark = made.dark
        }
        themes.mode = if (dark) ThemeMode.Dark else ThemeMode.Light
    }

    companion object {
        /** How many apps the dock holds. */
        const val DOCK = 5

        /** The widest rim [CastShadows.softness] gets here; wider ones look like a stain. */
        const val MAX_SOFTNESS = 0.4f

        private const val NOTICE_MILLIS = 4_000L

        fun isNight(minute: Int): Boolean = minute < IsleSky.SUNRISE || minute >= IsleSky.SUNSET

        /** `18:05`. */
        fun clockText(minute: Int): String =
            (minute / 60).toString().padStart(2, '0') + ":" + (minute % 60).toString().padStart(2, '0')
    }
}

/** The look of the components here: the apps' bars and snackbars, larger corners. */
private fun Theme.isle(): Theme = withAppNavigation().withAppSnackbars().run {
    copy(
        metrics = metrics.copy(radius = 10.px, controlHeight = 38.px),
        // Four seasons side by side in a phone's card.
        styles = styles.extend { rule("segmented.segment") { px(4.px) } },
    )
}
