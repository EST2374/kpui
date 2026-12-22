package dev.kpui.examples.apps.statusbar

import dev.kpui.Entity
import dev.kpui.Image
import dev.kpui.SettingsStore
import dev.kpui.examples.apps.settings.Change
import dev.kpui.examples.apps.settings.Knob
import dev.kpui.examples.apps.settings.PhoneSetting
import dev.kpui.examples.apps.settings.PhoneSettings
import dev.kpui.examples.apps.settings.PhoneState
import dev.kpui.examples.apps.settings.Quiet
import dev.kpui.examples.apps.settings.RingerMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/** What the bar shows of the phone itself; `null` is "not there" or "cannot be read". */
data class BarStatus(
    val time: String = "",
    val date: String = "",
    /** The battery's charge, 0 to 100. */
    val battery: Int? = null,
    val charging: Boolean = false,
    /** The Wi-Fi's strength, 0 to 4, while the phone is connected to one. */
    val wifi: Int? = null,
    /** The mobile network's strength, 0 to 4, while there is a SIM. */
    val mobile: Int? = null,
    /** "5G", "4G", shown while the data runs over it. */
    val mobileKind: String? = null,
    val airplane: Boolean = false,
    val doNotDisturb: Boolean = false,
    /** The phone vibrates or stays silent for a call. */
    val muted: Boolean = false,
)

/**
 * A notification's small icon in the two inks a bar writes with: kpui draws a picture as it is
 * and cannot tint it (FEEDBACK.md), so the platform draws it twice.
 */
class Glyph(val onDark: Image, val onLight: Image)

/** A notification as the bar and the panel show it; [key] names it to the platform. */
data class BarNotification(
    val key: String,
    val app: String,
    val title: String,
    val text: String = "",
    /** When it came, in words: "now", "5 min". */
    val age: String = "",
    val glyph: Glyph? = null,
    /** The sender's picture or a cover, where the app gives one. */
    val picture: Image? = null,
    /** Its buttons, by label; those that want text typed are left out. */
    val actions: List<String> = emptyList(),
    /** Whether the user may swipe it away; a running call or download may not be. */
    val clearable: Boolean = true,
    /**
     * The pictures of [actions], by their place, where the app shows its buttons as pictures: a
     * player's "previous", "pause", "next", whose words do not fit side by side.
     */
    val actionGlyphs: List<Glyph?> = emptyList(),
    /**
     * What it belongs to, where its app posts several of a kind (a chat's messages, a shop's
     * parcels): those with the same name share a card until it is unfolded. Empty for one that
     * stands alone.
     */
    val group: String = "",
) {
    /** Whether its buttons are shown as pictures: every one of them has one. */
    val hasPictureButtons: Boolean
        get() = actions.isNotEmpty() && actionGlyphs.size >= actions.size && actionGlyphs.take(actions.size).all { it != null }
}

/**
 * The notifications of one [BarNotification.group], the newest first, at the place of the first
 * of them; one that stands alone is a stack of one.
 */
data class NoteStack(val key: String, val notes: List<BarNotification>) {
    /** Whether a swipe may take any of it away. */
    val clearable: Boolean get() = notes.any { it.clearable }
}

/** The punch hole or notch at the top, in logical pixels from the left: the bar keeps out of it. */
data class Cutout(val left: Float, val right: Float)

/** What the bar asks of the phone. Android's is in `examples/android` (`StatusBarOverlay`). */
interface StatusBarPlatform {
    /** Puts the panel's window on the screen, or takes it off. */
    fun showPanel(shown: Boolean)

    /** Opens what [notification] is about. */
    fun open(notification: BarNotification)

    /** Presses the button at [index] of its [BarNotification.actions]. */
    fun act(notification: BarNotification, index: Int)

    fun dismiss(notification: BarNotification)

    /** Turns the flashlight on or off; its state comes back through [StatusBarModel.torch]. */
    fun setTorch(on: Boolean)

