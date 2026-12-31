package dev.kpui.shell

import dev.kpui.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/** The panel that is open below the bar; one at a time. */
enum class Panel { Launcher, Emoji, Wallpapers, Monitors, Clipboard, Control, Session, Settings, Tray, Widget }

/** The pages of the control center. */
enum class Page(val title: String) {
    Home("Home"), Media("Media"), Audio("Audio"), Display("Display"), System("System"), Power("Power"),
    Network("Network"), Bluetooth("Bluetooth"), Weather("Weather"), Calendar("Calendar"), Notifications("Notifications"),
}

/** Everything the bar shows. The system's side fills it in; the views read it and call its functions. */
class ShellModel(val system: ShellSystem) : Entity() {
    var clock by state(ClockTime(1970, 1, 1, 3, 0, 0))
    var workspaces by state(emptyList<Workspace>())
    /**
     * Whether workspaces 1 to [SHOWN] can be gone to before they exist, as in Hyprland and Sway;
     * niri makes them as they are needed, and a desktop that tells none has none to show.
     */
    var fixedWorkspaces by state(true)
    var activeWorkspace by state(1)
    var windows by state(emptyList<OpenWindow>())
    /** The keyboard's layout, empty while there is only one. */
    var keyboardLayout by state("")
    var windowTitle by state("")

    /** The monitors with what each shows, and the one in use. Bars on several each show their own; one alone shows it all. */
    var screens by state(emptyList<ScreenState>())
    var focusedScreen by state("")

    /** 0 to 1, or null where there is none to set. */
    var volume by state<Float?>(null)
    var muted by state(false)
    var microphone by state<Float?>(null)
    var microphoneMuted by state(false)
    var audio by state(Audio())
    var media by state<Media?>(null)

    var brightness by state<Float?>(null)
    var keyLight by state<Float?>(null)
    var nightLight by state(false)
    var caffeine by state(false)
    var battery by state<Battery?>(null)
    var profiles by state(emptyList<String>())
    var profile by state("")

    var network by state(Network(Network.Kind.Offline, ""))
    var wifiOn by state<Boolean?>(null)
    var wifis by state(emptyList<Wifi>())
    var scanning by state(false)
    /** The name of the Wi-Fi or the path of the Bluetooth device that is being connected. */
    var connecting by state<String?>(null)
    /** What went wrong with the network or Bluetooth last; empty once something works. */
    var trouble by state("")
    var bluetooth by state<Bluetooth?>(null)

    /** The last [HISTORY] shares of the CPU and the memory in use, 0 to 1, newest last; the network's in bytes a second. */
    var cpu by state(emptyList<Float>())
    var memory by state(emptyList<Float>())
    var download by state(emptyList<Float>())
    var upload by state(emptyList<Float>())
    var temperature by state<Int?>(null)
    var facts by state(Facts())

    var apps by state(emptyList<App>())
    /** How often each application was started from here, by name. */
    var uses by state(emptyMap<String, Int>())

    var tray by state(emptyList<TrayItem>())
    var trayItem by state<TrayItem?>(null)
    var trayMenu by state(emptyList<TrayEntry>())

    var clips by state(emptyList<Clip>())
    var wallpapers by state(emptyList<Wallpaper>())
    var wallpaper by state<Wallpaper?>(null)
    /** The monitors with a picture of their own instead of [wallpaper], by name. */
    var ownWallpapers by state(emptyMap<String, Wallpaper>())
    var weather by state<Weather?>(null)
    var weatherTrouble by state("")

    var monitors by state(emptyList<Monitor>())
    var monitorRules by state(emptyList<MonitorRule>())
    var monitorTrouble by state("")
    /** What the monitor panel says about where its changes go, where that is not the compositor's configuration. */
    var monitorNote by state("")
    /** Seconds left to say that the monitors are fine as they are now; 0 while nobody asks. */
    var confirmSeconds by state(0)

    // -----------------------------------------------------------------------------------------
    // Panels
    // -----------------------------------------------------------------------------------------

    var panel by state<Panel?>(null)
        private set
    var page by state(Page.Home)
        private set
    /** The monitor whose bar the [panel] hangs from. */
    var panelScreen by state("")
        private set

    /** The bar's widget the control center hangs from, by its id. */
    var anchor by state("control")
        private set

    /** The side of the bar the [panel] hangs from. It stays there while the bar is arranged anew below it. */
    var panelSide by state(BarSide.End)
        private set

    fun open(which: Panel, on: String = focusedScreen) {
        val opener = if (which == Panel.Control && anchor == CLOCK) BarItem.Clock else barItemOf(which, page)
        // From the control center to the settings is a step within one panel, not to another place.
        if (!(which == Panel.Settings && panel == Panel.Control)) panelSide = placeOf(opener).side
        panelScreen = on
        panel = which
        system.opened(which, page)
    }

    fun toggle(which: Panel, on: String = focusedScreen) { if (panel == which && panelScreen == on) close() else open(which, on) }

    /** Opens the control center at [which] below the widget [from], or closes it if it shows just that. */
    fun toggle(which: Page, from: String, on: String = focusedScreen) {
        if (panel == Panel.Control && page == which && anchor == from && panelScreen == on) return close()
        anchor = from
        page = which
        open(Panel.Control, on)
    }

    fun turnTo(which: Page) {
        page = which
        system.opened(Panel.Control, which)
    }

