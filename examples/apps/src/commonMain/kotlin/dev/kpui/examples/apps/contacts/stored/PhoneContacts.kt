package dev.kpui.examples.apps.contacts.stored

import dev.kpui.*
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.contacts.ContactPermissions
import kotlinx.coroutines.CancellationException

/** The part of the account screen that puts the server's contacts on the phone, and the phone's on the server ([PhoneBridge]). */
class PhoneContacts(private val bridge: PhoneBridge, private val asker: PlatformAsker) : Entity() {
    /** Whether the contacts are in the phone's store. */
    var on: Boolean by state(bridge.on)
        private set

    /** Whether something is being done that takes a while. */
    var busy: Boolean by state(false)
        private set

    /** How many contacts only the phone has; `null` until it was looked up. */
    var others: Int? by state(null)
        private set

    /** What the user should hear about the last tap, or `null`. */
    var message: String? by state(null)
        private set

    /** Looks again: the account may be gone, and contacts may have come. */
    fun refresh() {
        on = bridge.on
        if (!on || busy) return
        launch {
            others = try {
                bridge.others()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }

    /** Puts the contacts on the phone, or takes them off. */
    fun turn(to: Boolean) = work {
        if (to && !allowed()) return@work "Allow kpui to change the contacts, in the phone's settings for this app."
        val done = if (to) bridge.turnOn() else bridge.turnOff()
        if (done) null else FAILED
    }

    /** Copies what only the phone has to the server's contacts. */
    fun copyOthers() = work {
        if (!allowed()) return@work "Allow kpui to change the contacts, in the phone's settings for this app."
        val copied = bridge.copyOthers()
        if (copied == 0) "Nothing was copied." else counted(copied) + " copied."
    }

    private fun work(what: suspend () -> String?) {
        if (busy) return
        busy = true
        message = null
        launch {
            try {
                message = what()
                on = bridge.on
                others = if (on) bridge.others() else null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The phone's store refused, or a right went away meanwhile. What was done stays done.
                message = FAILED
            } finally {
                busy = false
            }
        }
    }

    private suspend fun allowed(): Boolean {
        val needed = listOf(READ, ContactPermissions.Write)
        val answers = asker.ask(PermissionRequest(needed))
        return needed.all { answers[it] == PermissionState.Granted }
    }

    /** Builds the part into [box], for [dev.kpui.backend.AccountView]. */
    internal fun show(box: Div) {
        box.div {
            val palette = theme.palette
            id("on-phone"); col(); gap(10.px); p(14.px); rounded(12.px); bg(palette.surface)
            div {
                // The whole row takes the tap; the switch keeps its own for the keyboard.
                id("on-phone-row"); row(); itemsCenter(); gap(12.px)
                if (!busy) { cursorPointer(); onClick { turn(!on) } }
                div {
                    col(); flex1(); minW(0.px); gap(2.px)
                    text("On this phone") { size(16.px); weight(FontWeight.SemiBold) }
                    text(if (on) "Calls, messages and every contacts app know them." else "Puts these contacts among the phone's, for calls, messages and every contacts app.") { size(13.px); color(palette.textMuted) }
                }
                switch(on, enabled = !busy, style = { id("on-phone-switch"); label("On this phone") }) { turn(it) }
            }
            val more = others ?: 0
            if (on && more > 0) {
                text((if (more == 1) "1 contact of this phone is" else "$more contacts of this phone are") + " not on the server yet. A copy goes there; the phone keeps its own.") { size(13.px); color(palette.textMuted) }
                button("Copy to the server", ButtonVariant.Default, enabled = !busy) { id("copy-others"); selfStart(); onClick { copyOthers() } }
            }
            val says = if (busy) "Working…" else message
            if (says != null) text(says) { size(13.px); color(palette.textMuted) }
        }
    }

    private fun counted(n: Int) = if (n == 1) "1 contact" else "$n contacts"

    private companion object {
        const val FAILED = "That did not work. Try again."
        const val READ = "android.permission.READ_CONTACTS"
    }
}