    /** Opens the phone's own panel: the way out of anything kpui's cannot do. */
    fun openSystemPanel()

    fun openSettings()

    /** Shows where the user allows kpui to read the notifications. */
    fun requestNotificationAccess()
}

/** The tiles of the panel, in the order shown. */
enum class QuickTile(val title: String) {
    Wifi("Wi-Fi"),
    Bluetooth("Bluetooth"),
    Torch("Flashlight"),
    Quiet("Do not disturb"),
    Sound("Sound"),
    Rotate("Auto-rotate"),
}

/** What the bar lies over where it is see-through; [light] asks for dark signs. */
data class Backdrop(val light: Boolean)

/** The one switch of the status bar, off until the user turns it on in the launcher's settings. */
object StatusBarSwitch {
    /** The settings store the launcher and the overlay share. */
    const val STORE = "statusbar"
    private const val ON = "on"

    fun isOn(store: SettingsStore): Boolean = store.boolean(ON) ?: false

    fun set(store: SettingsStore, on: Boolean) = store.set(ON, on)

    /** Calls [changed] whenever the switch is turned, wherever that happens. */
    fun observe(store: SettingsStore, changed: (Boolean) -> Unit) =
        store.observe(ON) { changed(it?.toBooleanStrictOrNull() ?: false) }
}

/**
 * kpui's own status bar and the panel that a pull on it opens (LAUNCHER-ROADMAP.md, H17). The
 * platform writes what it knows into [status], [notifications] and [torch]; the finger on the
 * bar and on the panel comes in through [pullBy], [pullTo] and [release]. The panel's switches
 * are the settings app's ([PhoneSettings]).
 */
class StatusBarModel(private val phone: PhoneSettings, private val platform: StatusBarPlatform) : Entity() {
    var status: BarStatus by state(BarStatus())

    /** What is posted, the most important first. */
    var notifications: List<BarNotification> by state(emptyList())

    /** The groups the user has unfolded, by name; all fold again when the panel goes. */
    var unfolded: Set<String> by state(emptySet())
        private set

    /**
     * [notifications] as the panel lists them: those of a group together, where the first of
     * them stood. The order within a group stays the phone's.
     */
    val stacks: List<NoteStack>
        get() {
            val all = notifications
            if (all.none { it.group.isNotEmpty() }) return all.map { NoteStack(it.key, listOf(it)) }
            val grouped = LinkedHashMap<String, MutableList<BarNotification>>()
            // A lone one is filed under a name that no group has.
            for (note in all) grouped.getOrPut(if (note.group.isEmpty()) "\u0000${note.key}" else note.group) { ArrayList() } += note
            return grouped.map { (name, notes) -> if (notes.size == 1) NoteStack(notes[0].key, notes) else NoteStack(name, notes) }
        }

    /** Whether kpui may read the notifications at all. */
    var notificationAccess: Boolean by state(true)

    /** Whether the flashlight is on; `null` on a phone without one. */
    var torch: Boolean? by state(null)

    /**
     * The wallpaper the bar shows through to, on the home screen; `null` elsewhere, where the
     * phone's own bar is still drawn below it and the bar covers it in the theme's colour.
     */
    var backdrop: Backdrop? by state(null)

    /** Where the cutout is, or `null`. */
    var cutout: Cutout? by state(null)

    /** The bar's height and the whole screen's, in logical pixels. */
    var barHeight: Float by state(DEFAULT_BAR_HEIGHT)
    var screenHeight: Float by state(DEFAULT_SCREEN_HEIGHT)

    /** What the panel keeps free at its bottom, for the gesture handle that lies over it. */
    var bottomInset: Float by state(0f)

    /** The phone's settings, read while the panel shows. */
    var settings: PhoneState by state(PhoneState())
        private set

    /** Whether the panel is open, or on its way there. */
    var open: Boolean by state(false)
        private set