    fun close() {
        if (panel == null) return
        panel = null
        stopBrowsing()
        monthsAway = 0
        chosenDay = null
        if (bluetooth?.searching == true) system.searchBluetooth(false)
        system.closedPanel()
    }

    // -----------------------------------------------------------------------------------------
    // The bar
    // -----------------------------------------------------------------------------------------

    /** Everything the bar can show, side by side, with what is hidden at its place. */
    var bar by state(USUAL_BAR)

    fun placeOf(item: BarItem): BarPlace = bar.first { it.item == item }

    fun moveOnBar(item: BarItem, right: Boolean) = arrange(bar.moved(item, right))

    fun showOnBar(item: BarItem, shown: Boolean) = change(item) { it.copy(shown = shown) }

    /** Gives [item] a colour of its own on the bar; null is the usual one. */
    fun colorOnBar(item: BarItem, color: Color?) = change(item) { it.copy(color = color) }

    private fun change(item: BarItem, to: (BarPlace) -> BarPlace) = arrange(bar.map { if (it.item == item) to(it) else it })

    fun arrange(places: List<BarPlace>) {
        bar = places
        system.save("bar", if (places == USUAL_BAR) "" else places.saved())
    }

    // -----------------------------------------------------------------------------------------
    // Workspaces and applications
    // -----------------------------------------------------------------------------------------

    /** The workspaces to show: the first [SHOWN] always, further ones while they exist; without [fixedWorkspaces] only those. */
    val shownWorkspaces: List<Workspace>
        get() {
            val known = workspaces.filter { it.listed }
            if (!fixedWorkspaces) return known.sortedBy { it.shown }
            val missing = ((1..SHOWN) + activeWorkspace.coerceAtLeast(1)).distinct().filter { id -> known.none { it.id == id } }
            return (known + missing.map { Workspace(it, 0) }).sortedBy { it.shown }
        }

    /** The workspaces for the bar on [screen]: those on it, where there are several monitors. */
    fun workspacesOn(screen: String): List<Workspace> {
        val here = screens.find { it.name == screen }?.takeIf { screens.size > 1 } ?: return shownWorkspaces
        val known = workspaces.filter { it.listed && it.screen == screen }
        return if (here.workspace <= 0 || known.any { it.id == here.workspace }) known.sortedBy { it.shown }
        else (known + Workspace(here.workspace, 0, screen = screen)).sortedBy { it.shown }
    }

    fun workspaceOn(screen: String): Int = screens.find { it.name == screen }?.workspace ?: activeWorkspace

    fun titleOn(screen: String): String = if (screens.size < 2) windowTitle else screens.find { it.name == screen }?.title ?: windowTitle

    fun focusWorkspace(id: Int) {
        if (id != activeWorkspace) system.focusWorkspace(id)
    }

    /** One workspace on or back, staying among those shown on [screen]. */
    fun stepWorkspace(step: Int, screen: String = "") {
        val ids = workspacesOn(screen).map { it.id }
        ids.getOrNull(ids.indexOf(workspaceOn(screen)) + step)?.let(::focusWorkspace)
    }

    /** The apps started most, most used first. */
    val recent: List<App> get() = apps.filter { (uses[it.name] ?: 0) > 0 }.sortedByDescending { uses[it.name] }

    /** The apps [query] finds: names that start with it, then words of names, then the rest; what is used more first. */
    fun search(query: String): List<App> {
        val wanted = query.trim()
        if (wanted.isEmpty()) return apps
        return apps.mapNotNull { app ->
            val rank = when {
                app.name.startsWith(wanted, ignoreCase = true) -> 0
                app.name.split(' ', '-').any { it.startsWith(wanted, ignoreCase = true) } -> 1
                app.name.contains(wanted, ignoreCase = true) -> 2
                app.comment.contains(wanted, ignoreCase = true) -> 3
                else -> return@mapNotNull null
            }
            rank to app
        }.sortedWith(compareBy({ it.first }, { -(uses[it.second.name] ?: 0) })).map { it.second }
    }

    fun launch(app: App) {
        close()
        uses = uses + (app.name to (uses[app.name] ?: 0) + 1)
        system.save("uses", uses.entries.joinToString("\t") { "${it.key}=${it.value}" })
        system.launch(app)
    }

    // -----------------------------------------------------------------------------------------
    // The calendar
    // -----------------------------------------------------------------------------------------

    /** What the user's calendars hold for the [monthDays], or null without the calendar app. */
    var entries by state<List<CalendarEntry>?>(null)

    /** How many months the calendar's page is away from the current one. */
    var monthsAway by state(0)
        private set

    /** The day chosen there, counted since 1970; null is today, or the first of another month. */
    private var chosenDay by state<Long?>(null)

    /** The year and the month (1 to 12) the page shows. */
    val month: Pair<Int, Int> get() = (clock.year * 12 + clock.month - 1 + monthsAway).let { it.floorDiv(12) to it.mod(12) + 1 }

    /** The days the page tells about: the month's, and two weeks more for what comes after a day at its end. */
    val monthDays: LongRange
        get() {
            val (year, month) = month
            val first = epochDay(year, month, 1).toLong()
            return first..first + daysIn(year, month) + 13
        }

    /** The day whose entries the page lists. */
    val listedDay: Long get() = chosenDay ?: if (monthsAway == 0) epochDay(clock.year, clock.month, clock.day).toLong() else monthDays.first

