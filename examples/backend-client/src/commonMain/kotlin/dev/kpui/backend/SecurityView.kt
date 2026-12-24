package dev.kpui.backend

import dev.kpui.*
import kotlinx.coroutines.CancellationException
import java.io.IOException

/**
 * What the signed-in account asks of who signs in to it, a part of [AccountView]: changing the
 * password, and turning the codes of an authenticator app on and off. Every step asks for the
 * password again, since the device may be in other hands than its owner's.
 */
internal class SecurityView(private val backend: Backend) : View() {
    /** What the panel below the heading is for; nothing is open at [None]. */
    private enum class Step { None, Password, TurnOn, Scan, NewCodes, TurnOff, Codes }

    private var step by state(Step.None)
    private var password by state("")
    private var new by state("")
    private var shown by state(false)
    private var others by state(false)
    private var code by state("")
    private var setup: TotpSetup? by state(null)

    // Made with the setup, not anew for each digit typed below it.
    private var setupCode: QrCode? = null
    private var codes: List<String> by state(emptyList())
    private var copied by state(false)
    private var busy by state(false)
    private var error: String? by state(null)

    // What was done last, until something else is opened.
    private var done: String? by state(null)
    private val firstField = FocusHandle()

    init {
        launch { backend.loadTotp() }
    }

    override fun render(): Element = div {
        col(); gap(8.px)
        val palette = theme.palette
        text("Security") { size(16.px); weight(FontWeight.SemiBold) }
        val totp = backend.totp
        if (totp != null) {
            text(
                when {
                    !totp.enabled -> "Signing in takes your password only. With an authenticator app it takes a code from your phone as well, so a stolen password is not enough."
                    totp.recoveryCodesLeft == 0 -> "Signing in takes a code of your authenticator app. No recovery codes are left: make new ones, or a lost phone locks you out."
                    else -> "Signing in takes a code of your authenticator app. ${totp.recoveryCodesLeft} recovery codes are left."
                },
            ) { size(13.px); color(palette.textMuted) }
        }
        done?.let { text(it) { size(13.px) } }
        if (step == Step.None) {
            div {
                row(); gap(10.px); wrap()
                button("Change password", ButtonVariant.Default) { id("change-password"); onClick { open(Step.Password) } }
                if (totp?.enabled == false) {
                    button("Use an authenticator app", ButtonVariant.Default) { id("totp-on"); onClick { open(Step.TurnOn) } }
                }
                if (totp?.enabled == true) {
                    button("New recovery codes", ButtonVariant.Default) { id("totp-codes"); onClick { open(Step.NewCodes) } }
                    button("Turn the app off", ButtonVariant.Default) { id("totp-off"); onClick { open(Step.TurnOff) } }
                }
            }
        } else {
            div {
                id("security-panel"); col(); gap(10.px); p(14.px); rounded(12.px); bg(palette.surface)
                when (step) {
                    Step.Password -> passwordPanel()
                    Step.TurnOn -> confirmPanel("Use an authenticator app", "Continue")
                    Step.Scan -> scanPanel()
                    Step.NewCodes -> confirmPanel("New recovery codes", "Make new codes", "The earlier ones stop working.")
                    Step.TurnOff -> confirmPanel("Turn the authenticator app off", "Turn off", "Your password alone is then enough to sign in.", danger = true)
                    Step.Codes -> codesPanel()
                    Step.None -> {}
                }
            }
        }
    }

    private fun Div.passwordPanel() {
        val palette = theme.palette
        text("Change password") { size(16.px); weight(FontWeight.SemiBold) }
        secret("Present password", password, "security-password", first = true) { password = it }
        secret("New password", new, "security-new", hint = "At least 10 characters", readable = shown) { new = it }
        checkbox(shown, "Show the new password", style = { id("security-show"); selfStart() }) { shown = it }
        checkbox(others, "Sign my other devices out", style = { id("security-others"); selfStart() }) { others = it }
        text("Do that if somebody else may know the old one.") { size(13.px); color(palette.textMuted) }
        ending("Change it", ready = password.isNotEmpty() && new.isNotEmpty())
    }

    // Asks for the password before a step, and says what the step does.
    private fun Div.confirmPanel(title: String, action: String, note: String? = null, danger: Boolean = false) {
        text(title) { size(16.px); weight(FontWeight.SemiBold) }
        if (note != null) text(note) { size(13.px); color(theme.palette.textMuted) }
        secret("Your password", password, "security-password", first = true) { password = it }
        ending(action, ready = password.isNotEmpty(), danger = danger)
    }