    /** How far a finger holds the panel open, 0 to 1, or -1 while none does. */
    var pull: Float by state(-1f)
        private set

    /** Whether the panel is on the screen at all: open, held by a finger, or still closing. */
    var showing: Boolean by state(false)
        private set

    private var closing: Job? = null
    private var stopWatching: (() -> Unit)? = null
    private var refreshing: Job? = null

    /** The finger holds the panel's lower edge at [y], from the screen's top. */
    fun pullTo(y: Float) {
        show()
        pull = (y / screenHeight).coerceIn(0f, 1f)
    }

    /** The finger moved an open panel's edge by [dy] from the bottom, up being negative. */
    fun pullBy(dy: Float) = pullTo(screenHeight + dy)

    /**
     * The finger let go at [velocity] pixels a second, down being positive: a flick decides by
     * its direction, a slow pull by how far it came.
     */
    fun release(velocity: Float) {
        if (pull < 0f) return
        val far = if (open) pull > 1f - TURN else pull > TURN
        settle(if (velocity > FLING) true else if (velocity < -FLING) false else far)
    }

    /** The system took the finger away: the panel goes back to where it was. */
    fun cancelPull() {
        if (pull >= 0f) settle(open)
    }

    /** Opens the panel without a finger, as a swipe on the home screen or a screen reader does. */
    fun openPanel() {
        show()
        settle(true)
    }

    fun close() {
        if (showing) settle(false)
    }

    /** Takes the panel off at once: the screen went off, or the bar was turned off. */
    fun hideNow() {
        pull = -1f
        open = false
        hide()
    }

    private fun show() {
        closing?.cancel()
        closing = null
        if (showing) return
        showing = true
        refresh()
        stopWatching = phone.watch(::changedElsewhere)
        platform.showPanel(true)
    }

    private fun settle(open: Boolean) {
        pull = -1f
        this.open = open
        closing?.cancel()
        closing = if (open) null else launch {
            delay(GLIDE_MILLIS.toLong())
            hide()
        }
    }

    private fun hide() {
        closing?.cancel()
        closing = null
        refreshing?.cancel()
        stopWatching?.invoke()
        stopWatching = null
        if (!showing) return
        showing = false
        unfolded = emptySet()
        platform.showPanel(false)
    }

    /**
     * Reads the phone's settings. The panel does so each time it opens; a host does it once
     * before, or the first panel shows every switch as off until the answer is there.
     */
    fun refresh() {
        launch { settings = phone.state() }
    }

    // The slider's own changes come back here many times a second: read once they rest.
    private fun changedElsewhere() {
        refreshing?.cancel()
        refreshing = launch {
            delay(REST_MILLIS)
            settings = phone.state()
        }
    }

    // -----------------------------------------------------------------------------------------
    // Quick settings
    // -----------------------------------------------------------------------------------------

    /** Whether [tile] is lit. */
    fun isOn(tile: QuickTile): Boolean = when (tile) {
        QuickTile.Wifi -> settings.wifi == true
        QuickTile.Bluetooth -> settings.bluetooth == true
        QuickTile.Torch -> torch == true
        QuickTile.Quiet -> settings.doNotDisturb == true
        QuickTile.Sound -> settings.ringer == RingerMode.Sound
        QuickTile.Rotate -> settings.autoRotate == true
    }

    /** Where [tile] stands, in a word. */
    fun detail(tile: QuickTile): String = when (tile) {
        QuickTile.Torch -> if (torch == null) "Not on this phone" else onOff(isOn(tile))
        QuickTile.Quiet -> settings.quiet?.title ?: onOff(isOn(tile))
        QuickTile.Sound -> settings.ringer?.title ?: ""
        else -> onOff(isOn(tile))
    }

    private fun onOff(on: Boolean) = if (on) "On" else "Off"