    fun turnMonths(by: Int) {
        monthsAway += by
        chosenDay = null
        system.readCalendar()
    }

    fun showThisMonth() = turnMonths(-monthsAway)

    fun chooseDay(day: Long) { chosenDay = day }

    /** The calendar app, where it is installed. */
    val calendarApp: App? get() = apps.find { it.file == "kpui-calendar" }

    /** Opens the calendar app, at [entry] if it can. */
    fun openCalendar(entry: CalendarEntry? = null) {
        val app = calendarApp ?: return
        // The id is a file's name, which anybody who shares a calendar can choose, and the command goes through a shell.
        val event = entry?.link?.let { " '--event=" + it.replace("'", "'\\''") + "'" }.orEmpty()
        launch(app.copy(command = app.command + event))
    }

    fun session(action: SessionAction) {
        close()
        system.session(action)
    }

    // -----------------------------------------------------------------------------------------
    // Windows: the switcher and the dock
    // -----------------------------------------------------------------------------------------

    /** The windows the switcher shows, the one used last first; they keep their places while it is open. */
    var switchable by state(emptyList<OpenWindow>())
        private set
    /** Which of the [switchable] is chosen, null while the switcher is closed. */
    var switching by state<Int?>(null)
        private set

    /** Opens the switcher at the window used before this one, or goes on by [step]. */
    fun switchWindow(step: Int) {
        val now = switching
        if (now == null) {
            switchable = windows.sortedBy { it.recent }
            if (switchable.isEmpty()) return
            close()
        }
        switching = ((now ?: 0) + step).mod(switchable.size)
    }

    /** What a key does: [switchWindow] with the windows as they are now. */
    fun nextWindow(step: Int) { if (switching != null) switchWindow(step) else system.readWindows { switchWindow(step) } }

    fun takeWindow(index: Int? = switching) {
        val window = index?.let(switchable::getOrNull)
        cancelSwitch()
        if (window != null) system.focusWindow(window)
    }

    fun cancelSwitch() { switching = null }

    /** The application [window] belongs to, as far as the .desktop files tell. */
    fun appOf(window: OpenWindow): App? {
        fun same(name: String) = name.isNotEmpty() && name.equals(window.app, ignoreCase = true)
        return apps.find { same(it.windowClass) } ?: apps.find { same(it.file) } ?: apps.find { same(it.name) }
            ?: apps.find { same(it.file.substringAfterLast('.')) } ?: apps.find { same(it.command.substringBefore(' ').substringAfterLast('/')) }
    }

    var dock by state(false)
    /** The names of the applications that stay in the dock while they do not run. */
    var kept by state(emptyList<String>())
    /** The dock's entry whose menu is open. */
    var dockMenu by state<String?>(null)

    val docked: List<DockItem>
        get() {
            val running = windows.sortedBy { it.id }.groupBy { appOf(it)?.name ?: it.app }
            return (kept + (running.keys - kept.toSet())).mapNotNull { name ->
                val app = apps.find { it.name == name }
                val open = running[name].orEmpty()
                if (app == null && open.isEmpty()) null else DockItem(name, app, open, name in kept)
            }
        }

    /** Starts what [item] stands for, or goes to its window used last, or on to the next if that is in use. */
    fun press(item: DockItem) {
        val at = item.windows.indexOfFirst { it.active }
        when {
            item.windows.isEmpty() -> item.app?.let(::launch)
            at >= 0 -> if (item.windows.size > 1) system.focusWindow(item.windows[(at + 1) % item.windows.size])
            else -> system.focusWindow(item.windows.minBy { it.recent })
        }
    }

    fun keepInDock(item: DockItem, keep: Boolean) {
        kept = if (keep) kept + item.name else kept - item.name
        system.save("kept", kept.joinToString("\t"))
    }

    fun toggleDock() {
        dock = !dock
        dockMenu = null
        if (dock) system.readWindows {}
        system.save("dock", dock.toString())
    }

    /** The widgets on the desktop with where their middles are, in shares of the screen. */
    var desktop by state(emptyMap<DesktopWidget, Pair<Float, Float>>())

    fun toggleWidget(which: DesktopWidget) {
        desktop = if (which in desktop) desktop - which else desktop + (which to (which.x to which.y))
        if (desktop.isEmpty()) arranging = false
        if (which.moves) system.watchAway(desktop.keys.any { it.moves })
        if (which == DesktopWidget.Animation && which in desktop) readAnimation()
        if (which == DesktopWidget.Sound) followSound()
        saveDesktop()
    }

    var widgetGround by state(WidgetGround.Full)

    fun chooseWidgetGround(which: WidgetGround) {
        widgetGround = which
        system.save("widgetGround", which.name)
    }

    /** Nobody touched the keyboard or the pointer for a while; known only while a widget is there that [moves][DesktopWidget.moves]. */
    var away by state(false)

    /**
     * Whether the weather's scene and the animation move on [screen]. It costs a picture of the whole background each
     * time, so only while somebody can see it: no window on the workspace, somebody there, and no
     * wish to save power. Else it stands still.
     */
    fun sceneMoves(screen: String): Boolean {
        val here = workspaceOn(screen)
        return !away && profile != "power-saver" && (workspaces.find { it.id == here }?.windows ?: 0) == 0
    }

    /** Nobody touched anything for minutes: whoever listened without looking is gone, too. Known as [away] is. */
    var gone by state(false)

