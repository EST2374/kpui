package dev.kpui.shell

import dev.kpui.*
import dev.kpui.shell.idle.*
import dev.kpui.shell.nightlight.night_off
import dev.kpui.shell.nightlight.night_on
import kotlin.concurrent.AtomicInt
import kotlin.concurrent.Volatile
import kotlin.math.roundToInt
import kotlinx.cinterop.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import platform.posix.*

/**
 * The system behind [ShellModel]: the compositor ([Desktop]), D-Bus for notifications, tray,
 * media, Bluetooth and power, /proc and /sys, and for the rest the tools a Wayland desktop has
 * (pactl, brightnessctl, nmcli, wl-clipboard). What a machine lacks is left out of the bar.
 * Starting such a tool takes the processor for longer than all the bar does in several seconds, so
 * one is started only when something changed that it alone can tell, never just to look.
 *
 * Nothing is asked again and again while nobody looks: the bar's own state follows what the
 * system tells (D-Bus signals, `pactl subscribe`, the compositor's events, the kernel for the
 * backlight), with a look every [FALLBACK] milliseconds in case something was missed, and what
 * only a page of the control center shows is read while that page is open. The model changes on
 * the UI thread, where the waiting is done too; what blocks runs on [Threads].
 */
internal class LinuxShell(private val phone: Boolean = false) : ShellSystem {
    private val desktop = Desktop.current(phone)
    private val pictures = Pictures()
    private val session = Bus(system = false)
    private val machine = Bus(system = true)
    private val home = environment("HOME").orEmpty()
    private val stateFile = stateDirectory() + "/settings"
    // One per Wayland session, as the shell is: a second session of the same user must not clear the first one's.
    private val clipFolder = "${environment("XDG_RUNTIME_DIR") ?: "/tmp"}/kpui-shell-${environment("WAYLAND_DISPLAY") ?: "wayland-0"}"
    /** The folder kpui Calendar is installed with, and where that program remembers what is switched off in it. */
    private val calendar = CalendarFolder(
        (environment("XDG_DATA_HOME") ?: "$home/.local/share") + "/kpui/calendar",
        (environment("XDG_CONFIG_HOME") ?: "$home/.config") + "/kpui-examples/calendar-own.properties",
    )
    private val pictureFolder = userDirectory(readText((environment("XDG_CONFIG_HOME") ?: "$home/.config") + "/user-dirs.dirs").orEmpty(), "PICTURES", home) ?: "$home/Pictures"
    private lateinit var model: ShellModel
    private lateinit var scope: CoroutineScope
    private lateinit var notifier: Notifier
    private lateinit var devices: Devices
    private lateinit var connections: Connections

    /** The commands that set something, one after another; of a dragged slider's only the last that waits. */
    private val setters = HashMap<String, Channel<String>>()
    /** When a slider was last moved: what is read just after may still be the value before. */
    private var touched = 0L

    private var readAudio: () -> Unit = {}
    private var readMedia: () -> Unit = {}
    private var readBluetooth: () -> Unit = {}
    private lateinit var agent: BluetoothAgent
    private var readPower: () -> Unit = {}

    private val saved = HashMap<String, String>()