    private fun Div.scanPanel() {
        val palette = theme.palette
        val made = setup ?: return
        text("Add kpui to your authenticator app") { size(16.px); weight(FontWeight.SemiBold) }
        setupCode?.let {
            text("Scan this with the app, or with the camera of the phone that has it:") { size(13.px); color(palette.textMuted) }
            qrCode(it, "QR code for the authenticator app. The key below is the same.", 220.px)
        }
        text("Is the app on this device? Then enter this key there by hand:") { size(13.px); color(palette.textMuted) }
        text(made.secret.chunked(4).joinToString(" ")) { size(15.px); weight(FontWeight.SemiBold) }
        copyButton("Copy the key", made.secret)
        text("Code that the app shows now") { size(13.px); color(palette.textMuted) }
        textField(code, placeholder = "Six digits", enabled = !busy, style = {
            id("security-code"); minW(0.px); trackFocus(firstField); onSubmit { go() }
        }) { code = it }
        ending("Turn on", ready = code.isNotBlank())
    }

    private fun Div.codesPanel() {
        val palette = theme.palette
        text("Keep these recovery codes") { size(16.px); weight(FontWeight.SemiBold) }
        text("Without your phone, one of them signs you in, each only once. Write them down or keep them where your phone is not. They are not shown again.") {
            size(13.px); color(palette.textMuted)
        }
        div {
            id("recovery-codes"); col(); gap(4.px)
            for (one in codes) text(one) { size(15.px); weight(FontWeight.SemiBold) }
        }
        div {
            row(); gap(10.px); wrap()
            copyButton("Copy", codes.joinToString("\n"))
            button("I have kept them", ButtonVariant.Primary) { id("codes-kept"); onClick { close() } }
        }
    }

    private fun Div.copyButton(name: String, what: String) {
        button(if (copied) "Copied" else name, ButtonVariant.Default) {
            id("security-copy"); selfStart()
            onClick {
                it.window.clipboardText = what
                copied = true
            }
        }
    }

    private fun Div.secret(name: String, value: String, key: String, first: Boolean = false, hint: String = "", readable: Boolean = false, onChange: (String) -> Unit) {
        text(name) { size(13.px); color(theme.palette.textMuted) }
        textField(value, placeholder = hint, enabled = !busy, style = {
            id(key); minW(0.px)
            if (!readable) password()
            if (first) trackFocus(firstField)
            onSubmit { go() }
        }, onChange = onChange)
    }

    private fun Div.ending(action: String, ready: Boolean, danger: Boolean = false) {
        error?.let { text(it) { size(13.px); color(theme.palette.danger) } }
        div {
            row(); gap(10.px); wrap()
            button(if (busy) "One moment…" else action, if (danger) ButtonVariant.Danger else ButtonVariant.Primary, enabled = ready && !busy) {
                id("security-go"); onClick { go() }
            }
            button("Cancel", ButtonVariant.Default, enabled = !busy) { id("security-cancel"); onClick { close() } }
        }
    }

    private fun open(next: Step) {
        close()
        done = null
        step = next
        firstField.focus()
    }

    // Leaves no password, key or code behind in the view.
    private fun close() {
        step = Step.None
        password = ""; new = ""; code = ""
        setup = null
        setupCode = null
        codes = emptyList()
        shown = false; others = false; copied = false
        error = null
    }

    /** Does what the open panel is for, or says why not. */
    private fun go() {
        if (busy) return
        when (step) {
            Step.Password -> {
                if (password.isEmpty() || new.isEmpty()) return
                error = Backend.problemOf(new)
                if (error != null) return
                run("change passwords") {
                    val alone = others
                    backend.changePassword(password, new, alone)
                    close()
                    done = if (alone) "Your password is changed, and your other devices are signed out." else "Your password is changed. Your devices stay signed in."
                }
            }
            Step.TurnOn -> if (password.isNotEmpty()) run {
                setup = backend.startTotp(password).also { setupCode = QrCode.of(it.uri) }
                password = ""
                step = Step.Scan
                firstField.focus()
            }
            Step.Scan -> if (code.isNotBlank()) run {
                show(backend.confirmTotp(code))
            }
            Step.NewCodes -> if (password.isNotEmpty()) run {
                show(backend.renewRecoveryCodes(password))
            }
            Step.TurnOff -> if (password.isNotEmpty()) run {
                backend.disableTotp(password)
                close()
                done = "The authenticator app is off. You can delete kpui's entry in it."
            }
            Step.Codes, Step.None -> {}
        }
    }

    private fun show(made: List<String>) {
        close()
        codes = made
        step = Step.Codes
    }

    // [what] names what an older server, which has no route for it, cannot do.
    private fun run(what: String = "do this", block: suspend () -> Unit) {
        busy = true
        error = null
        launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SignedOutException) {
                // The account page says so.
            } catch (e: ProblemException) {
                error = if (e.problem.status == 404) "This server is too old to $what. Update it first." else backend.wordsFor(e.problem)
                if (error == Backend.CODE_REFUSED) code = ""
            } catch (e: IOException) {
                error = "The server cannot be reached. Check the connection and try again."
            } finally {
                busy = false
                if (error != null) firstField.focus()
            }
        }
    }
}