    /**
     * The heights of the bars for what the speakers play, each from 0 to 1 and the low sounds first;
     * null while nobody listens or nothing is heard. Read it only in a view that draws nothing
     * else: it changes thirty times a second.
     */
    var heard by state<FloatArray?>(null)
        private set

    /** What [ShellSystem.listen] heard; null once that is silence. */
    fun hear(heights: FloatArray?) { if (listening) heard = heights }

    /**
     * Whether the widget with the bars follows the sound: while something plays and a screen
     * shows the desktop without a window over it, as for [sceneMoves]. Whoever listens to music
     * does not touch anything for a while, so it goes on until nobody did for minutes ([gone]).
     * Listening keeps the speakers awake and the bars cost a picture of the background each
     * time, so nothing is listened to that would not be seen. The wish to save power counts only
     * on the battery ([soundSaves]): plugged in, there is nothing to save it for.
     */
    val soundMoves: Boolean
        get() = DesktopWidget.Sound in desktop && media?.playing == true && !gone && !soundSaves &&
            (if (screens.size < 2) listOf(activeWorkspace) else screens.map { it.workspace }).any { shown -> (workspaces.find { it.id == shown }?.windows ?: 0) == 0 }

    /** Whether the bars stand still to spare the battery, which the widget says: else they look broken while music plays. */
    val soundSaves: Boolean get() = profile == "power-saver" && battery?.charging == false

    private var listening = false
    private var soundWatch: Subscription? = null

    /** Starts and stops listening as [soundMoves] says from now on, or no longer once the widget is gone. To call once the desktop was read, too. */
    fun followSound() {
        // Whatever of the many things that decide it changes.
        if (DesktopWidget.Sound in desktop) { if (soundWatch == null) soundWatch = observe { tuneSound() } }
        else { soundWatch?.cancel(); soundWatch = null }
        tuneSound()
    }

    private fun tuneSound() {
        val wanted = soundMoves
        if (wanted == listening) return
        listening = wanted
        if (!wanted) heard = null
        system.listen(wanted)
    }

    /** The names of the Lottie files somebody put into [animationFolder], and the one that plays; empty for the one that is built in. */
    var animations by state(emptyList<String>())
    var animation by state("")
    var animationFolder by state("")

    private val sunset by lazy { Lottie.parse(SUNSET) }
    private var ownAnimation by state<Lottie?>(null)

    /** The file that was chosen cannot be read, or is no Lottie. */
    var animationFailed by state(false)
        private set

    val animated: Lottie get() = ownAnimation ?: sunset

    fun chooseAnimation(name: String) {
        animation = name
        system.save("animation", name)
        readAnimation()
    }

    fun readAnimation() {
        val name = animation
        if (name.isEmpty()) { ownAnimation = null; animationFailed = false; return }
        system.readAnimation(name) { found ->
            // Another one may have been chosen meanwhile.
            if (name == animation) { ownAnimation = found; animationFailed = found == null }
        }
    }

    /** The widget whose menu is open while [panel] is [Panel.Widget], and which it was after that. */
    var widgetMenu by state<DesktopWidget?>(null)
        private set

    fun openWidgetMenu(which: DesktopWidget, on: String = focusedScreen) {
        widgetMenu = which
        open(Panel.Widget, on)
    }

    /** Whether the widgets can be moved now; else the pointer goes over them without a grip on them. */
    var arranging by state(false)
        private set

    /** Lets the widgets be moved, or fixes them where they are. */
    fun arrangeWidgets(now: Boolean) {
        if (now == arranging || now && desktop.isEmpty()) return
        // The panel's surface would take the pointer.
        if (now) close()
        arranging = now
    }

    fun move(which: DesktopWidget, to: Pair<Float, Float>) { if (arranging && which in desktop) desktop = desktop + (which to to) }

    fun saveDesktop() = system.save("desktop", desktop.entries.joinToString(" ") { "${it.key.name}:${it.value.first}:${it.value.second}" })

    // -----------------------------------------------------------------------------------------
    // Sound, light and power. The new value shows at once; the system's own follows when it is read next.
    // -----------------------------------------------------------------------------------------

    fun changeVolume(to: Float) {
        if (volume == null) return
        volume = to.coerceIn(0f, 1f).also(system::setVolume)
        if (muted) toggleMuted()
    }

    fun toggleMuted() {
        muted = !muted
        system.setMuted(muted)
    }

    fun changeMicrophone(to: Float) {
        if (microphone != null) microphone = to.coerceIn(0f, 1f).also(system::setMicrophone)
    }

    fun toggleMicrophone() {
        microphoneMuted = !microphoneMuted
        system.setMicrophoneMuted(microphoneMuted)
    }

    fun chooseOutput(id: String) {
        audio = audio.copy(output = id)
        system.chooseOutput(id)
    }

    fun chooseInput(id: String) {
        audio = audio.copy(input = id)
        system.chooseInput(id)
    }

    fun changeStream(id: Int, to: Float) {
        audio = audio.copy(streams = audio.streams.map { if (it.id == id) it.copy(volume = to) else it })
        system.setStream(id, to)
    }

    fun toggleStream(id: Int) {
        val stream = audio.streams.find { it.id == id } ?: return
        audio = audio.copy(streams = audio.streams.map { if (it.id == id) it.copy(muted = !it.muted) else it })
        system.muteStream(id, !stream.muted)
    }

