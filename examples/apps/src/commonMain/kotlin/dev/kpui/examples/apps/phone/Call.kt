package dev.kpui.examples.apps.phone

import dev.kpui.Entity
import dev.kpui.examples.apps.Dates
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/** Where a call is, as the call screen tells it (APPS-ROADMAP.md, T3). */
enum class CallPhase {
    /** An outgoing call that the other side has not answered yet. */
    Dialing,

    /** A call coming in, waiting for answer or decline. */
    Ringing,

    /** Both sides talk; the timer runs. */
    Active,

    /** Held by this phone. */
    Holding,

    /** Over; the screen shows it for a moment and closes. */
    Ended,
}

/** What kind of thing plays a call (APPS-ROADMAP.md, T5). */
enum class AudioRouteKind {
    /** The phone at the ear. */
    Earpiece,

    /** The phone's loudspeaker. */
    Speaker,

    /** Headphones on a cable. */
    Wired,

    /** Headphones, a car or a speaker over Bluetooth. */
    Bluetooth,

    /** Anything else the phone offers, such as a watch that takes the call over. */
    Other,
}

/**
 * One place a call can be heard and spoken at. The phone's own two and a cable are named here,
 * in the apps' language; a Bluetooth device keeps the name its owner knows it by.
 *
 * @property id what the platform knows it by, so two Bluetooth devices stay two.
 * @property name the platform's name for it, used for [AudioRouteKind.Bluetooth] and
 *   [AudioRouteKind.Other].
 */
data class AudioRoute(val id: String, val kind: AudioRouteKind, val name: String = "") {
    /** What the screen calls it. */
    val label: String
        get() = when (kind) {
            AudioRouteKind.Earpiece -> "Phone"
            AudioRouteKind.Speaker -> "Speaker"
            AudioRouteKind.Wired -> "Headphones"
            AudioRouteKind.Bluetooth -> name.ifBlank { "Bluetooth" }
            AudioRouteKind.Other -> name.ifBlank { "Other device" }
        }

    companion object {
        /** The phone at the ear, where a platform tells no routes of its own. */
        val Earpiece = AudioRoute("earpiece", AudioRouteKind.Earpiece)

        /** The phone's loudspeaker, where a platform tells no routes of its own. */
        val Speaker = AudioRoute("speaker", AudioRouteKind.Speaker)
    }
}

/**
 * What the call screen asks of the call it shows. Android's `InCallService` fills it with a
 * `android.telecom.Call`; the tests and the screenshots with [SampleCallControl].
 */
interface CallControl {
    fun answer()
    fun decline()
    fun hangUp()
    fun mute(on: Boolean)

    /** Plays the call at [route], one of those the platform told with [CallModel.showAudio]. */
    fun route(route: AudioRoute)

    /** Holds the call or takes it up again; taking a held one up holds the one that went on. */
    fun hold(on: Boolean)

    /** Sends [key] as a tone to the other side, for the menus of hotlines. */
    fun tone(key: Char)

    /** Joins the call with the other one the phone has, so that all three hear each other. */
    fun merge()

    /** Opens the place to call somebody else from, while this call goes on. */
    fun addCall()
}

/**
 * Somebody of a call that is not the one name at the top of the screen: the other call beside
 * the one shown, or one of the people of a conference.
 *
 * @property control what ends, holds or takes up their call; `null` for somebody of a
 *   conference whom the network does not let go alone.
 * @property phase where their call is; of a conference's people always that of the conference.
 * @property holds whether the phone can put this call on hold, which it does when another one
 *   is answered.
 */
class CallParty(
    val control: CallControl?,
    val number: String,
    val name: String?,
    val phase: CallPhase = CallPhase.Active,
    val holds: Boolean = true,
) {
    /** The name, the number, or that there is neither. */
    val who: String get() = name ?: number.ifEmpty { "Unknown number" }
}

/** A [CallControl] that notes what it was asked, for the tests. */
class SampleCallControl : CallControl {
    /** What was asked, oldest first: `"answer"`, `"mute on"`, `"route Speaker"`, `"tone 5"` … */
    val asked = ArrayList<String>()

    override fun answer() { asked += "answer" }
    override fun decline() { asked += "decline" }
    override fun hangUp() { asked += "hang up" }
    override fun mute(on: Boolean) { asked += "mute ${if (on) "on" else "off"}" }
    override fun route(route: AudioRoute) { asked += "route ${route.label}" }
    override fun hold(on: Boolean) { asked += "hold ${if (on) "on" else "off"}" }
    override fun tone(key: Char) { asked += "tone $key" }
    override fun merge() { asked += "merge" }
    override fun addCall() { asked += "add call" }
}