    /** What was kept from the last time, read before the first frame. */
    fun restore(model: ShellModel, look: Themes) {
        this.model = model
        for (line in readText(stateFile).orEmpty().lines()) if ('=' in line) saved[line.substringBefore('=')] = line.substringAfter('=')
        ThemeMode.entries.find { it.name == saved["mode"] }?.let { look.mode = it }
        model.quiet = saved["quiet"] == "true"
        model.uses = saved["uses"].orEmpty().split('\t').filter { '=' in it }
            .associate { it.substringBeforeLast('=') to (it.substringAfterLast('=').toIntOrNull() ?: 0) }
        model.lastEmojis = saved["emojis"].orEmpty().split(' ').filter { it.isNotEmpty() }
        model.wallpaper = saved["wallpaper"]?.let(::Wallpaper)?.takeIf { exists(it.path) }
        model.ownWallpapers = saved["wallpapers"].orEmpty().split('\t').filter { '=' in it }
            .associate { it.substringBefore('=') to Wallpaper(it.substringAfter('=')) }.filterValues { exists(it.path) }
        saved["scheme"]?.takeIf { name -> name == WALLPAPER_SCHEME || SCHEMES.any { it.name == name } }?.let { model.scheme = it }
        model.wallpaperColor = colorOf(saved["wallpaperColor"].orEmpty())
        saved["wallpaperMinutes"]?.toIntOrNull()?.takeIf { it in WALLPAPER_MINUTES }?.let { model.wallpaperMinutes = it }
        model.accent = colorOf(saved["accent"].orEmpty())
        ShellShape.entries.find { it.name == saved["shape"] }?.let { model.shape = it }
        model.wear(look)
        saved["nightPlan"]?.split(' ')?.takeIf { it.size == 3 }?.let { (plan, from, until) ->
            model.nightPlan = NightPlan.entries.find { it.name == plan } ?: NightPlan.Manual
            if (minuteOf(from) != null) model.nightFrom = from
            if (minuteOf(until) != null) model.nightUntil = until
        }
        saved["nightKelvin"]?.toIntOrNull()?.let { model.nightKelvin = it.coerceIn(2_500, 6_000) }
        saved["idle"]?.split(' ')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 }?.let { (lock, off) -> model.idleLock = lock; model.idleOff = off }
        saved["toasts"]?.split(' ')?.takeIf { it.size == 3 }?.let { (corner, seconds, alike) ->
            ToastCorner.entries.find { it.name == corner }?.let { model.toastCorner = it }
            seconds.toIntOrNull()?.takeIf { it in TOAST_SECONDS }?.let { model.toastSeconds = it }
            model.toastsAlike = alike == "true"
        }
        saved["bar"]?.takeIf { it.isNotEmpty() }?.let { model.bar = barOf(it) }
        model.dock = saved["dock"] == "true"
        model.kept = saved["kept"].orEmpty().split('\t').filter { it.isNotEmpty() }
        model.desktop = saved["desktop"].orEmpty().split(' ').mapNotNull { entry ->
            val (name, x, y) = entry.split(':').takeIf { it.size == 3 } ?: return@mapNotNull null
            val widget = DesktopWidget.entries.find { it.name == name } ?: return@mapNotNull null
            widget to ((x.toFloatOrNull() ?: widget.x) to (y.toFloatOrNull() ?: widget.y))
        }.toMap()
        WidgetGround.entries.find { it.name == saved["widgetGround"] }?.let { model.widgetGround = it }
        saved["animation"]?.let { model.animation = it }
        model.animationFolder = animationFolder.replaceFirst(home, "~")
        useLocalNames()
        model.clock = now()
    }

    override fun save(key: String, value: String) {
        saved[key] = value.replace('\n', ' ')
        val text = saved.entries.joinToString("\n") { "${it.key}=${it.value}" }
        later {
            makeDirectories(stateFile.substringBeforeLast('/'))
            writeText(stateFile, text)
        }
    }

    fun start(onCommand: (String) -> Unit) {
        scope = CoroutineScope(SupervisorJob() + Kpui.uiDispatcher + faults.handler)
        devices = Devices(model, machine, ::onUi)
        connections = Connections(model, machine, ::onUi)
        followClock { model.followMinute() }
        scope.launch { model.apps = withContext(Threads.desk) { readApps() } }
        readWallpapers()
        scope.launch { withContext(Threads.picture()) { pictures.tidy() } }
        // Who and where: there before the control center opens for the first time.
        scope.launch { withContext(Threads.reads) { readFacts() } }

        readAudio = watcher { readSound() }
        readMedia = watcher { readPlayer() }
        readBluetooth = watcher { devices.readBluetooth() }
        readPower = watcher { devices.readPower() }
        // Its service may only start with the first question, and at the machine's start late: that has a thread of its own to wait on.
        val readProfiles = watcher(on = Kpui.uiDispatcher) { Threads.aside { devices.readProfiles() } }
        // One try to connect is a dozen changes within a tenth of a second.
        val readNetwork = watcher(settle = 400) { connections.read() }
        val readLight = watcher { readLights() }
        whileShown(Page.System, millis = 1_000) { readLoad() }
        whileShown(Page.System, Page.Home, millis = 30_000) { readFacts() }
        // The position of what plays, and a keyboard's light, tell nobody that they changed.
        whileShown(Page.Media, Page.Home, millis = 1_000) { readPlayer() }
        whileShown(Page.Display, millis = 2_000) { readLights() }
        whileShown(Page.Calendar, millis = 5_000) { readEntries() }

        notifier = Notifier(model, scope, session, pictures, { readMedia() }, onCommand)
        notifier.start { read -> watcher(read = read) }
        val questions = Channel<suspend () -> Unit>(Channel.UNLIMITED)
        scope.launch { for (question in questions) faults.tried(question) }
        agent = BluetoothAgent(model, { path -> withContext(Threads.reads) { devices.nameOf(path) } }) { questions.trySend(it) }
        lateinit var changes: BusListener
        changes = BusListener(
            system = true, names = emptyList(),
            rules = listOf(Devices.BLUEZ, Devices.UPOWER, Devices.PROFILES).map { "type='signal',sender='$it'" } +
                "type='signal',sender='${Connections.MANAGER}',path='${Connections.MANAGER_PATH}'" +
                listOf(Devices.BLUEZ, Devices.PROFILES).map { "type='signal',sender='org.freedesktop.DBus',member='NameOwnerChanged',arg0='$it'" },
            onCall = { agent.call(it) },
            onConnect = { agent.register(changes) },
        ) {
            when {
                it.member == "NameOwnerChanged" && it.args.firstOrNull() == Devices.PROFILES || it.path == Devices.PROFILES_PATH -> readProfiles()
                it.member == "NameOwnerChanged" -> if (it.args.getOrNull(2) == "") agent.lost() else { agent.register(changes); readBluetooth() }
                it.path == "/" || it.path.startsWith("/org/bluez") -> readBluetooth()
                it.path.startsWith("/org/freedesktop/UPower") -> readPower()
                it.path.startsWith(Connections.MANAGER_PATH) -> readNetwork()
            }
        }
        Threads.forever("kpui-shell-system-bus") { changes.run() }
        listenTo("pactl subscribe", '\n', { askAgain(SoundPart.entries) }, ::soundChanged)
        watchClipboard()
        // The kernel tells of the screen's light, and of a keyboard's where its own keys change it.
        Threads.forever("kpui-shell-backlight") {
            followFiles(listOfNotNull(backlight?.let { "/sys/class/backlight/$it/actual_brightness" }, keyboard?.let { "/sys/class/leds/$it/brightness_hw_changed" })) { readLight() }
        }

        model.fixedWorkspaces = desktop.fixedWorkspaces
        if (desktop.follows) {
            // A change of workspace is several events at once, and one look shows them all.
            val readWindows = watcher(millis = NEVER, settle = 0, on = Threads.desk) { readWindows() }
            val readLayout = watcher(millis = NEVER, on = Threads.desk) { readLayout() }
            Threads.forever("kpui-shell-desktop") { desktop.keepFollowing(readWindows, readLayout) }
        }
        scope.launch {
            while (true) {
                // Again soon after a failure, such as a network that is not up yet.
                var read = false
                faults.tried { read = Threads.aside { readWeather() } }
                delay(if (read) 30 * 60_000L else 60_000L)
            }
        }
        if (saved["nightLight"] == "true") model.toggleNightLight()
        if (model.wallpaperColor == null) model.readWallpaperColor()
        if (locker == null) scope.launch { guardSession() }
        model.followNight()
        setIdle(model.idleLock, model.idleOff)
        watchAway(model.desktop.keys.any { it.moves })
        if (DesktopWidget.Animation in model.desktop) model.readAnimation()
        model.followSound()
        if (backlight == null) aside { findMonitorLights() }
    }

    /**
     * Runs [read] now, whenever the function it returns is called, however often that is, and
     * every [millis] in case nobody called. Changes come in bunches: it waits [settle]
     * milliseconds for the rest of one.
     */
    private fun watcher(millis: Long = FALLBACK, settle: Long = 60, on: CoroutineDispatcher = Threads.reads, read: suspend () -> Unit): () -> Unit {
        val asked = Channel<Unit>(Channel.CONFLATED)
        scope.launch {
            while (true) {
                faults.tried { withContext(on) { read() } }
                if (millis == NEVER) asked.receive() else withTimeoutOrNull(millis) { asked.receive() }
                if (settle > 0) delay(settle)
            }
        }
        return { asked.trySend(Unit) }
    }

    /** The control center's page that shows, null while it is closed. Only the UI thread changes it. */
    @Volatile private var looking: Page? = null
    private val lookers = ArrayList<Channel<Unit>>()

    /** Runs [read] every [millis] while one of [pages] shows, and at once when one comes up. */
    private fun whileShown(vararg pages: Page, millis: Long, read: suspend () -> Unit) {
        val turned = Channel<Unit>(Channel.CONFLATED).also(lookers::add)
        scope.launch {
            while (true) {
                if (looking !in pages) { turned.receive(); continue }
                faults.tried { withContext(Threads.reads) { read() } }
                withTimeoutOrNull(millis) { turned.receive() }
            }
        }
    }

    override fun readCalendar() { if (looking == Page.Calendar) look(looking) }

    private suspend fun readEntries() {
        val days = withContext(Kpui.uiDispatcher) { model.monthDays }
        val entries = calendar.entries(days)
        onUi { model.entries = entries }
    }

    private fun look(page: Page?) {
        looking = page
        for (looker in lookers) looker.trySend(Unit)
    }

    /**
     * Follows what a program prints, for as long as the shell lives: it ends with the shell. One
     * that ends by itself, as `pactl subscribe` does when the sound server starts anew, is
     * started again after a [pause], and [onStart] says so: what it would have told in between is lost.
     */
    private fun listenTo(command: String, end: Char, onStart: () -> Unit = {}, onPiece: (String) -> Unit) {
        Threads.forever("kpui-shell-${command.substringBefore(' ')}") {
            var seconds = 0
            while (true) {
                val began = millis()
                onStart()
                val code = follow("LC_ALL=C exec setpriv --pdeathsig TERM $command", end.code.toByte()) { onPiece(it.decodeToString()) }
                seconds = pause(seconds, ran = millis() - began, installed = code != NOT_FOUND)
                sleep(seconds.toUInt())
            }
        }
    }

    private suspend fun onUi(block: () -> Unit) = withContext(Kpui.uiDispatcher) { block() }

    /** A pause for what runs on one of the [Threads], which cannot wait themselves without waking all the time. */
    private suspend fun rest(millis: Long) = withContext(Kpui.uiDispatcher) { delay(millis) }

    /** Does [action] soon, after what was asked for before it. */
    private fun later(action: suspend () -> Unit) {
        scope.launch(Threads.sets) { action() }
    }

    /** Does [action] by itself, see [Threads.aside]. */
    private fun aside(action: suspend () -> Unit) {
        scope.launch { Threads.aside(action) }
    }

    private fun set(what: String, command: String) {
        touched = millis()
        setters.getOrPut(what) {
            Channel<String>(Channel.CONFLATED).also { channel -> scope.launch { for (next in channel) faults.tried { withContext(Threads.sets) { output(next) } } } }
        }.trySend(command)
    }

    private fun percent(share: Float) = (share * 100).roundToInt()

    private val settled: Boolean get() = millis() - touched > 900

    // -----------------------------------------------------------------------------------------
    // Windows, applications, session
    // -----------------------------------------------------------------------------------------

    override fun focusWorkspace(id: Int) = later { desktop.focusWorkspace(id) }

    // Started apart from the bar, which it outlives.
    override fun launch(app: App) = later { desktop.run(app.command) }

    override fun focusWindow(window: OpenWindow) {
        scope.launch {
            // When the switcher's surface goes, the compositor gives the keyboard back to the window that had it before.
            delay(60)
            later { desktop.focusWindow(window.id) }
        }
    }
    override fun closeWindow(window: OpenWindow) = later { desktop.closeWindow(window.id) }

    override val tellsWindows get() = desktop.tellsWindows

    override fun pictureWindow(window: OpenWindow, width: Int, height: Int, then: (Image) -> Unit) = later {
        desktop.pictureWindow(window.id, width, height) { image -> scope.launch { onUi { then(image) } } }
    }

    override fun readWindows(then: () -> Unit) = later {
        readOpenWindows()
        onUi(then)
    }

    override fun session(action: SessionAction) = aside {
        when (action) {
            SessionAction.Lock -> lock()
            SessionAction.LogOut -> desktop.exit()
            SessionAction.Suspend -> output("systemctl suspend")
            SessionAction.Reboot -> output("systemctl reboot")
            SessionAction.ShutDown -> output("systemctl poweroff")
        }
    }

    /** The command that locks instead of this shell's own lock screen; what else locks, such as before sleep, is then its business too. */
    private val locker = environment("KPUI_SHELL_LOCK")

    /**
     * Shows the shell's own lock screen, or runs the command `KPUI_SHELL_LOCK` names. Where the
     * one of its own cannot work (no PAM), it tries a locker that is installed, or else, with
     * [askSession], asks the session to lock, which a program that waits for that (hypridle,
     * swayidle) answers. Tells whether one of them locked; if none did, the user is told, since a
     * session that only seems locked is worse than one that says it is open.
     */
    private suspend fun lock(askSession: Boolean = true): Boolean {
        val locked = lockWith(
            if (locker != null) listOf(LockWay("KPUI_SHELL_LOCK") { output(locker) != null })
            else listOfNotNull(
                LockWay("the shell's lock screen") { lockScreen() },
                LockWay("another locker") { otherLocker() },
                // Not when logind itself asked: the wish would come back here, for ever.
                if (askSession) LockWay("the session") { askSessionToLock() } else null,
            ),
        )
        if (!locked) tellNotLocked()
        return locked
    }

    private suspend fun tellNotLocked() = onUi {
        model.notify(Notice(-4, "kpui shell", "Not locked", "The lock screen did not start, and nothing else locked. Try kpui-shell lock in a terminal, or name a command that locks in KPUI_SHELL_LOCK.", urgent = true, millis = 0))
    }

    /** Starts a locker of another project where one is installed. */
    private suspend fun otherLocker(): Boolean = lockWithProgram(
        lockers = listOf("hyprlock", "swaylock"),
        installed = { output("command -v $it") != null },
        start = { desktop.run(it) },
        running = { output("pgrep -x $it") != null },
        settle = { delay(LOCKER_SETTLE_MILLIS) },
    )

    /**
     * Has logind ask for the lock. `loginctl` only passes the wish on and says that it worked
     * whether or not anybody listens, so it counts only where a program runs that waits for it.
     */
    private fun askSessionToLock(): Boolean =
        output("pgrep -x hypridle || pgrep -x swayidle") != null && output("loginctl lock-session") != null

    /** Whether the lock screen is up; only the UI thread touches it. */
    private var locking: CompletableDeferred<Boolean>? = null

    /** Locks instead of the lock screen's own process where that cannot work: on a phone, see [PhoneSurfaces]. */
    var lockItself: (suspend () -> Unit)? = null

    /** Starts the lock screen, a process of its own ([lockSession]), and tells whether the session is locked now. */
    private suspend fun lockScreen(): Boolean = withContext(Kpui.uiDispatcher) {
        lockItself?.let { it(); return@withContext true }
        locking?.let { return@withContext awaitLock(it) }
        val locked = CompletableDeferred<Boolean>()
        locking = locked
        val weather = model.weather?.let { " --weather ${it.code},${if (it.day) 1 else 0},${it.temperature}" }.orEmpty()
        aside {
            // It is not tied to this program's life: the session stays locked when that ends.
            follow("exec ${quote(program)} lock$weather", '\n'.code.toByte()) {
                val line = it.decodeToString()
                println("kpui-shell lock: $line")
                if (line == "locked" && locked.complete(true)) aside { hint(true) }
            }
            onUi { locking = null }
            if (!locked.complete(false)) hint(false)
        }
        awaitLock(locked)
    }

    /** A lock screen that neither locks nor ends, such as one that crashes again and again before it can, is not waited for without end. */
    private suspend fun awaitLock(locked: CompletableDeferred<Boolean>): Boolean = withTimeoutOrNull(LOCK_WAIT_MILLIS) { locked.await() } ?: false

    /**
     * This program's file, read once at the start. After an update the same path holds the new
     * program, while `/proc/self/exe` then names a file that is gone, with which nothing locks.
     */
    private val program = ownPath()

    private fun ownPath(): String = memScoped {
        val path = allocArray<ByteVar>(PATH_MAX)
        val length = readlink("/proc/self/exe", path, (PATH_MAX - 1).convert()).toInt()
        path.readBytes(length.coerceAtLeast(0)).decodeToString()
    }

    private var loginSession: String? = null

    /** Tells logind whether the session is locked, for those who ask it. */
    private suspend fun hint(locked: Boolean) { loginSession?.let { machine.call(LOGIN, it, "$LOGIN.Session", "SetLockedHint", "b", locked) } }

    /** Keeps the machine awake until the session is locked when it is about to sleep, and locks when logind is asked to. */
    private suspend fun guardSession() {
        loginSession = environment("XDG_SESSION_ID")?.let { machine.call(LOGIN, "/org/freedesktop/login1", "$LOGIN.Manager", "GetSession", "s", it) }?.firstOrNull() as? String
        suspend fun hold() = machine.call(LOGIN, "/org/freedesktop/login1", "$LOGIN.Manager", "Inhibit", "ssss", "sleep", "kpui shell", "Locks the session first", "delay")?.firstOrNull() as? Int
        var held = hold()
        val told = Channel<Boolean>(Channel.UNLIMITED)
        val listener = BusListener(system = true, names = emptyList(), rules = listOf("type='signal',sender='$LOGIN'")) {
            when (it.member) {
                "PrepareForSleep" -> told.trySend(it.args.firstOrNull() == true)
                "Lock" -> if (it.path == loginSession) scope.launch { lock(askSession = false) }
            }
        }
        Threads.forever("kpui-shell-login") { listener.run() }
        for (sleeping in told) {
            if (sleeping) {
                // logind waits five seconds at most, whatever is held. What could not lock in
                // that time is said, to be read after waking.
                if (withTimeoutOrNull(4_000) { lock(askSession = false) } == null) tellNotLocked()
                held?.let { close(it) }
                held = null
            } else if (held == null) held = hold()
        }
    }

    /** What the lock screen's own process follows: the time, what plays and the battery. */
    fun startLock() {
        scope = CoroutineScope(SupervisorJob() + Kpui.uiDispatcher + faults.handler)
        devices = Devices(model, machine, ::onUi)
        followClock()
        readMedia = watcher { readPlayer() }
        val readPower = watcher { devices.readPower() }
        val players = BusListener(system = false, names = emptyList(), rules = listOf("type='signal',path='$MPRIS_PATH',member='PropertiesChanged'")) { readMedia() }
        Threads.forever("kpui-shell-players") { players.run() }
        val power = BusListener(system = true, names = emptyList(), rules = listOf("type='signal',sender='${Devices.UPOWER}'")) { readPower() }
        Threads.forever("kpui-shell-power") { power.run() }
    }

    private fun followClock(onMinute: () -> Unit = {}) {
        scope.launch {
            while (true) {
                delay(millisToNextMinute())
                model.clock = now()
                faults.tried { onMinute() }
            }
        }
    }

    private suspend fun readWindows() {
        // Only the dock shows them all the time, and a phone has to know which app is in front.
        if (model.dock || phone) readOpenWindows()
        val desk = desktop.desk() ?: return
        onUi {
            model.workspaces = desk.workspaces
            model.screens = desk.screens
            model.focusedScreen = desk.focused
            model.activeWorkspace = model.workspaceOn(desk.focused)
            model.windowTitle = desk.title
        }
    }

    private suspend fun readOpenWindows() {
        val windows = desktop.windows() ?: return
        onUi { model.windows = windows }
    }

    private suspend fun readLayout() {
        val shown = desktop.layout() ?: return
        onUi { model.keyboardLayout = shown }
    }

    override fun nextLayout() = later { desktop.nextLayout() }

    /** The applications of the system and the user; the user's file wins over one of the same name. */
    private fun readApps(): List<App> {
        val own = environment("XDG_DATA_HOME") ?: "$home/.local/share"
        val shared = (environment("XDG_DATA_DIRS") ?: "/usr/local/share:/usr/share").split(':')
        val files = LinkedHashMap<String, String>()
        for (directory in listOf(own) + shared) {
            for (file in listFiles("$directory/applications")) {
                if (file.endsWith(".desktop") && file !in files) files[file] = "$directory/applications/$file"
            }
        }
        return files.mapNotNull { (file, path) -> readText(path)?.let(::parseDesktopEntry)?.copy(file = file.removeSuffix(".desktop")) }
            .distinctBy { it.name }.sortedBy { it.name.lowercase() }
    }

    override fun picture(source: String, kind: PictureKind): ImageRequest? = pictures.request(source, kind)

    override fun wallpaper(path: String): ImageRequest? = pictures.wallpaper(path)

    /** The monitors' sizes, which the wallpapers are made ready for. */
    private val screenSizes = LinkedHashSet<Pair<Int, Int>>()
    private var preparing: Job? = null

    override fun prepareWallpapers(width: Int, height: Int) {
        // The lock screen shows one too, but is no place to make others.
        if (::scope.isInitialized && screenSizes.add(width to height)) prepareWallpapers(after = BEFORE_PREPARING)
    }

    /** Makes the files for choosing among the wallpapers and for the screens, one after the other: what is there already is only looked for. */
    private fun prepareWallpapers(after: Long) {
        preparing?.cancel()
        preparing = scope.launch {
            delay(after)
            val all = model.wallpapers
            val sizes = screenSizes.toList()
            Threads.aside {
                // First those the panel shows, then those for a screen, of which each takes some megabytes.
                for (wallpaper in all) { ensureActive(); pictures.prepare(wallpaper.path, emptyList()) }
                for (wallpaper in all.take(MOST_PREPARED)) { ensureActive(); pictures.prepare(wallpaper.path, sizes) }
            }
        }
    }

    override fun findColor(wallpaper: Wallpaper, then: (Color) -> Unit) {
        scope.launch { withContext(Threads.picture()) { pictures.color(wallpaper.path) }?.let(then) }
    }

    // -----------------------------------------------------------------------------------------
    // Sound
    // -----------------------------------------------------------------------------------------

    override fun setVolume(volume: Float) = set("volume", "pactl set-sink-volume @DEFAULT_SINK@ ${percent(volume)}%")
    override fun setMuted(muted: Boolean) = set("mute", "pactl set-sink-mute @DEFAULT_SINK@ ${if (muted) 1 else 0}")
    override fun setMicrophone(volume: Float) = set("microphone", "pactl set-source-volume @DEFAULT_SOURCE@ ${percent(volume)}%")
    override fun setMicrophoneMuted(muted: Boolean) = set("microphone mute", "pactl set-source-mute @DEFAULT_SOURCE@ ${if (muted) 1 else 0}")
    override fun chooseOutput(id: String) = set("output", "pactl set-default-sink ${quote(id)}")
    override fun chooseInput(id: String) = set("input", "pactl set-default-source ${quote(id)}")
    override fun setStream(id: Int, volume: Float) = set("stream $id", "pactl set-sink-input-volume $id ${percent(volume)}%")
    override fun muteStream(id: Int, muted: Boolean) = set("stream mute $id", "pactl set-sink-input-mute $id ${if (muted) 1 else 0}")

    private val sound = Sound()
    @Volatile private var monitors = emptySet<Int>()
    /** 1 for each [SoundPart] that is not what was last read. */
    private val stale = List(SoundPart.entries.size) { AtomicInt(0) }

    /** A line of `pactl subscribe`; on the thread that follows it. */
    private fun soundChanged(event: String) {
        val part = soundPart(event, monitors) ?: return
        stale[part.ordinal].value = 1
        // An application that plays tells of itself all the time: nothing wakes for it unless it shows.
        if (wanted(part)) readAudio()
    }

    private fun askAgain(parts: List<SoundPart>) {
        for (part in parts) stale[part.ordinal].value = 1
        readAudio()
    }

    private fun wanted(part: SoundPart) = part != SoundPart.Streams || looking == Page.Audio

    /** Asks for what changed since the last time, which mostly is one thing. */
    private suspend fun readSound() {
        // Not while a slider is dragged: what is read then is over already.
        while (!settled) rest(300)
        val answered = ArrayList<SoundPart>()
        for (part in SoundPart.entries) {
            if (!wanted(part) || stale[part.ordinal].getAndSet(0) == 0) continue
            val answer = output("LC_ALL=C exec pactl -f json ${part.question}")
            // No sound server: it is asked again once there is one, see [listenTo], or at the next look.
            // The others would fail as well.
            if (answer == null) { stale[part.ordinal].value = 1; break }
            sound.take(part, answer)
            answered.add(part)
        }
        if (answered.isEmpty()) return
        monitors = sound.monitors
        if (settled) onUi { sound.show(model) } else askAgain(answered)
    }

    // -----------------------------------------------------------------------------------------
    // Media (MPRIS)
    // -----------------------------------------------------------------------------------------

    override fun media(player: String, command: MediaCommand) = later {
        session.call(player, MPRIS_PATH, MPRIS_PLAYER, command.name)
        rest(150)
        readMedia()
    }

    override fun seek(player: String, seconds: Float) {
        touched = millis()
        val track = track
        later { session.call(player, MPRIS_PATH, MPRIS_PLAYER, "SetPosition", "ox", track ?: return@later, (seconds * 1e6f).toLong()) }
    }

    override fun setShuffle(player: String, on: Boolean) = later { session.set(player, MPRIS_PATH, MPRIS_PLAYER, "Shuffle", "b", on) }
    override fun setLoop(player: String, loop: Media.Loop) = later { session.set(player, MPRIS_PATH, MPRIS_PLAYER, "LoopStatus", "s", loop.name) }

    private var track: String? = null

    /** What plays now, or else what is paused, of the players on the session bus. */
    private suspend fun readPlayer() {
        val names = session.call("org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus", "ListNames")?.firstOrNull() as? List<*> ?: return
        val found = names.filterIsInstance<String>().filter { it.startsWith("org.mpris.MediaPlayer2.") }.mapNotNull { player ->
            val all = session.properties(player, MPRIS_PATH, MPRIS_PLAYER) ?: return@mapNotNull null
            val data = all["Metadata"] as? Map<*, *> ?: return@mapNotNull null
            val title = data["xesam:title"] as? String
            if (title.isNullOrEmpty() || all["PlaybackStatus"] == "Stopped") return@mapNotNull null
            fun seconds(value: Any?) = ((value as? Number)?.toDouble() ?: 0.0).div(1e6).toFloat()
            // Changes do not tell the position; it is asked for by itself.
            val position = session.call(player, MPRIS_PATH, Bus.PROPERTIES, "Get", "ss", MPRIS_PLAYER, "Position", seconds = 1)?.firstOrNull()
            val art = data["mpris:artUrl"] as? String ?: ""
            data["mpris:trackid"] as? String to Media(
                player, title.shortened(), (data["xesam:artist"] as? List<*>).orEmpty().filterIsInstance<String>().take(8).joinToString(", ").shortened(),
                all["PlaybackStatus"] == "Playing", (data["xesam:album"] as? String ?: "").shortened(), art, seconds(data["mpris:length"]), seconds(position),
                all["Shuffle"] == true, Media.Loop.entries.find { it.name == all["LoopStatus"] } ?: Media.Loop.None,
            )
        }
        val shown = found.firstOrNull { it.second.playing } ?: found.firstOrNull()
        if (settled) onUi { track = shown?.first; model.media = shown?.second }
    }

    // -----------------------------------------------------------------------------------------
    // Light and power
    // -----------------------------------------------------------------------------------------

    private val backlight = listFiles("/sys/class/backlight").firstOrNull()
    private val keyboard = listFiles("/sys/class/leds").firstOrNull { it.endsWith("kbd_backlight") }

    override fun setBrightness(brightness: Float) {
        // Without checking what came of it, which takes the monitor as long again.
        val monitors = monitorLights.joinToString("; ") { "ddcutil --bus $it --noverify setvcp 10 ${percent(brightness)}" }
        set("brightness", monitors.ifEmpty { "brightnessctl -d ${quote(backlight.orEmpty())} set ${percent(brightness)}%" })
    }

    /** The I2C buses of the monitors that let their brightness be set over the cable (DDC/CI), where there is no screen of the machine's own. */
    private var monitorLights = emptyList<Int>()

    private suspend fun findMonitorLights() {
        val buses = output("ddcutil detect --brief").orEmpty().lines().filter { "/dev/i2c-" in it }.mapNotNull { it.substringAfter("/dev/i2c-").trim().toIntOrNull() }
        // "VCP 10 C 70 100": what it is, and the most it can be.
        val able = buses.mapNotNull { bus ->
            val (now, most) = output("ddcutil --bus $bus --brief getvcp 10")?.trim()?.split(' ')?.takeIf { it.size == 5 }?.drop(3)?.map { it.toFloatOrNull() ?: 0f } ?: return@mapNotNull null
            if (most > 0f) bus to now / most else null
        }
        if (able.isNotEmpty()) onUi { monitorLights = able.map { it.first }; model.brightness = able.first().second }
    }
    override fun setKeyLight(brightness: Float) = set("keyboard", "brightnessctl -d ${quote(keyboard.orEmpty())} set ${percent(brightness)}%")

    private suspend fun readLights() {
        fun share(directory: String): Float? {
            val most = firstLine("$directory/max_brightness")?.toFloatOrNull() ?: return null
            return firstLine("$directory/brightness")?.toFloatOrNull()?.takeIf { most > 0f }?.div(most)
        }
        val screen = backlight?.let { share("/sys/class/backlight/$it") }
        val keys = keyboard?.let { share("/sys/class/leds/$it") }
        if (settled) onUi { if (monitorLights.isEmpty()) model.brightness = screen; model.keyLight = keys }
    }

    override fun setNightLight(on: Boolean, kelvin: Int) = later {
        val (red, green, blue) = warmth(kelvin)
        if (!on) night_off() else if (night_on(red, green, blue) == 0) onUi { model.nightLight = false }
    }

    private var idling: CPointer<idle_watch>? = null

    override fun setIdle(lock: Int, off: Int) {
        idling?.let { idle_stop(it) }
        idling = null
        if (lock == 0 && off == 0) return
        whenIdle = { which, idle ->
            scope.launch {
                when {
                    // Whatever brought somebody back, they want to see.
                    !idle -> if (which == SCREENS_OFF) later { desktop.light(true) }
                    model.caffeine -> {}
                    which == SCREENS_OFF -> later { desktop.light(false) }
                    else -> session(SessionAction.Lock)
                }
            }
        }
        val watch = idle_open(lock * 60_000, off * 60_000, staticCFunction { which, idle -> whenIdle(which, idle != 0) }) ?: return
        idling = watch
        aside { idle_run(watch) }
    }

    private var watchingAway: CPointer<idle_watch>? = null

    override fun watchAway(on: Boolean) {
        if (on == (watchingAway != null)) return
        watchingAway?.let { idle_stop(it) }
        watchingAway = null
        model.away = false
        model.gone = false
        if (!on) return
        whenAway = { which, away -> scope.launch { if (watchingAway != null) { if (which == GONE) model.gone = away else model.away = away } } }
        val watch = idle_open(AWAY_MILLIS, GONE_MILLIS, staticCFunction { which, idle -> whenAway(which, idle != 0) }) ?: return
        watchingAway = watch
        aside { idle_run(watch) }
    }

    private val hearing by lazy { Hearing(scope) { model.hear(it) } }

    override fun listen(on: Boolean) = hearing.listen(on)

    override fun setDark(dark: Boolean?) {
        if (dark != null) aside { output("gsettings set org.gnome.desktop.interface color-scheme ${if (dark) "prefer-dark" else "prefer-light"}") }
    }

    private var awake: CPointer<FILE>? = null

    override fun setCaffeine(on: Boolean) {
        // It holds the inhibitor until its input ends, which it does with this program at the latest.
        if (on && awake == null) awake = popen("exec systemd-inhibit --what=idle --who='kpui shell' --why='Caffeine is on' cat >/dev/null 2>&1", "we")
        else if (!on) { awake?.let { pclose(it) }; awake = null }
    }

    override fun setProfile(name: String) = later { devices.setProfile(name) }
    override fun limitCharging(on: Boolean) = aside { devices.limitCharging(on) }

    // -----------------------------------------------------------------------------------------
    // Network and Bluetooth
    // -----------------------------------------------------------------------------------------

    override fun setWifi(on: Boolean) = aside { connections.setWifi(on) }
    override fun scanWifi() = aside { connections.readWifis(search = true) }
    override fun connect(wifi: Wifi, password: String?) = aside { connections.connect(wifi, password) }
    override fun disconnect(network: Network) = aside { connections.disconnect(network) }
    override fun forget(wifi: Wifi) = aside { connections.forget(wifi) }

    override fun setBluetooth(on: Boolean) = later { devices.setAdapter("Powered", on) }
    override fun setDiscoverable(on: Boolean) = later { devices.setAdapter("Discoverable", on) }
    override fun searchBluetooth(on: Boolean) = later { devices.search(on) }
    override fun connect(device: BluetoothDevice, on: Boolean) = aside { devices.ask(device, if (on) "Connect" else "Disconnect") }
    override fun pair(device: BluetoothDevice) = aside { devices.ask(device, "Pair") }
    override fun answer(pairing: Pairing, code: String?) {
        if (code == null) devices.refused = pairing.path
        later {
            if (code != null && pairing.kind == Pairing.Kind.Connect) devices.trust(pairing.path)
            onUi { if (!agent.answer(pairing, code) && code == null) later { devices.cancelPairing(pairing.path) } }
        }
    }
    override fun forget(device: BluetoothDevice) = later { devices.forget(device) }

    // -----------------------------------------------------------------------------------------
    // Notifications and tray
    // -----------------------------------------------------------------------------------------

    override fun closed(notice: Notice, reason: CloseReason) = notifier.closed(notice, reason)
    override fun invoke(notice: Notice, action: String) = notifier.invoke(notice, action)
    override fun activate(item: TrayItem) = later { notifier.activate(item) }
    override fun openMenu(item: TrayItem) = later { notifier.openMenu(item) }
    override fun choose(item: TrayItem, entry: TrayEntry) = later { notifier.choose(item, entry) }

    // -----------------------------------------------------------------------------------------
    // Clipboard: kept in memory, pictures in the session's own folder, which is no disk
    // -----------------------------------------------------------------------------------------

    private fun watchClipboard() {
        makeDirectories(clipFolder)
        for (old in listFiles(clipFolder)) if (old.startsWith("clip-")) unlink("$clipFolder/$old")
        listenTo("wl-paste --watch sh -c 'cat >/dev/null; echo \"\$CLIPBOARD_STATE\"'", '\n') { if (it == "data") readClip() }
    }

    private fun readClip() {
        val types = output("wl-paste --list-types").orEmpty().lines()
        // Password managers mark what they copy.
        if (types.any { "password" in it.lowercase() }) return
        val clip = if ("image/png" in types) {
            val part = "$clipFolder/part"
            output("umask 077; wl-paste --type image/png > ${quote(part)}") ?: return
            // Named by its content, so that copying it again finds the same one.
            val sum = output("sha256sum ${quote(part)}")?.take(16) ?: return
            val path = "$clipFolder/clip-$sum.png"
            rename(part, path)
            Clip("Picture", path)
        } else {
            val text = output("wl-paste --no-newline --type text | head -c 200000") ?: return
            Clip(text)
        }
        scope.launch { model.copied(clip) }
    }

    override fun copy(clip: Clip) = later {
        if (clip.picture != null) output("wl-copy --type image/png < ${quote(clip.picture)}")
        else feed("wl-copy --type 'text/plain;charset=utf-8'", clip.text.encodeToByteArray())
    }

    override fun dropped(clip: Clip) { clip.picture?.let { unlink(it) } }

    // -----------------------------------------------------------------------------------------
    // Wallpapers and monitors
    // -----------------------------------------------------------------------------------------

    private val animationFolder = (environment("XDG_DATA_HOME") ?: "$home/.local/share") + "/kpui-shell/animations"

    override fun readAnimation(name: String, then: (Lottie?) -> Unit) = aside {
        val found = if ('/' in name) null else try { readText("$animationFolder/$name")?.let(Lottie::parse) } catch (_: IllegalArgumentException) { null }
        onUi { then(found) }
    }

    // On a picture's thread: the folder may be on a disk that sleeps, or in the network.
    override fun readWallpapers() {
        val chosen = saved["wallpaperFolder"].orEmpty().ifEmpty { null }
        scope.launch {
            val (folder, all) = withContext(Threads.picture()) {
                // One that is not there now, such as on a stick, is used again once it is.
                val folder = listOfNotNull(chosen, environment("KPUI_SHELL_WALLPAPERS"), "$pictureFolder/Wallpapers", "$pictureFolder/wallpapers", "/usr/share/backgrounds").firstOrNull(::exists)
                folder to folder?.let(::picturesIn).orEmpty().map { Wallpaper("$folder/$it") }
            }
            model.wallpaperFolder = folder.orEmpty()
            model.ownFolder = chosen != null
            model.wallpapers = all
            if (screenSizes.isNotEmpty()) prepareWallpapers(after = if (model.panel == Panel.Wallpapers) 0L else BEFORE_PREPARING)
        }
    }

    override fun readFolder(path: String, then: (Folder?) -> Unit) {
        scope.launch { then(withContext(Threads.picture()) { folderAt(path, home) }) }
    }

    private var confirming: Job? = null
    /** The monitors as they were before the changes that wait to be kept, where the compositor's configuration is not written. */
    private var monitorsBefore = emptyList<Monitor>()

    override fun readMonitors() = later {
        val monitors = desktop.monitors()
        val file = desktop.monitorFile
        if (file == null) return@later onUi {
            model.monitors = monitors.orEmpty()
            model.monitorRules = monitors.orEmpty().map(::liveRule)
            model.monitorNote = "Until ${desktop.name} starts again: what is to stay belongs in its own configuration."
            model.monitorTrouble = if (monitors == null) "${desktop.name} does not tell of its monitors here (wlr-randr is missing)" else ""
        }
        val text = readText(file)
        onUi {
            model.monitors = monitors ?: return@onUi
            model.monitorRules = text?.let { MonitorConfig.parse(it).rules }.orEmpty()
            model.monitorTrouble = if (text == null) "$file is not there, so nothing can be changed" else ""
        }
    }

    override fun applyMonitors(rules: List<MonitorRule>) {
        val before = model.monitors
        aside {
            val file = desktop.monitorFile
            if (file == null) {
                val changes = changedRules(rules, before)
                if (changes.isEmpty()) return@aside
                monitorsBefore = before
                val done = desktop.setMonitors(changes, before)
                onUi { model.monitorTrouble = if (done) "" else "${desktop.name} did not take every change" }
            } else {
                val old = readText(file) ?: return@aside
                val new = MonitorConfig.parse(old).write(rules)
                if (new == old) return@aside
                if (!writeText("$file.kpui-old", old) || !writeText(file, new)) return@aside onUi { model.monitorTrouble = "Could not write $file" }
                reloadMonitors(endedMirrors(MonitorConfig.parse(old).rules, rules))
            }
            rest(800)
            readMonitors()
            scope.launch {
                confirming?.cancel()
                confirming = scope.launch {
                    for (left in 15 downTo 1) { model.confirmSeconds = left; delay(1_000) }
                    confirming = null
                    keepMonitors(false)
                }
            }
        }
    }

    /**
     * Has the compositor read its configuration again. Hyprland (0.57) does not tell the programs of
     * a monitor that was a mirror until then, so it would stay without a bar, a background and
     * windows that know its scale: the [mirrors] go off once in between.
     */
    private suspend fun reloadMonitors(mirrors: List<String>) {
        desktop.reload()
        if (mirrors.isEmpty()) return
        rest(500)
        for (each in mirrors) desktop.switchOff(each)
        rest(500)
        desktop.reload()
    }

    override fun keepMonitors(keep: Boolean) {
        confirming?.cancel()
        confirming = null
        model.confirmSeconds = 0
        val now = model.monitors
        if (!keep) aside {
            val file = desktop.monitorFile
            if (file == null) desktop.setMonitors(changedRules(monitorsBefore.map(::liveRule), now), now)
            else {
                val tried = readText(file)?.let { MonitorConfig.parse(it).rules }.orEmpty()
                rename("$file.kpui-old", file)
                reloadMonitors(endedMirrors(tried, readText(file)?.let { MonitorConfig.parse(it).rules }.orEmpty()))
            }
            rest(800)
            readMonitors()
        }
    }

    override fun pickColor() = aside {
        // hyprpicker works in any compositor that lets a program copy the screen; without it, one point taken with slurp and grim.
        val picked = output("hyprpicker --format=hex") ?: output("at=\$(slurp -p) && grim -g \"\$at\" -t ppm - | magick - -format '#%[hex:p{0,0}]' info:")
        val color = picked?.trim()?.takeIf { it.isNotEmpty() } ?: return@aside
        feed("wl-copy --type 'text/plain;charset=utf-8'", color.encodeToByteArray())
        onUi { model.notify(Notice(-3, "Colour", color, "Copied")) }
    }

    override fun screenshot(kind: Screenshot) = aside {
        if (kind == Screenshot.Copy) {
            if (output("area=\$(slurp) && grim -g \"\$area\" - | wl-copy --type image/png") != null) onUi { model.notify(Notice(-2, "Screenshot", "Copied", "It is kept nowhere else", millis = 2_500)) }
            return@aside
        }
        val folder = "$pictureFolder/Screenshots"
        makeDirectories(folder)
        val file = "$folder/${output("date +%F_%H-%M-%S")?.trim() ?: return@aside}.png"
        val taken = when (kind) {
            Screenshot.Screen -> output("grim ${quote(file)}")
            Screenshot.Copy -> null
            // Escape ends slurp with a failure, and nothing is taken.
            Screenshot.Region -> output("area=\$(slurp) && grim -g \"\$area\" ${quote(file)}")
            Screenshot.Annotate -> output("grim - | satty --filename - --fullscreen --early-exit --copy-command wl-copy --output-filename ${quote(file)}")
        }
        if (taken == null || !exists(file)) return@aside
        if (kind != Screenshot.Annotate) output("wl-copy --type image/png < ${quote(file)}")
        // What was drawn on is copied by the tool itself, if its user asks for that.
        onUi { model.notify(Notice(-2, "Screenshot", if (kind == Screenshot.Annotate) "Saved" else "Saved and copied", file.substringAfterLast('/'), icon = file)) }
    }

    override fun opened(panel: Panel, page: Page) {
        look(page.takeIf { panel == Panel.Control })
        when {
            panel == Panel.Emoji -> if (model.emojis.isEmpty()) later {
                val list = EMOJI_FILES.firstNotNullOfOrNull { path -> readText(path)?.let(::parseEmojis)?.takeIf { it.isNotEmpty() } }.orEmpty()
                onUi { model.emojis = list }
            }
            panel == Panel.Monitors -> readMonitors()
            panel == Panel.Wallpapers -> readWallpapers()
            panel == Panel.Settings -> later {
                makeDirectories(animationFolder)
                val found = listFiles(animationFolder).filter { it.endsWith(".json", ignoreCase = true) && !it.startsWith('.') }.sortedBy { it.lowercase() }
                onUi { model.animations = found }
            }
            panel == Panel.Launcher -> scope.launch { model.apps = withContext(Threads.desk) { readApps() } }
            panel == Panel.Control && page == Page.Network -> aside { connections.readWifis(search = false); connections.readWifis(search = true) }
            panel == Panel.Control && page == Page.Bluetooth -> readBluetooth()
            panel == Panel.Control && page == Page.Audio -> readAudio()
        }
    }

    override fun closedPanel() = look(null)

    // -----------------------------------------------------------------------------------------
    // Weather, from open-meteo.com
    // -----------------------------------------------------------------------------------------

    private suspend fun readWeather(): Boolean {
        // The place somebody asked for, or else the time zone's city: no service is asked where this machine is.
        val place = savedPlace(saved["place"])
            ?: placeOfZone(readText("/usr/share/zoneinfo/zone1970.tab").orEmpty(), zone()) ?: return false
        val url = "https://api.open-meteo.com/v1/forecast?latitude=${place.second}&longitude=${place.third}&timezone=auto&forecast_days=7" +
            "&current=temperature_2m,apparent_temperature,is_day,weather_code,wind_speed_10m,wind_direction_10m" +
            "&hourly=temperature_2m,weather_code&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset,uv_index_max"
        val now = now()
        fun two(value: Int) = value.toString().padStart(2, '0')
        val weather = output("curl -fsS --max-time 20 --url ${quote(url)}")?.let { parseWeather(it, place.first, "${now.year}-${two(now.month)}-${two(now.day)}T${two(now.hour)}") }
        onUi { if (weather != null) { model.weather = weather; model.followNight() }; model.weatherTrouble = if (weather == null) "The weather could not be read" else "" }
        return weather != null
    }

    private fun zone(): String = linkTarget("/etc/localtime")?.substringAfter("zoneinfo/").orEmpty()

    override fun findPlace(name: String) = aside {
        val answer = output("curl -fsS --max-time 20 --url ${quote("https://geocoding-api.open-meteo.com/v1/search?count=1&language=en&name=${encoded(name)}")}")
        val found = parseJson(answer ?: return@aside onUi { model.weatherTrouble = "The place could not be looked up" }).at("results", 0)
        val latitude = found.at("latitude") as? Double ?: return@aside onUi { model.weatherTrouble = "No place called $name" }
        val longitude = found.at("longitude") as? Double ?: return@aside onUi { model.weatherTrouble = "No place called $name" }
        // Between tabs in the settings, so none in the name.
        val label = listOfNotNull(found.at("name") as? String, found.at("country") as? String).joinToString(", ").replace('\t', ' ').shortened(120)
        onUi { save("place", "$label\t$latitude\t$longitude") }
        readWeather()
    }

    // -----------------------------------------------------------------------------------------
    // The machine
    // -----------------------------------------------------------------------------------------

    private var busyBefore = 0L
    private var allBefore = 0L
    private var bytesBefore: Pair<Long, Long>? = null
    private var readAt = 0L
    private val sensor = listFiles("/sys/class/hwmon").map { "/sys/class/hwmon/$it" }.firstOrNull { firstLine("$it/name") in setOf("coretemp", "k10temp", "zenpower") }

    private suspend fun readLoad() {
        // Read only while its page shows: what was counted before a pause says nothing about now.
        val fresh = millis() - readAt > 3_000
        if (fresh) { allBefore = 0L; bytesBefore = null }
        val times = firstLine("/proc/stat")?.split(' ')?.mapNotNull { it.toLongOrNull() } ?: return
        // user nice system idle iowait irq softirq steal; the guests' are counted in user already.
        val all = times.take(8).sum()
        val busy = all - times[3] - times[4]
        val cpu = if (allBefore == 0L || all == allBefore) null else (busy - busyBefore).toFloat() / (all - allBefore)
        busyBefore = busy
        allBefore = all
        val memory = memory()
        val share = 1f - (memory["MemAvailable"] ?: 0f) / (memory["MemTotal"] ?: return)

        // Real network cards only: what goes through a bridge or a VPN would count twice.
        val cards = readText("/proc/net/dev").orEmpty().lines().drop(2).filter { ':' in it && exists("/sys/class/net/${it.substringBefore(':').trim()}/device") }
            .map { line -> line.substringAfter(':').trim().split(Regex("\\s+")).map { it.toLongOrNull() ?: 0L } }
        val bytes = cards.sumOf { it[0] } to cards.sumOf { it[8] }
        val seconds = (millis() - readAt) / 1000f
        val before = bytesBefore
        readAt = millis()
        bytesBefore = bytes
        val heat = sensor?.let { firstLine("$it/temp1_input")?.toIntOrNull()?.div(1000) }
        onUi {
            if (fresh) model.clearLoad()
            if (cpu != null) model.addLoad(cpu, share)
            if (before != null) model.addTraffic(((bytes.first - before.first) / seconds).coerceAtLeast(0f), ((bytes.second - before.second) / seconds).coerceAtLeast(0f))
            model.temperature = heat
        }
    }

    /** /proc/meminfo in kB. */
    private fun memory(): Map<String, Float> = readText("/proc/meminfo").orEmpty().lines().mapNotNull { line ->
        line.substringAfter(':').trim().substringBefore(' ').toFloatOrNull()?.let { line.substringBefore(':') to it }
    }.toMap()

    private suspend fun readFacts() {
        val memory = memory()
        fun used(total: String, free: String): String {
            val all = (memory[total] ?: 0f) / 1048576f
            val left = (memory[free] ?: 0f) / 1048576f
            return "${((all - left) * 10).roundToInt() / 10f} / ${(all * 10).roundToInt() / 10f} GiB"
        }
        val seconds = firstLine("/proc/uptime")?.substringBefore('.')?.toLongOrNull() ?: 0L
        val disk = usedAndSize("/")
        val name = readText("/etc/os-release").orEmpty().lines().firstOrNull { it.startsWith("PRETTY_NAME=") }?.substringAfter('=')?.trim('"')
        val processor = readText("/proc/cpuinfo").orEmpty().lines().firstOrNull { it.startsWith("model name") }?.substringAfter(':')?.trim()?.replace(Regex("\\((R|TM)\\)"), "")
        val version = desktop.version()
        val facts = Facts(
            environment("USER").orEmpty(), firstLine("/proc/sys/kernel/hostname").orEmpty(), duration(seconds),
            listOfNotNull(name?.let { "System" to it }, "Kernel" to firstLine("/proc/sys/kernel/osrelease").orEmpty(), version?.let { desktop.name to it }, processor?.let { "Processor" to it }),
            listOfNotNull(
                "Load" to firstLine("/proc/loadavg").orEmpty().split(' ').take(3).joinToString(" / "), "Memory" to used("MemTotal", "MemAvailable"),
                "Swap" to used("SwapTotal", "SwapFree"), disk?.let { (used, size) -> "Disk" to "${(used / 1e9).roundToInt()} / ${(size / 1e9).roundToInt()} GB" },
            ),
        )
        onUi { model.facts = facts }
    }

    /** The days' and months' names in the language the system writes dates in. */
    private fun useLocalNames() = memScoped {
        setlocale(LC_TIME, "") ?: return@memScoped
        val buffer = allocArray<ByteVar>(128)
        val date = alloc<tm>()
        fun name(format: String): String { strftime(buffer, 128u, format, date.ptr); return buffer.toKString() }
        // C counts from Sunday.
        WEEKDAYS = (1..7).map { date.tm_wday = it % 7; name("%A") }
        MONTHS = (0..11).map { date.tm_mon = it; name("%B") }
    }

    private fun now(): ClockTime = memScoped {
        val seconds = alloc<time_tVar>()
        time(seconds.ptr)
        val local = alloc<tm>()
        localtime_r(seconds.ptr, local.ptr)
        // C counts weekdays from Sunday, months from 0 and years from 1900.
        ClockTime(local.tm_year + 1900, local.tm_mon + 1, local.tm_mday, (local.tm_wday + 6) % 7, local.tm_hour, local.tm_min)
    }

    private fun millis(): Long = memScoped {
        val time = alloc<timespec>()
        clock_gettime(CLOCK_MONOTONIC, time.ptr)
        time.tv_sec * 1_000L + time.tv_nsec / 1_000_000L
    }

    private fun millisToNextMinute(): Long = memScoped {
        val time = alloc<timespec>()
        clock_gettime(CLOCK_REALTIME, time.ptr)
        60_000L - (time.tv_sec % 60) * 1_000L - time.tv_nsec / 1_000_000L + 5L
    }

    private companion object {
        /** There is no standard place for their names; other shells bring a list. */
        val EMOJI_FILES = listOfNotNull(environment("KPUI_SHELL_EMOJI"), "/usr/share/noctalia/assets/emoji.json")
        /** The second of the two times [idle_open] waits for. */
        const val SCREENS_OFF = 1
        const val AWAY_MILLIS = 30_000

        /** The second of the two times [watchAway] waits for: who listens to music looks at nothing else for a while. */
        const val GONE = 1
        const val GONE_MILLIS = 300_000
        const val LOGIN = "org.freedesktop.login1"
        /** How long the lock screen has to say that it locked: it takes under a second where it works. */
        const val LOCK_WAIT_MILLIS = 10_000L

        /** How long another lock program is given before it is asked whether it still runs. */
        const val LOCKER_SETTLE_MILLIS = 800L
        const val MPRIS_PATH = "/org/mpris/MediaPlayer2"
        const val MPRIS_PLAYER = "org.mpris.MediaPlayer2.Player"

        /** How often what is told anyway is looked at all the same, in milliseconds. */
        const val FALLBACK = 300_000L

        /** The machine has better things to do while it starts. */
        const val BEFORE_PREPARING = 20_000L

        /** A file for a large screen takes some megabytes; those after so many wallpapers are made when they are chosen. */
        const val MOST_PREPARED = 40
        const val NEVER = Long.MAX_VALUE

        /** What a shell and setpriv end with when there is no such program. */
        const val NOT_FOUND = 127
    }
}

/** What to do when nobody is there any more, or somebody again. C calls it back through a function that can hold nothing itself. */
private var whenIdle: (which: Int, idle: Boolean) -> Unit = { _, _ -> }

/** The same for [LinuxShell.watchAway]. */
private var whenAway: (which: Int, away: Boolean) -> Unit = { _, _ -> }