    fun changeBrightness(to: Float) {
        // Never quite dark: nobody could see to turn it up again.
        if (brightness != null) brightness = to.coerceIn(0.02f, 1f).also(system::setBrightness)
    }

    fun changeKeyLight(to: Float) {
        if (keyLight != null) keyLight = to.coerceIn(0f, 1f).also(system::setKeyLight)
    }

    fun toggleNightLight() {
        nightLight = !nightLight
        system.setNightLight(nightLight, nightKelvin)
        system.save("nightLight", nightLight.toString())
    }

    var nightPlan by state(NightPlan.Manual)
    var nightFrom by state("22:00")
    var nightUntil by state("07:00")
    var nightKelvin by state(4_000)
    /** What the plan wanted last: only when that changes does it switch, so that switching by hand lasts until then. */
    private var planned: Boolean? = null

    fun planNight(plan: NightPlan, from: String = nightFrom, until: String = nightUntil) {
        nightPlan = plan
        nightFrom = from
        nightUntil = until
        planned = null
        system.save("nightPlan", "${plan.name} $from $until")
        followNight()
    }

    /** Switches the night light if its time began or ended. */
    fun followNight() {
        val (from, until) = when (nightPlan) {
            NightPlan.Manual -> return
            NightPlan.Sun -> (weather ?: return).let { it.sunset to it.sunrise }
            NightPlan.Times -> nightFrom to nightUntil
        }
        val wanted = isBetween(clock.hour * 60 + clock.minute, minuteOf(from) ?: return, minuteOf(until) ?: return)
        if (wanted == planned) return
        planned = wanted
        if (nightLight != wanted) toggleNightLight()
    }

    fun changeWarmth(kelvin: Int) {
        nightKelvin = kelvin.coerceIn(2_500, 6_000) / 100 * 100
        if (nightLight) system.setNightLight(true, nightKelvin)
        system.save("nightKelvin", nightKelvin.toString())
    }

    /** Minutes until nobody counts as being there; 0 is never. */
    var idleLock by state(0)
    var idleOff by state(0)

    fun changeIdle(lock: Int = idleLock, off: Int = idleOff) {
        idleLock = lock
        idleOff = off
        system.setIdle(lock, off)
        system.save("idle", "$lock $off")
    }

    /** The name of the [Scheme] in use, [WALLPAPER_SCHEME] for the one that follows the wallpaper. */
    var scheme by state(SCHEMES.first().name)

    /** The colours in use. Those of a wallpaper that is not looked at yet, or not there, are kpui's own. */
    val schemeInUse: Scheme
        get() = (if (scheme == WALLPAPER_SCHEME) wallpaperColor?.let(::wallpaperScheme) else SCHEMES.find { it.name == scheme }) ?: SCHEMES.first()

    fun chooseScheme(which: Scheme, look: Themes) = chooseScheme(which.name, look)

    fun chooseScheme(name: String, look: Themes) {
        scheme = name
        wear(look)
        system.save("scheme", name)
        tellApps()
        readWallpaperColor()
    }

    /** The colour of the wallpaper, looked for only while the scheme follows it. */
    var wallpaperColor by state<Color?>(null)

    /** Where several monitors have pictures of their own, the one for all of them gives the colour, else the first. */
    private val colorSource: Wallpaper? get() = wallpaper ?: ownWallpapers.values.firstOrNull()

    fun readWallpaperColor() = readColorOf(colorSource)

    /** The picture whose colour was asked for last. */
    private var coloring: Wallpaper? = null

    private fun readColorOf(source: Wallpaper?) {
        if (scheme != WALLPAPER_SCHEME) return
        coloring = source
        if (source == null) return takeWallpaperColor(null)
        // Another picture may have come while this one was looked at.
        system.findColor(source) { if (source == coloring && scheme == WALLPAPER_SCHEME) takeWallpaperColor(it) }
    }

    /** The monitors whose wallpaper the shell draws itself; there it says when one comes. */
    private val drawnOn = HashSet<String>()

    fun wallpaperIsDrawn(screen: String, drawn: Boolean) { if (drawn) drawnOn.add(screen) else drawnOn.remove(screen) }

    /** The wallpaper [which] was read and fades in on [screen] now, and its colours with it: chosen it was before, perhaps with others after it. */
    fun wallpaperComes(which: Wallpaper?, screen: String) {
        if (if (wallpaper != null) screen !in ownWallpapers else screen == ownWallpapers.keys.firstOrNull()) readColorOf(which)
    }

    private fun takeWallpaperColor(color: Color?) {
        if (color == wallpaperColor) return
        wallpaperColor = color
        system.save("wallpaperColor", color?.hex().orEmpty())
        worn?.let(::glide)
        tellApps()
    }

    /** The accent somebody chose, null for the scheme's own. */
    var accent by state<Color?>(null)

    fun chooseAccent(color: Color?, look: Themes) {
        accent = color
        wear(look)
        system.save("accent", color?.hex().orEmpty())
        tellApps()
    }

    /** How the corners of everything are cut. */
    var shape by state(ShellShape.Drop)

    fun chooseShape(which: ShellShape, look: Themes) {
        shape = which
        wear(look)
        system.save("shape", which.name)
    }

