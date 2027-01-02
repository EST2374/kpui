package dev.kpui.examples.apps.phone

import dev.kpui.*
import dev.kpui.examples.apps.Dates
import dev.kpui.examples.apps.contacts.Contact
import dev.kpui.examples.apps.contacts.PhoneNumbers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/**
 * A made-up line with somebody at its other end, for where there is no network to call with:
 * the phone app on a computer and in a browser. A call it is asked to place rings for a moment,
 * is answered and goes on until it is hung up, on the call screen of [call]; then it is in
 * [log]. Nothing leaves the computer. With [SampleLine] the "Call" button did nothing one could
 * see there, which read as a broken app.
 *
 * @property log where a call that is over is noted, as a phone notes it; `null` keeps none.
 * @param contacts the contacts as they are now, for the name on the call screen and in the log.
 */
class MadeUpCalls(
    private val dates: Dates,
    private val log: SampleCalls? = null,
    private val contacts: () -> List<Contact> = { emptyList() },
) : Entity(), PhoneLine, CallControl {
    /** The call that goes on, for a [CallView]; [PhoneWithCalls] shows it over the phone app. */
    val call = CallModel(dates)

    private val plain = SampleLine()
    private var number = ""
    private var name: String? = null
    private var placedAt = 0L
    private var connectedAt = 0L
    private var next: Job? = null
    private var noted = 0L

    override fun formatTyping(typed: String): String = plain.formatTyping(typed)

    override fun call(number: String, mayCall: Boolean) {
        // One call at a time: a second one ends the first, as hanging up would.
        if (call.control != null && call.phase != CallPhase.Ended) note()
        // What was typed is written as the phone's country writes it; a contact's number is written already.
        this.number = if (number.all { it.isDigit() || it == '+' }) formatTyping(number) else number
        name = contacts().firstOrNull { contact -> contact.numbers.any { PhoneNumbers.sameAnywhere(it.number, number) } }?.name
        placedAt = dates.now()
        connectedAt = 0L
        report(CallPhase.Dialing)
        then(ANSWERS) {
            connectedAt = dates.now()
            report(CallPhase.Active)
        }
    }

    override fun answer() {}

    override fun decline() = hangUp()

    override fun hangUp() {
        if (call.control == null || call.phase == CallPhase.Ended) return
        note()
        report(CallPhase.Ended)
        then(CLOSES) { call.clear() }
    }

    // The screen shows these two itself, as a phone that sets them at once.
    override fun mute(on: Boolean) {}

    override fun route(route: AudioRoute) {}

    override fun hold(on: Boolean) {
        if (call.phase == CallPhase.Active || call.phase == CallPhase.Holding) report(if (on) CallPhase.Holding else CallPhase.Active)
    }

    override fun tone(key: Char) {}

    // One made-up call at a time: the screen never offers these two.
    override fun merge() {}

    override fun addCall() {}

    private fun report(phase: CallPhase) = call.show(this, number, name, phase, connectedAt)

    private fun then(millis: Long, what: () -> Unit) {
        next?.cancel()
        next = launch {
            delay(millis)
            next = null
            what()
        }
    }

    private fun note() {
        val seconds = if (connectedAt > 0L) ((dates.now() - connectedAt) / 1000).toInt().coerceAtLeast(0) else 0
        log?.add(CallEntry(NOTED_FROM + noted++, number, CallType.Outgoing, placedAt, seconds, name))
    }

    override fun release() {
        next?.cancel()
        call.release()
        super.release()
    }

    companion object {
        /** How long the other side lets it ring, in milliseconds. */
        const val ANSWERS = 2_000L

        /** How long "Call ended" shows before the call screen goes. */
        const val CLOSES = 900L

        // Above the ids of the made-up log's own calls.
        private const val NOTED_FROM = 1_000_000L
    }
}

/**
 * The phone app [phone] with the call screen of [calls] over it while a made-up call goes on,
 * as a phone puts its call screen over whatever is open. The screen fades in, and out while it
 * says that the call has ended.
 */
class PhoneWithCalls(private val phone: PhoneView, private val calls: MadeUpCalls) : View() {
    private val screen = CallView(calls.call, skins = phone.skins)

    override fun render(): Element = div {
        relative(); col(); sizeFull()
        child(phone)
        val call = calls.call
        if (call.control != null) div {
            id("made-up-call"); absolute(); inset(0.px); col(); modal()
            // A phone would go to the app behind and keep the call. Here there is nowhere to go
            // with a call that nobody hears: back ends it, and the next back is the app's again.
            if (call.phase != CallPhase.Ended) onBack { calls.hangUp() }
            val leaving = call.phase == CallPhase.Ended
            animate(if (leaving) 0f else 1f, if (leaving) MadeUpCalls.CLOSES.toInt() else 200, if (leaving) Easing.EaseIn else Easing.EaseOut, from = 0f) { t -> opacity(t) }
            child(screen)
        }
    }
}