/**
 * The call the call screen shows (T3). The platform writes what the network says with [show],
 * the screen reads it and asks [control] for what the user taps. A button changes the state
 * only when the platform reports the change, so the screen never claims what did not happen;
 * mute and where the call is heard are the exception, since the phone sets those itself at
 * once, and [showAudio] puts right what it did not.
 *
 * A phone can have two calls (T5): the one on the screen and [others], of which one waits on
 * hold or is the one that went on when the shown one rang. Calls joined into a conference are
 * one call here, with its [people].
 */
class CallModel(private val dates: Dates) : Entity() {
    /** The call shown, or `null` when there is none. */
    var control: CallControl? by state(null)
        private set

    /** The number as the phone shows it; empty for a hidden caller. */
    var number: String by state("")
        private set

    /** The contact's name, when the number is one of them. */
    var name: String? by state(null)
        private set

    var phase: CallPhase by state(CallPhase.Dialing)
        private set

    var muted: Boolean by state(false)
        private set

    /** Where the call can be heard: the phone's own two until the platform says otherwise. */
    var routes: List<AudioRoute> by state(listOf(AudioRoute.Earpiece, AudioRoute.Speaker))
        private set

    /** Where it is heard now; `null` while the platform does not know. */
    var route: AudioRoute? by state(AudioRoute.Earpiece)
        private set

    /** Whether the list of [routes] is open. */
    var routesOpen: Boolean by state(false)

    /** Whether the call is on the phone's loudspeaker. */
    val speaker: Boolean get() = route?.kind == AudioRouteKind.Speaker

    /**
     * Whether there is more to choose from than the phone at the ear and its loudspeaker: then
     * the speaker button opens the list instead of switching between the two.
     */
    val choosesRoute: Boolean
        get() = routes.size > 2 || routes.any { it.kind == AudioRouteKind.Bluetooth || it.kind == AudioRouteKind.Other }

    /** The other calls the phone has at the same time (a held one, the one a ringing call interrupts). */
    var others: List<CallParty> by state(emptyList())
        private set

    /** Whether the call shown is several calls joined into one. */
    var conference: Boolean by state(false)
        private set

    /** The people of a conference, as far as the phone knows them. */
    var people: List<CallParty> by state(emptyList())
        private set

    /** Whether the call shown and the other one can be joined now. */
    var canMerge: Boolean by state(false)
        private set

    /** Whether the phone takes one more call from here now. */
    var canAdd: Boolean by state(false)
        private set

    /** Whether the keys for tones are open instead of the buttons. */
    var keypadOpen: Boolean by state(false)

    /** The tones sent during this call, shown above the keys. */
    var tones: String by state("")
        private set

    /** Seconds since the other side answered, while [phase] is active or held. */
    var seconds: Int by state(0)
        private set

    /** When the other side answered, in [Dates.now]'s milliseconds, or 0 before. */
    var connectedAt: Long = 0L
        private set
    private var ticking: Job? = null

    /**
     * The platform's report of the call: called whenever anything of it changes. [connectedAt]
     * is when it was answered, in [Dates.now]'s milliseconds, or 0 before.
     */
    fun show(
        control: CallControl,
        number: String,
        name: String?,
        phase: CallPhase,
        connectedAt: Long = 0L,
        muted: Boolean = this.muted,
        others: List<CallParty> = emptyList(),
        people: List<CallParty> = emptyList(),
        conference: Boolean = people.isNotEmpty(),
        canMerge: Boolean = false,
        canAdd: Boolean = false,
    ) {
        if (control != this.control) {
            keypadOpen = false
            tones = ""
        }
        // The list of routes belongs to a call that goes on; one that rings or is over has none.
        if (phase == CallPhase.Ringing || phase == CallPhase.Ended) routesOpen = false
        this.control = control
        this.number = number
        this.name = name
        this.phase = phase
        this.muted = muted
        this.others = others
        this.people = people
        this.conference = conference
        this.canMerge = canMerge
        this.canAdd = canAdd
        this.connectedAt = connectedAt
        tick()
        if ((phase == CallPhase.Active || phase == CallPhase.Holding) && connectedAt > 0) {
            if (ticking == null) ticking = launch {
                while (true) {
                    delay(1000 - (dates.now() - this@CallModel.connectedAt).mod(1000L))
                    tick()
                }
            }
        } else {
            ticking?.cancel()
            ticking = null
        }
    }