    /**
     * What kpui's apps on this desktop take over from the shell stands in its settings file, which
     * they watch: `shape`, and here the colour, which is empty for kpui's own. They have no schemes.
     */
    private fun tellApps() {
        val own = schemeInUse.takeIf { it !== SCHEMES.first() }?.light?.accent
        system.save("appColor", (accent ?: own)?.hex().orEmpty())
    }

    /** Gives [look] what was chosen here. */
    fun wear(look: Themes) {
        gliding?.cancel()
        worn = look
        dress(look, schemeInUse)
    }

    private fun dress(look: Themes, colors: Scheme) {
        dressed = colors
        look.use(colors, accent, shape)
    }

    /** As [wear], but the colours go over into the new ones, as the wallpaper they come from does. */
    private fun glide(look: Themes) {
        val from = dressed ?: return wear(look)
        val to = schemeInUse
        gliding?.cancel()
        gliding = launch {
            for (step in 1 until GLIDE_STEPS) {
                val part = step.toFloat() / GLIDE_STEPS
                dress(look, from.mix(to, part * part * (3f - 2f * part)))
                delay(FADE_MILLIS.toLong() / GLIDE_STEPS)
            }
            dress(look, to)
        }
    }

    /** The colours everything has now, also on the way from one scheme to another. */
    private var dressed: Scheme? = null
    private var gliding: Job? = null

    /** What was dressed last: a new wallpaper changes its colours without anybody choosing them. */
    private var worn: Themes? = null

    fun chooseMode(mode: ThemeMode, look: Themes) {
        look.mode = mode
        system.setDark(when (mode) { ThemeMode.Light -> false; ThemeMode.Dark -> true; ThemeMode.System -> null })
        system.save("mode", mode.name)
    }

    fun toggleCaffeine() {
        caffeine = !caffeine
        system.setCaffeine(caffeine)
    }

    fun chooseProfile(name: String) {
        profile = name
        system.setProfile(name)
    }

    /** The next power profile, from the last one back to the first. */
    fun nextProfile() {
        if (profiles.isNotEmpty()) chooseProfile(profiles[(profiles.indexOf(profile) + 1) % profiles.size])
    }

    fun toggleChargeLimit() {
        val now = battery ?: return
        val limited = now.limited ?: return
        battery = now.copy(limited = !limited)
        system.limitCharging(!limited)
    }

    fun media(command: MediaCommand) {
        val now = media ?: return
        if (command == MediaCommand.PlayPause) media = now.copy(playing = !now.playing)
        system.media(now.player, command)
    }

    fun seek(seconds: Float) {
        val now = media ?: return
        media = now.copy(position = seconds)
        system.seek(now.player, seconds)
    }

    fun toggleShuffle() {
        val now = media ?: return
        media = now.copy(shuffle = !now.shuffle)
        system.setShuffle(now.player, !now.shuffle)
    }

    fun nextLoop() {
        val now = media ?: return
        val loop = Media.Loop.entries[(now.loop.ordinal + 1) % Media.Loop.entries.size]
        media = now.copy(loop = loop)
        system.setLoop(now.player, loop)
    }

    fun addLoad(cpuShare: Float, memoryShare: Float) {
        cpu = (cpu + cpuShare).takeLast(HISTORY)
        memory = (memory + memoryShare).takeLast(HISTORY)
    }

    /** The courses start anew: they are only followed while they show. */
    fun clearLoad() {
        cpu = emptyList(); memory = emptyList(); download = emptyList(); upload = emptyList()
    }

    fun addTraffic(down: Float, up: Float) {
        download = (download + down).takeLast(HISTORY)
        upload = (upload + up).takeLast(HISTORY)
    }

    // -----------------------------------------------------------------------------------------
    // Network and Bluetooth
    // -----------------------------------------------------------------------------------------

    fun toggleWifi() {
        val on = !(wifiOn ?: return)
        wifiOn = on
        if (!on) wifis = emptyList()
        system.setWifi(on)
    }

    fun connect(wifi: Wifi, password: String? = null) {
        connecting = wifi.name
        trouble = ""
        system.connect(wifi, password)
    }

    fun toggleBluetooth() {
        val now = bluetooth ?: return
        bluetooth = now.copy(on = !now.on)
        system.setBluetooth(!now.on)
    }

    fun connect(device: BluetoothDevice) {
        connecting = device.path
        trouble = ""
        if (device.paired) system.connect(device, !device.connected) else system.pair(device)
    }

    /** What a Bluetooth device that is being paired waits for, null while nothing is asked. */
    var pairing by state<Pairing?>(null)
        private set

    /**
     * Asks the user about [question]. The control center shows it on whichever page is open; while
     * it is closed a notification does, since the device may have begun this and not the user.
     */
    fun ask(question: Pairing) {
        val same = pairing?.let { it.path == question.path && it.kind == question.kind && it.code == question.code } == true
        pairing = question
        if (same || panel == Panel.Control) return
        val (body, buttons) = when (question.kind) {
            Pairing.Kind.Compare -> "Does it show ${question.spoken}?" to listOf(YES to "Yes, pair", NO to "No")
            Pairing.Kind.Show -> "Type ${question.spoken} on it, then Enter" to emptyList()
            Pairing.Kind.Pin, Pairing.Kind.Number -> "It asks for a code" to listOf(CODE to "Enter the code", NO to "Refuse")
            Pairing.Kind.Allow -> "It wants to pair with this computer" to listOf(YES to "Pair", NO to "Refuse")
            Pairing.Kind.Connect -> "It wants to connect to this computer" to listOf(YES to "Allow", NO to "Refuse")
        }
        notify(Notice(PAIRING, "Bluetooth", question.name, body, "bluetooth", actions = buttons + (DEFAULT to ""), millis = 0))
    }

