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

/**
 * What the call screen asks of the call it shows. Android's `InCallService` fills it with a
 * `android.telecom.Call`; the tests and the screenshots with [SampleCallControl].
 */
interface CallControl {
    fun answer()
    fun decline()
    fun hangUp()
    fun mute(on: Boolean)
    fun speaker(on: Boolean)
    fun hold(on: Boolean)

    /** Sends [key] as a tone to the other side, for the menus of hotlines. */
    fun tone(key: Char)
}

/** A [CallControl] that notes what it was asked, for the tests. */
class SampleCallControl : CallControl {
    /** What was asked, oldest first: `"answer"`, `"mute on"`, `"tone 5"` … */
    val asked = ArrayList<String>()

    override fun answer() { asked += "answer" }
    override fun decline() { asked += "decline" }
    override fun hangUp() { asked += "hang up" }
    override fun mute(on: Boolean) { asked += "mute ${if (on) "on" else "off"}" }
    override fun speaker(on: Boolean) { asked += "speaker ${if (on) "on" else "off"}" }
    override fun hold(on: Boolean) { asked += "hold ${if (on) "on" else "off"}" }
    override fun tone(key: Char) { asked += "tone $key" }
}

/**
 * The call the call screen shows (T3). The platform writes what the network says with [show],
 * the screen reads it and asks [control] for what the user taps. A button changes the state
 * only when the platform reports the change, so the screen never claims what did not happen;
 * mute and speaker are the exception, since the phone sets those itself at once.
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

    var speaker: Boolean by state(false)
        private set

    /** Other calls the phone has at the same time (a held one, a second one waiting). */
    var others: Int by state(0)
        private set

    /** Whether the keys for tones are open instead of the buttons. */
    var keypadOpen: Boolean by state(false)

    /** The tones sent during this call, shown above the keys. */
    var tones: String by state("")
        private set

    /** Seconds since the other side answered, while [phase] is active or held. */
    var seconds: Int by state(0)
        private set

    private var connectedAt = 0L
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
        speaker: Boolean = this.speaker,
        others: Int = 0,
    ) {
        if (control != this.control) {
            keypadOpen = false
            tones = ""
        }
        this.control = control
        this.number = number
        this.name = name
        this.phase = phase
        this.muted = muted
        this.speaker = speaker
        this.others = others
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

    /** The phone has no call any more. */
    fun clear() {
        ticking?.cancel()
        ticking = null
        control = null
    }

    private fun tick() {
        seconds = if (connectedAt > 0) ((dates.now() - connectedAt) / 1000).toInt().coerceAtLeast(0) else 0
    }

    /** The line under the name: what the call is doing, or how long it lasts. */
    val status: String
        get() = when (phase) {
            CallPhase.Dialing -> "Calling…"
            CallPhase.Ringing -> "Incoming call"
            CallPhase.Active -> callTimer(seconds)
            CallPhase.Holding -> "On hold · " + callTimer(seconds)
            CallPhase.Ended -> "Call ended"
        }

    fun answer() { control?.answer() }

    fun decline() { control?.decline() }

    fun hangUp() { control?.hangUp() }

    fun toggleMute() {
        muted = !muted
        control?.mute(muted)
    }

    fun toggleSpeaker() {
        speaker = !speaker
        control?.speaker(speaker)
    }

    fun toggleHold() { control?.hold(phase != CallPhase.Holding) }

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