    /**
     * Whether a tap on [tile] leaves for the system's page: Android lets no app switch the
     * Wi-Fi or turn Bluetooth off.
     */
    fun leaves(tile: QuickTile): Boolean = tile == QuickTile.Wifi || tile == QuickTile.Bluetooth

    fun tap(tile: QuickTile) {
        when (tile) {
            QuickTile.Wifi -> leaveFor(PhoneSetting.Wifi)
            QuickTile.Bluetooth -> leaveFor(PhoneSetting.Bluetooth)
            QuickTile.Torch -> torch?.let { platform.setTorch(!it) }
            QuickTile.Quiet -> change(Knob.DoNotDisturb, (if (isOn(tile)) Quiet.Off else Quiet.Priority).ordinal)
            QuickTile.Sound -> {
                val next = if (settings.ringer == RingerMode.Sound) RingerMode.Vibrate else RingerMode.Sound
                change(Knob.Ringer, next.ordinal)
            }
            QuickTile.Rotate -> change(Knob.AutoRotate, if (isOn(tile)) 0 else 1)
        }
    }

    /** Sets the brightness, 0 to 100 as the system's slider shows it. */
    fun setBrightness(value: Int) {
        // Shown at once, so that the slider stays under the finger.
        val before = settings
        settings = settings.copy(brightness = value)
        launch {
            val answer = phone.change(Knob.Brightness, value)
            if (answer != Change.Done) settings = before
            answered(answer)
        }
    }

    private fun change(knob: Knob, value: Int) {
        launch {
            val answer = phone.change(knob, value)
            if (answer == Change.Done) settings = phone.state()
            answered(answer)
        }
    }

    // What the user has to allow first is asked for on the system's page, under the panel.
    private fun answered(answer: Change) {
        if (answer is Change.Needs && phone.unlock(answer.grant)) close()
    }

    private fun leaveFor(setting: PhoneSetting) {
        if (phone.open(setting)) close()
    }

    // -----------------------------------------------------------------------------------------
    // Notifications
    // -----------------------------------------------------------------------------------------

    fun open(notification: BarNotification) {
        platform.open(notification)
        close()
    }

    fun act(notification: BarNotification, index: Int) = platform.act(notification, index)

    fun dismiss(notification: BarNotification) {
        if (!notification.clearable) return
        // Gone here at once; the platform's own list follows.
        notifications = notifications.filter { it.key != notification.key }
        platform.dismiss(notification)
    }

    /** Shows every notification of [stack] as a card of its own. */
    fun unfold(stack: NoteStack) {
        unfolded = unfolded + stack.key
    }

    fun fold(stack: NoteStack) {
        unfolded = unfolded - stack.key
    }

    /** Takes away what of [stack] may go: a swipe on the folded card means all of it. */
    fun dismiss(stack: NoteStack) {
        val gone = stack.notes.filter { it.clearable }
        if (gone.isEmpty()) return
        val keys = gone.mapTo(HashSet()) { it.key }
        notifications = notifications.filter { it.key !in keys }
        for (notification in gone) platform.dismiss(notification)
    }

    fun clearAll() {
        val gone = notifications.filter { it.clearable }
        notifications = notifications.filter { !it.clearable }
        for (notification in gone) platform.dismiss(notification)
    }

    fun openSystemPanel() {
        hideNow()
        platform.openSystemPanel()
    }

    fun openSettings() {
        platform.openSettings()
        close()
    }

    fun requestNotificationAccess() {
        platform.requestNotificationAccess()
        close()
    }

    companion object {
        /** How long the panel glides the rest of its way. */
        const val GLIDE_MILLIS = 240

        const val DEFAULT_BAR_HEIGHT = 28f
        private const val DEFAULT_SCREEN_HEIGHT = 800f

        /** The part of the screen a slow pull must cover to open or close the panel. */
        private const val TURN = 0.18f

        /** How fast a flick decides by its direction, in logical pixels a second. */
        private const val FLING = 400f
        private const val REST_MILLIS = 250L
    }
}
