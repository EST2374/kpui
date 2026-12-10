package dev.kpui.examples.apps.launcher

import dev.kpui.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/**
 * What the kids mode keeps between starts: whether it is on, the parents' PIN and the apps a child
 * may open, in the order chosen. Saved as the `kids` line of a [LauncherLayout].
 */
data class KidsState(
    val active: Boolean = false,
    val pin: String? = null,
    val apps: List<String> = emptyList(),
)

/** Which question the PIN pad asks, if it shows. */
enum class PinPad {
    /** It does not show. */
    Closed,

    /** A parent chooses the PIN that ends the kids mode. */
    Choose,

    /** The same PIN again, against a slip of the finger. */
    Confirm,

    /** The PIN, to leave the kids mode. */
    Unlock,
}

/**
 * The launcher's kids mode: a home screen with large tiles of the apps a parent chose and
 * nothing else (no drawer, no edit mode, no menus, no search), which only the parents' PIN ends.
 *
 * It is a comfort lock, not a security boundary: an app it lets open can lead elsewhere, and
 * the system's own controls (the notification shade, recent apps, settings) stay. A real lock
 * needs Android's device policies (lock task mode), which a home app alone does not get.
 *
 * It stays on across restarts of the launcher, so that switching the phone off and on does not
 * end it. After [MAX_TRIES] wrong PINs in a row the pad waits [WAIT_MILLIS] before it takes
 * the next.
 */
class KidsMode internal constructor(saved: KidsState, private val save: () -> Unit) : Entity() {
    /** Whether the kids mode is on. */
    var active by state(saved.active && saved.pin != null && saved.apps.isNotEmpty())
        private set

    /** The ids of the apps a child may open, in the order of the tiles. */
    var apps by state(saved.apps)
        private set

    private var pin: String? = saved.pin

    /** Whether the sheet where a parent picks the apps is open, from the launcher's settings. */
    var setupOpen by state(false)
        private set

    /** What the PIN pad asks. */
    var pad by state(PinPad.Closed)
        private set

    /** The digits typed into the PIN pad so far. */
    var entry by state("")
        private set

    /** A line under the PIN pad's dots: what went wrong, or how long to wait. */
    var message by state<String?>(null)
        private set

    /** Whether the PIN pad takes no digits for now, after too many wrong PINs. */
    var waiting by state(false)
        private set

    private var wrongTries = 0
    private var chosen: String? = null
    private var waitJob: Job? = null

    /** What [LauncherLayout] saves. */
    internal val saved: KidsState get() = KidsState(active, pin, apps)

    /** Opens the setup sheet with the apps chosen last time. */
    fun openSetup() {
        setupOpen = true
    }

    /** Closes the setup sheet (and its PIN pad) without starting the kids mode. */
    fun closeSetup() {
        setupOpen = false
        closePad()
    }

    /** Lets a child open [id], or no longer; a new app goes last. */
    fun toggle(id: String) {
        apps = if (id in apps) apps - id else apps + id
        save()
    }

    /** Whether [id] is one of the kids mode's apps. */
    fun allows(id: String): Boolean = id in apps

    /** Asks for a new PIN, the step after picking the apps; needs at least one app. */
    fun choosePin() {
        if (apps.isEmpty()) return
        open(PinPad.Choose)
    }

    /** Opens the PIN pad that ends the kids mode. */
    fun askToLeave() {
        if (active) open(PinPad.Unlock)
    }

    /** Closes the PIN pad without an answer. */
    fun closePad() {
        pad = PinPad.Closed
        entry = ""
        chosen = null
        if (!waiting) message = null
    }

    /** A digit on the PIN pad; the [PIN_LENGTH]th answers what it asks. */
    fun digit(d: Int) {
        if (pad == PinPad.Closed || waiting || entry.length >= PIN_LENGTH) return
        entry += d.toString()
        if (entry.length == PIN_LENGTH) answer(entry)
    }

    /** Takes back the last digit. */
    fun erase() {
        if (entry.isNotEmpty()) entry = entry.dropLast(1)
    }

    /** What the launcher does when it goes out of sight: a half-typed PIN is forgotten. */
    internal fun leave() {
        if (pad != PinPad.Closed) entry = ""
    }

    /** Uninstalled apps leave the kids mode; with none left it ends, or the screen would be empty. */
    internal fun keepOnly(installed: Set<String>) {
        val kept = apps.filter { it in installed }
        if (kept.size == apps.size) return
        apps = kept
        if (kept.isEmpty()) active = false
        save()
    }

    private fun open(question: PinPad) {
        pad = question
        entry = ""
        if (!waiting) message = null
    }

    private fun answer(typed: String) {
        entry = ""
        when (pad) {
            PinPad.Choose -> {
                chosen = typed
                pad = PinPad.Confirm
                message = null
            }
            PinPad.Confirm -> if (typed == chosen) {
                pin = typed
                chosen = null
                pad = PinPad.Closed
                setupOpen = false
                active = true
                message = null
                save()
            } else {
                chosen = null
                pad = PinPad.Choose
                message = "The PINs differ. Choose one again."
            }
            PinPad.Unlock -> if (typed == pin) {
                wrongTries = 0
                pad = PinPad.Closed
                active = false
                message = null
                save()
            } else {
                wrongTries++
                if (wrongTries >= MAX_TRIES) startWaiting() else message = "Wrong PIN"
            }
            PinPad.Closed -> {}
        }
    }

    private fun startWaiting() {
        waiting = true
        message = "Too many tries. Wait ${WAIT_MILLIS / 1000} seconds."
        waitJob?.cancel()
        waitJob = launch {
            delay(WAIT_MILLIS)
            waiting = false
            wrongTries = 0
            message = null
            waitJob = null
        }
    }

    companion object {
        /** How many digits a PIN has. */
        const val PIN_LENGTH = 4

        /** How many wrong PINs in a row the pad takes before it waits. */
        const val MAX_TRIES = 5

        /** How long the pad waits after [MAX_TRIES] wrong PINs. */
        const val WAIT_MILLIS = 30_000L
    }
}