    /** Yes to [pairing], with the [code] where it wants one, or no with null. */
    fun answerPairing(code: String?) {
        val question = pairing ?: return
        if (code != null && !question.takes(code)) return
        endPairing()
        system.answer(question, code)
    }

    /** Nothing is asked any more: the device [path], or any, was paired or gave up. */
    fun endPairing(path: String? = null) {
        if (path != null && pairing?.path != path) return
        pairing = null
        leave(PAIRING, CloseReason.ClosedByApp)
    }

    // -----------------------------------------------------------------------------------------
    // Notifications
    // -----------------------------------------------------------------------------------------

    /** What shows in the corner of the screen now, and everything since the history was cleared; newest first. */
    var toasts by state(emptyList<Notice>())
        private set

    /** The [toasts], or none while a panel is open on their side: they would cover it, and come up again after it. */
    val shownToasts: List<Notice>
        get() = if (panel == null || panelSide != toastCorner.side) toasts else emptyList()
    var history by state(emptyList<Notice>())
        private set
    var quiet by state(false)
    /** How many came since the notifications were last looked at. */
    var unread by state(0)
        private set

    var toastCorner by state(ToastCorner.TopRight)
    /** How many seconds a notification shows, one of [TOAST_SECONDS]; 0 until it is closed. */
    var toastSeconds by state(5)
    /** Whether [toastSeconds] goes for those too whose application asked for another time. */
    var toastsAlike by state(false)

    fun changeToasts(corner: ToastCorner = toastCorner, seconds: Int = toastSeconds, alike: Boolean = toastsAlike) {
        toastCorner = corner
        toastSeconds = seconds
        toastsAlike = alike
        system.save("toasts", "$corner $seconds $alike")
    }

    private fun millisOf(notice: Notice): Long = when {
        // What cannot wait, and a question, are there until somebody saw to them.
        notice.urgent || notice.id == PAIRING -> notice.millis ?: 0
        else -> notice.millis?.takeUnless { toastsAlike } ?: (toastSeconds * 1_000L)
    }

    private val expiries = HashMap<Int, Job>()
    private var held = false

    /** None goes by itself while the pointer is on them ([hold]); after that each has its whole time again. */
    fun holdToasts(hold: Boolean) {
        if (hold == held) return
        held = hold
        for (toast in toasts) expire(toast)
    }

    private fun expire(notice: Notice) {
        expiries.remove(notice.id)?.cancel()
        val millis = millisOf(notice)
        if (millis > 0 && !held) expiries[notice.id] = launch {
            delay(millis)
            leave(notice.id, CloseReason.Expired)
        }
    }

    /** Shows [notice]; one with the id of an earlier one takes its place. */
    fun notify(notice: Notice) {
        val timed = notice.copy(time = clock.time)
        history = (listOf(timed) + history.filter { it.id != notice.id }).take(MOST_NOTICES)
        if (!looking) unread++
        expiries.remove(notice.id)?.cancel()
        toasts = toasts.filter { it.id != notice.id }
        // While quiet, only what cannot wait comes up.
        if (quiet && !notice.urgent) return
        toasts = (listOf(timed) + toasts).take(MOST_TOASTS)
        expire(timed)
    }

    private val looking: Boolean get() = panel == Panel.Control && page == Page.Notifications

    fun looked() { if (unread != 0) unread = 0 }

    /** Takes a notification off the screen; it stays in the history unless its application took it back. */
    fun leave(id: Int, reason: CloseReason) {
        expiries.remove(id)?.cancel()
        val toast = toasts.find { it.id == id }
        toasts = toasts.filter { it.id != id }
        if (reason == CloseReason.ClosedByApp) history = history.filter { it.id != id }
        if (toast != null && id != PAIRING) system.closed(toast, reason)
    }

    /** Called when an app was told that one of its notifications was tapped: it may come to the front now. */
    var onInvoke: () -> Unit = {}

    fun invoke(notice: Notice, action: String) {
        if (notice.id == PAIRING) {
            when (action) {
                YES -> answerPairing("")
                NO -> answerPairing(null)
                else -> if (pairing != null) toggle(Page.Bluetooth, "status")
            }
            return
        }
        system.invoke(notice, action)
        onInvoke()
        leave(notice.id, CloseReason.Dismissed)
        close()
    }

    fun forget(notice: Notice) {
        leave(notice.id, CloseReason.Dismissed)
        history = history.filter { it.id != notice.id }
    }

    fun clearNotices() {
        for (toast in toasts) leave(toast.id, CloseReason.Dismissed)
        history = emptyList()
        unread = 0
    }

    fun toggleQuiet() {
        quiet = !quiet
        system.save("quiet", quiet.toString())
    }

    // -----------------------------------------------------------------------------------------
    // Clipboard, tray, wallpaper
    // -----------------------------------------------------------------------------------------

    /** Something was copied somewhere; what was copied before moves to the top. */
    fun copied(clip: Clip) {
        if (clip.picture == null && clip.text.isBlank()) return
        val same = { it: Clip -> it.text == clip.text && it.picture == clip.picture }
        val all = listOf(clip) + clips.filterNot(same)
        clips = all.take(MOST_CLIPS)
        all.drop(MOST_CLIPS).forEach(system::dropped)
    }

