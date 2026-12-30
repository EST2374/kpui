package dev.kpui.shell.phone

import dev.kpui.*
import dev.kpui.shell.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/** How high the status bar is, and the strip at the foot that swipes begin on. */
const val PHONE_BAR = 32
const val PHONE_STRIP = 20

/** How a surface goes on once the finger let go. */
internal val PULL_SPRING = Spring(320)

/**
 * A surface that a finger pulls over the screen and pushes away again: the panel under the
 * status bar, the home screen, the list of apps. It is somewhere between 0, away, and 1, all
 * there; while a finger has it, it is where the finger is.
 */
class Pull(open: Boolean = false) : Entity() {
    var open by state(open)
        private set

    /** Where the finger holds it, below 0 while none does. */
    private var at by state(-1f)

    /** How fast the finger let go, in parts of the way a second. */
    var speed by state(0f)
        private set

    /** Whether any of it may be seen: also on its way out, which takes a moment. */
    var showing by state(open)
        private set
    private var leaving: Job? = null

    val held: Boolean get() = at >= 0f
    val target: Float get() = if (held) at else if (open) 1f else 0f

    fun hold(share: Float) {
        appear()
        at = share.coerceIn(0f, 1f)
    }

    /** The finger let go at [speed]: a flick decides by its direction, a slow pull by how far it came. */
    fun letGo(speed: Float) {
        if (!held) return
        val far = if (open) at > 1f - TURN else at > TURN
        settle(if (speed > FLING) true else if (speed < -FLING) false else far, speed)
    }

    /** The system took the finger away. */
    fun cancel() { if (held) settle(open, 0f) }

    fun show() {
        appear()
        settle(true, 0f)
    }

    fun hide() { if (showing) settle(false, 0f) }

    private fun appear() {
        leaving?.cancel()
        leaving = null
        showing = true
    }

    private fun settle(to: Boolean, speed: Float) {
        this.speed = speed
        open = to
        at = -1f
        leaving?.cancel()
        leaving = if (to) null else launch {
            delay(REST_MILLIS)
            showing = false
        }
    }

    internal companion object {
        /** The part of the way a slow pull must cover to turn it. */
        const val TURN = 0.18f

        /** How fast a flick decides by its direction, in parts of the way a second. */
        const val FLING = 0.5f

        /** Longer than [PULL_SPRING] takes. */
        const val REST_MILLIS = 600L
    }
}

/** A tile of the panel under the status bar: something that is on or off. */
class PhoneTile(val id: String, val icon: String, val title: String, val detail: String, val on: Boolean, val tap: () -> Unit)

/**
 * The shell on a phone: what is pulled over what, and whether it is locked. All it shows of the
 * system is the desktop shell's [ShellModel]. It opens to a [pin], to a [password], to
 * either where there are both, and to a swipe where there is neither.
 */
class PhoneModel(val shell: ShellModel, locked: Boolean = false) : Entity() {
    var pin by state<LockModel?>(null)

    /** The one of the user's account. */
    var password by state<LockModel?>(null)

    val secured: Boolean get() = pin != null || password != null

    /** Whether the lock screen asks for the [password] now, not for the [pin]. */
    var asksPassword by state(false)

    /** Whether it has a field for letters then, not the keypad: many a phone's password is digits only. */
    var letters by state(true)

    /** Whether a field for letters is what the lock screen asks with. */
    val showsField: Boolean get() = (asksPassword || pin == null) && letters

    /** The panel under the status bar. */
    val shade = Pull()

    /** The home screen, over the app in front. */
    val home = Pull(open = true)

    /** All the apps, over the home screen. */
    val drawer = Pull()

    /** What the lock screen opens with, over its clock. */
    val keypad = Pull()

    var locked by state(locked)
        private set

    /** What is looked for in the [drawer]. */
    var query by state("")

    /** The app that was opened last, for what has no windows of its own to show it. */
    var front by state<App?>(null)
        private set

    fun open(app: App) {
        front = app
        shell.launch(app)
        leaveDrawer()
        home.hide()
    }

    fun leaveDrawer() {
        drawer.hide()
        query = ""
    }

    /** What a swipe up at the foot of the screen comes to in the end: the home screen and nothing over it. */
    fun goHome() {
        shade.hide()
        leaveDrawer()
        home.show()
    }

    fun lockNow() {
        shade.hide()
        leaveDrawer()
        keypad.hide()
        asksPassword = pin == null
        letters = true
        locked = true
    }

    /** Called once the right PIN was given, or by the swipe where there is none. */
    fun unlock() {
        keypad.hide()
        locked = false
    }

    /** The apps for the home screen: those kept in the dock, then what is used most, then the rest. */
    val favourites: List<App>
        get() = (shell.kept.mapNotNull { name -> shell.apps.find { it.name == name } } + shell.recent + shell.apps).distinctBy { it.name }

    /** The notification that came just now, below the status bar while [peek] shows it. */
    var headsUp by state<Notice?>(null)
        private set
    val peek = Pull()

    init {
        observe { followToasts() }
        observe(shell) { followToasts() }
        observe(shade) { followToasts() }
    }

    /** While the panel is there it tells of everything itself, and a locked phone tells of nothing. */
    private fun followToasts() {
        val now = if (locked || shade.showing) null else shell.shownToasts.firstOrNull()
        if (now == null) { if (peek.open) peek.hide() } else if (now != headsUp || !peek.open) {
            headsUp = now
            peek.show()
        }
    }

    val tiles: List<PhoneTile>
        get() = buildList {
            shell.wifiOn?.let { on ->
                val name = shell.network.takeIf { it.kind == Network.Kind.Wifi }?.name
                add(PhoneTile("wifi", ShellIcons.Wifi, "Wi-Fi", if (!on) "Off" else name ?: "Not connected", on, shell::toggleWifi))
            }
            shell.bluetooth?.let { now ->
                val name = now.devices.firstOrNull { it.connected }?.name
                add(PhoneTile("bluetooth", ShellIcons.Bluetooth, "Bluetooth", if (!now.on) "Off" else name ?: "On", now.on, shell::toggleBluetooth))
            }
            add(PhoneTile("quiet", ShellIcons.Quiet, "Do not disturb", if (shell.quiet) "On" else "Off", shell.quiet, shell::toggleQuiet))
            if (shell.volume != null) add(PhoneTile("sound", if (shell.muted) ShellIcons.Muted else ShellIcons.Volume, "Sound", if (shell.muted) "Muted" else "On", !shell.muted, shell::toggleMuted))
            add(PhoneTile("night", ShellIcons.Moon, "Night light", if (shell.nightLight) "On" else "Off", shell.nightLight, shell::toggleNightLight))
            if (SAVER in shell.profiles) {
                val on = shell.profile == SAVER
                add(PhoneTile("saver", ShellIcons.Battery, "Save power", if (on) "On" else "Off", on) {
                    shell.chooseProfile(if (on) shell.profiles.firstOrNull { it == "balanced" } ?: shell.profiles.first { it != SAVER } else SAVER)
                })
            }
        }

    private companion object {
        const val SAVER = "power-saver"
    }
}
