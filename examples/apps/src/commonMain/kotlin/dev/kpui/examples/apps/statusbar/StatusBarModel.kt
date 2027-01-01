package dev.kpui.examples.apps.statusbar

import dev.kpui.Color
import dev.kpui.Entity
import dev.kpui.Image
import dev.kpui.SettingsStore
import dev.kpui.Spring
import dev.kpui.examples.apps.phone.callTimer
import dev.kpui.examples.apps.settings.Change
import dev.kpui.examples.apps.settings.Knob
import dev.kpui.examples.apps.settings.PhoneSetting
import dev.kpui.examples.apps.settings.PhoneSettings
import dev.kpui.examples.apps.settings.PhoneState
import dev.kpui.examples.apps.settings.Quiet
import dev.kpui.examples.apps.settings.RingerMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlin.time.Clock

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

/** A notification as the bar and the panel show it; [key] names it to the platform. */
data class BarNotification(
    val key: String,
    val app: String,
    val title: String,
    val text: String = "",
    /** When it came, in words: "now", "5 min". */
    val age: String = "",
    val glyph: Image? = null,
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
    val actionGlyphs: List<Image?> = emptyList(),
    /**
     * What it belongs to, where its app posts several of a kind (a chat's messages, a shop's
     * parcels): those with the same name share a card until it is unfolded. Empty for one that
     * stands alone.
     */
    val group: String = "",
    /**
     * A few letters for the bar itself, from something that goes on right now: "08:52" when the
     * tram leaves, "2 stops" until one gets off. They stand beside the clock.
     */
    val live: String = "",
    /**
     * Where it counts from, in milliseconds since 1970, where the app has Android count for it
     * (a call's length, a stopwatch): the bar counts on from here every second, as the app
     * posts it only once. 0 for one that counts nothing.
     */
    val counting: Long = 0L,
    /** Whether it counts down to [counting] instead, as a timer does. */
    val countsDown: Boolean = false,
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

/** A button of a player beyond the usual three, as its app drew it: "like", "shuffle". */
data class MediaButton(val name: String, val glyph: Image)

/** The buttons every player has. */
enum class MediaKey { Previous, PlayPause, Next }

/** What plays on the phone, or was just paused: the player that a headphone's button would reach. */
data class BarMedia(
    val app: String,
    val title: String,
    val artist: String = "",
    val playing: Boolean = true,
    val cover: Image? = null,
    /** What it is heard on: "JBL Tune Flex". */
    val output: String = "",
    /** The song's length in milliseconds, 0 for one without an end (a radio). */
    val duration: Long = 0,
    val canSeek: Boolean = false,
    val canPrevious: Boolean = true,
    val canNext: Boolean = true,
    val buttons: List<MediaButton> = emptyList(),
    /** The [BarNotification.key] of the player's own notification, which its card stands for. */
    val note: String? = null,
)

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

    /** Puts the player's card below the bar on the screen, in a window of its own, or takes it off. */
    fun showMedia(shown: Boolean)

    /** Where the song is now, in milliseconds. */
    fun mediaPosition(): Long

    fun press(key: MediaKey)

    /** Presses the button at [index] of the player's [BarMedia.buttons]. */
    fun pressMedia(index: Int)

    fun seekMedia(position: Long)

    /** Opens the player's app. */
    fun openMedia()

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

/**
 * What the bar lies over where it is see-through: [light] asks for dark signs, and [uneven] for a
 * shade behind the white ones, since the picture may be bright there.
 */
data class Backdrop(val light: Boolean, val uneven: Boolean = !light)

/**
 * What the app in front shows where the bar lies, for the bar to look like it: its [color], and
 * whether that is [dark], which asks for light signs. Only kpui's own apps tell; Android does not
 * say it of others.
 */
data class BarGround(val color: Color, val dark: Boolean)

/**
 * Which of kpui's apps is in front and what it shows behind the bar, told by the apps as they come
 * and go. An app that is left goes on saying so after the next one is there, so only the word of
 * the one that spoke last counts. [changed] hears the ground the bar is to have, `null` where no
 * kpui app is in front.
 */
class BarGrounds(private val changed: (BarGround?) -> Unit) {
    private var front: Any? = null

    /** [app] is in front and shows [ground] there; `null` if it does not know or is not below the bar. */
    fun tell(app: Any, ground: BarGround?) {
        front = app
        changed(ground)
    }

    /** [app] cannot be seen any more. */
    fun left(app: Any) = leftIf { it == app }

    /** The apps that [gone] picks cannot be seen any more, as those of a process that ended. */
    fun leftIf(gone: (Any) -> Boolean) {
        if (front?.let(gone) != true) return
        front = null
        changed(null)
    }
}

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
class StatusBarModel(
    private val phone: PhoneSettings,
    private val platform: StatusBarPlatform,
    /** Milliseconds since 1970, for what counts ([BarNotification.counting]). */
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : Entity() {
    var status: BarStatus by state(BarStatus())

    /** What is posted, the most important first. */
    var notifications: List<BarNotification>
        get() = posted
        set(value) {
            posted = value
            keepCounting()
        }
    private var posted: List<BarNotification> by state(emptyList())

    /** The groups the user has unfolded, by name; all fold again when the panel goes. */
    var unfolded: Set<String> by state(emptySet())
        private set

    /**
     * [notifications] as the panel lists them: those of a group together, where the first of
     * them stood. The order within a group stays the phone's. The player's own notification is
     * not among them: its card says more.
     */
    val stacks: List<NoteStack>
        get() {
            val all = listed
            if (all.none { it.group.isNotEmpty() }) return all.map { NoteStack(it.key, listOf(it)) }
            val grouped = LinkedHashMap<String, MutableList<BarNotification>>()
            // A lone one is filed under a name that no group has.
            for (note in all) grouped.getOrPut(if (note.group.isEmpty()) "\u0000${note.key}" else note.group) { ArrayList() } += note
            return grouped.map { (name, notes) -> if (notes.size == 1) NoteStack(notes[0].key, notes) else NoteStack(name, notes) }
        }

    /** [notifications] but the one that [media] stands for. */
    val listed: List<BarNotification>
        get() = media?.note.let { note -> if (note == null) notifications else notifications.filter { it.key != note } }

    /** What goes on right now and has a word for the bar ([BarNotification.live]): the first there is. */
    val live: BarNotification?
        get() = notifications.firstOrNull { it.live.isNotEmpty() || it.counting > 0L && !it.clearable }

    /**
     * What [notification] has for the bar: its [BarNotification.live] words, or for one that
     * counts how long it goes on, "12:07".
     */
    fun liveText(notification: BarNotification): String =
        if (notification.counting > 0L) counted(notification) else notification.live

    /** When [notification] came, "5 min", or for one that counts, how far it has counted. */
    fun ageOf(notification: BarNotification): String =
        if (notification.counting > 0L) counted(notification) else notification.age

    private fun counted(notification: BarNotification): String {
        val gone = if (notification.countsDown) notification.counting - clock else clock - notification.counting
        // A timer shows the second it is in, as Android's does: 0:10 until ten seconds are left.
        val seconds = if (notification.countsDown) (gone + 999) / 1000 else gone / 1000
        return callTimer(seconds.coerceAtLeast(0L).toInt())
    }

    // The time the counting ones were last written for, a step a second while there are any.
    private var clock: Long by state(0L)
    private var counter: Job? = null

    private fun keepCounting() {
        val first = posted.firstOrNull { it.counting > 0L }
        if (first == null) {
            counter?.cancel()
            counter = null
            return
        }
        clock = now()
        if (counter != null) return
        counter = launch {
            while (true) {
                // On the second of what counts first, so its figure turns when Android's would.
                val counting = posted.firstOrNull { it.counting > 0L }?.counting ?: break
                delay(1000L - (now() - counting).mod(1000L))
                clock = now()
            }
            counter = null
        }
    }

    /** What plays, for the pill beside the clock and the card; `null` while no app has a player. */
    var media: BarMedia?
        get() = playing
        set(value) {
            if (value == playing) return
            playing = value
            // Before the pill goes: what it opened goes with it.
            if (value == null) closeMedia()
            followMedia()
            keepPill()
        }
    private var playing: BarMedia? by state(null)

    /** Where the song is, in milliseconds, while a card shows it. */
    var mediaPosition: Long by state(0L)
        private set

    /** Whether the pill with the song stands beside the clock. */
    var pill: Boolean by state(false)
        private set

    /** Whether the player's card is open below the bar, or on its way there. */
    var mediaOpen: Boolean by state(false)
        private set

    /** Whether that card is on the screen at all: open, or still closing. */
    var mediaShowing: Boolean by state(false)
        private set

    /** Whether kpui may read the notifications at all. */
    var notificationAccess: Boolean by state(true)

    /** Whether the flashlight is on; `null` on a phone without one. */
    var torch: Boolean? by state(null)

    /**
     * The wallpaper the bar shows through to, on the home screen; `null` elsewhere, where the
     * phone's own bar is still drawn below it and the bar covers it: in the colour of the app
     * there, where that is known ([ground]), else in the theme's.
     */
    var backdrop: Backdrop? by state(null)

    /** What the app in front shows where the bar lies, `null` where that is not known. */
    var ground: BarGround? by state(null)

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

    /** The speed the finger let go of the panel at, in panels a second, opening being positive. */
    var speed: Float by state(0f)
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
        settle(if (velocity > FLING) true else if (velocity < -FLING) false else far, velocity / screenHeight)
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
        hideMedia()
    }

    private fun show() {
        closing?.cancel()
        closing = null
        if (showing) return
        // The panel has the card in it.
        hideMedia()
        showing = true
        refresh()
        stopWatching = phone.watch(::changedElsewhere)
        platform.showPanel(true)
        followMedia()
    }

    private fun settle(open: Boolean, speed: Float = 0f) {
        this.speed = speed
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
        followMedia()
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
    // The player
    // -----------------------------------------------------------------------------------------

    private var following: Job? = null
    private var pillGoes: Job? = null
    private var mediaCloses: Job? = null

    /** A tap on the pill: opens the player's card below it, or closes it. */
    fun toggleMedia() {
        if (mediaOpen) closeMedia() else openMedia()
    }

    private fun openMedia() {
        if (media == null || showing) return
        mediaCloses?.cancel()
        mediaCloses = null
        mediaOpen = true
        if (!mediaShowing) {
            mediaShowing = true
            platform.showMedia(true)
        }
        followMedia()
    }

    fun closeMedia() {
        if (!mediaOpen) return
        mediaOpen = false
        mediaCloses = launch {
            delay(MEDIA_MILLIS.toLong())
            hideMedia()
        }
        keepPill()
    }

    private fun hideMedia() {
        mediaCloses?.cancel()
        mediaCloses = null
        mediaOpen = false
        if (!mediaShowing) return
        mediaShowing = false
        platform.showMedia(false)
        followMedia()
        keepPill()
    }

    // The position is asked for only while a card shows it, and once while the song rests.
    private fun followMedia() {
        following?.cancel()
        following = null
        val now = media ?: return
        if (!showing && !mediaShowing) return
        mediaPosition = platform.mediaPosition()
        if (now.playing) following = launch {
            while (true) {
                delay(POSITION_MILLIS)
                mediaPosition = platform.mediaPosition()
            }
        }
    }

    // A paused song keeps its pill for a while, to be played on; then the bar has the room.
    private fun keepPill() {
        pillGoes?.cancel()
        pillGoes = null
        val now = media
        when {
            now == null -> pill = false
            now.playing || mediaOpen -> pill = true
            pill -> pillGoes = launch {
                delay(PAUSED_MILLIS)
                pill = false
            }
        }
    }

    fun press(key: MediaKey) = platform.press(key)

    fun pressMedia(index: Int) = platform.pressMedia(index)

    /** Plays on from [position], in milliseconds. */
    fun seekMedia(position: Long) {
        val end = media?.duration ?: return
        // Shown at once, so that the line stays under the finger.
        mediaPosition = position.coerceIn(0, end)
        platform.seekMedia(mediaPosition)
    }

    fun openPlayer() {
        platform.openMedia()
        closeMedia()
        close()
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
        // Not the player's: its card is still there.
        val gone = listed.filter { it.clearable }
        notifications = notifications - gone.toSet()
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
        /** How long the panel glides the rest of its way, whatever speed the finger gave it. */
        const val GLIDE_MILLIS = 320

        /** Takes the panel in or out, from a finger's speed or from rest. */
        val SPRING = Spring(GLIDE_MILLIS)

        const val DEFAULT_BAR_HEIGHT = 28f
        private const val DEFAULT_SCREEN_HEIGHT = 800f

        /** The part of the screen a slow pull must cover to open or close the panel. */
        private const val TURN = 0.18f

        /** How fast a flick decides by its direction, in logical pixels a second. */
        private const val FLING = 400f
        private const val REST_MILLIS = 250L

        /** How long the player's card takes to come out of the pill, and back. */
        const val MEDIA_MILLIS = 200
        private const val POSITION_MILLIS = 500L

        /** How long a paused song keeps its pill in the bar. */
        const val PAUSED_MILLIS = 60_000L
    }
}