    fun copy(clip: Clip) {
        close()
        system.copy(clip)
    }

    // -----------------------------------------------------------------------------------------
    // Emoji, and what the keys show
    // -----------------------------------------------------------------------------------------

    var emojis by state(emptyList<Emoji>())
    /** The ones taken last, newest first. */
    var lastEmojis by state(emptyList<String>())

    fun findEmoji(query: String): List<Emoji> {
        val words = query.lowercase().split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return lastEmojis.mapNotNull { last -> emojis.find { it.text == last } } + emojis.filter { it.text !in lastEmojis }
        // Those with the words in their name before those that are only looked for by them.
        val (named, meant) = emojis.filter { emoji -> words.all { it in emoji.name || it in emoji.words } }.partition { emoji -> words.all { it in emoji.name } }
        return named + meant
    }

    fun take(emoji: Emoji) {
        lastEmojis = (listOf(emoji.text) + (lastEmojis - emoji.text)).take(20)
        system.save("emojis", lastEmojis.joinToString(" "))
        copy(Clip(emoji.text))
    }

    var osd by state<Osd?>(null)
        private set
    private var hiding: Job? = null

    fun show(which: Osd) {
        osd = which
        hiding?.cancel()
        hiding = launch { delay(OSD_MILLIS); osd = null }
    }

    fun forget(clip: Clip) {
        clips = clips - clip
        system.dropped(clip)
    }

    fun clearClips() {
        clips.forEach(system::dropped)
        clips = emptyList()
    }

    fun openTrayMenu(item: TrayItem) {
        trayItem = item
        trayMenu = emptyList()
        if (item.menu == null) system.activate(item) else system.openMenu(item)
    }

    fun choose(entry: TrayEntry) {
        trayItem?.let { system.choose(it, entry) }
        close()
    }

    fun wallpaperOn(screen: String): Wallpaper? = ownWallpapers[screen] ?: wallpaper

    /** Makes [which] the background of the monitor [on], or of all of them. */
    fun chooseWallpaper(which: Wallpaper, on: String? = null) {
        if (on == null) { wallpaper = which; ownWallpapers = emptyMap() } else ownWallpapers = ownWallpapers + (on to which)
        system.save("wallpaper", wallpaper?.path.orEmpty())
        system.save("wallpapers", ownWallpapers.entries.joinToString("\t") { "${it.key}=${it.value.path}" })
        waited = 0
        // Where the shell draws it, its colours come with it.
        if (drawnOn.isEmpty()) readWallpaperColor()
    }

    /** Another picture for the monitor [on], or for all: then those with one of their own get one of their own again. */
    fun nextWallpaper(on: String? = null) {
        fun other(than: Wallpaper?) = (wallpapers - setOfNotNull(than)).randomOrNull()
        if (on != null) return other(wallpaperOn(on))?.let { chooseWallpaper(it, on) } ?: Unit
        val own = ownWallpapers
        // Where every monitor has its own there may be none for all of them, and none is needed.
        if (own.isEmpty() || wallpaper != null) other(wallpaper)?.let(::chooseWallpaper)
        for ((screen, was) in own) other(was)?.let { chooseWallpaper(it, screen) }
    }

    /** The folder the [wallpapers] are from, empty where there is none; [ownFolder] where somebody chose it. */
    var wallpaperFolder by state("")
    var ownFolder by state(false)

    /** The folder being looked into for another one, null while nobody does. */
    var browsing by state<Folder?>(null)
        private set
    /** What was typed names no folder that can be read. */
    var noFolder by state(false)
        private set

    fun browse(path: String = wallpaperFolder.ifEmpty { "~" }) = system.readFolder(path) { found ->
        noFolder = found == null
        if (found != null && panel == Panel.Wallpapers) browsing = found
    }

    fun stopBrowsing() {
        browsing = null
        noFolder = false
    }

    /** Takes the wallpapers from [path] from now on, or from the usual folder. The picture shown stays until another is chosen. */
    fun takeWallpapersFrom(path: String?) {
        stopBrowsing()
        ownFolder = path != null
        system.save("wallpaperFolder", path.orEmpty())
        system.readWallpapers()
    }

    /** After how many minutes the wallpaper changes by itself, 0 for never. */
    var wallpaperMinutes by state(0)
    private var waited = 0

    fun changeWallpaperEvery(minutes: Int) {
        wallpaperMinutes = minutes
        waited = 0
        system.save("wallpaperMinutes", minutes.toString())
    }

    /** What goes by the clock; the system's side calls this every minute. */
    fun followMinute() {
        followNight()
        if (wallpaperMinutes > 0 && ++waited >= wallpaperMinutes) nextWallpaper()
    }

    companion object {
        const val SHOWN = 5

        /** Every step draws all that is shown anew; so many are smooth to the eye. */
        const val GLIDE_STEPS = 18
        const val HISTORY = 60
        const val OSD_MILLIS = 1_400L
        const val MOST_NOTICES = 50
        const val MOST_TOASTS = 4

        /** The notification of the shell's own, which no application's can be: theirs count from 1. */
        const val PAIRING = -1
        const val YES = "yes"
        const val NO = "no"
        const val CODE = "code"
        const val MOST_CLIPS = 30
    }
}