    /**
     * The platform's report of where calls can be heard and where they are: called whenever
     * headphones come or go, and after every change the screen or the phone itself made.
     */
    fun showAudio(routes: List<AudioRoute>, current: AudioRoute?) {
        this.routes = routes
        route = current
        // With nothing left to choose from, the list has no reason to stay.
        if (!choosesRoute) routesOpen = false
    }

    /** The phone has no call any more. */
    fun clear() {
        ticking?.cancel()
        ticking = null
        control = null
        others = emptyList()
        people = emptyList()
        conference = false
        routesOpen = false
    }

    private fun tick() {
        seconds = if (connectedAt > 0) ((dates.now() - connectedAt) / 1000).toInt().coerceAtLeast(0) else 0
    }

    /** Who the call is with: a conference, the name, the number, or that there is neither. */
    val who: String
        get() = if (conference) "Conference call" else name ?: number.ifEmpty { "Unknown number" }

    /** The line under the name: what the call is doing, or how long it lasts. */
    val status: String
        get() = when (phase) {
            CallPhase.Dialing -> "Calling…"
            CallPhase.Ringing -> if (others.isEmpty()) "Incoming call" else "Second call"
            CallPhase.Active -> callTimer(seconds)
            CallPhase.Holding -> "On hold · " + callTimer(seconds)
            CallPhase.Ended -> "Call ended"
        }

    /**
     * What the call's notification says under the name: [status] without the call's length,
     * which a notification posted once would show frozen at its first second. The notification
     * counts it itself, from [connectedAt].
     */
    val notice: String
        get() = when (phase) {
            CallPhase.Active -> "Ongoing call"
            CallPhase.Holding -> "On hold"
            else -> status
        }

    fun answer() { control?.answer() }

    fun decline() { control?.decline() }

    fun hangUp() { control?.hangUp() }

    fun toggleMute() {
        muted = !muted
        control?.mute(muted)
    }

    /**
     * The speaker button: between the loudspeaker and the phone at the ear (or the cable's
     * headphones), or the list where there is more to choose from.
     */
    fun toggleSpeaker() {
        if (choosesRoute) {
            routesOpen = true
            return
        }
        val next = if (speaker) {
            routes.firstOrNull { it.kind == AudioRouteKind.Wired }
                ?: routes.firstOrNull { it.kind == AudioRouteKind.Earpiece }
                ?: routes.firstOrNull { it.kind != AudioRouteKind.Speaker }
        } else {
            routes.firstOrNull { it.kind == AudioRouteKind.Speaker }
        }
        if (next != null) choose(next)
    }

    /** Plays the call at [next], one of [routes]. */
    fun choose(next: AudioRoute) {
        routesOpen = false
        if (next == route) return
        route = next
        control?.route(next)
    }

    fun toggleHold() { control?.hold(phase != CallPhase.Holding) }

    /** The call that waits on hold while the shown one goes on. */
    val held: CallParty? get() = if (phase == CallPhase.Ringing) null else others.firstOrNull { it.phase == CallPhase.Holding }

    /** Takes up the call on hold; the phone holds the one that went on. */
    fun swap() { held?.control?.hold(false) }

    /** Joins the call shown with the other one. */
    fun merge() { control?.merge() }

    /** Opens the place to call somebody else from. */
    fun addCall() { control?.addCall() }

    /** Ends the call of [party]: the one on hold, or one of a conference's people. */
    fun end(party: CallParty) { party.control?.hangUp() }

    /**
     * What a ringing call does to the one that goes on, said before it is answered: the phone
     * holds it. Nothing where there is no such call, or where the phone cannot hold it.
     */
    val answerHint: String?
        get() {
            if (phase != CallPhase.Ringing) return null
            val going = others.singleOrNull() ?: return null
            return if (going.phase == CallPhase.Active && going.holds) "Answering puts ${going.who} on hold" else null
        }

    /** A key of the open keypad: sends its tone. */
    fun tone(key: Char) {
        tones += key
        control?.tone(key)
    }

    override fun release() {
        clear()
        super.release()
    }
}

/** A call's length as the screen counts it: `0:07`, `12:30`, `1:02:03`. */
fun callTimer(seconds: Int): String {
    val s = seconds.coerceAtLeast(0)
    val h = s / 3600
    val m = s / 60 % 60
    val rest = (s % 60).toString().padStart(2, '0')
    return if (h > 0) "$h:${m.toString().padStart(2, '0')}:$rest" else "$m:$rest"
}
