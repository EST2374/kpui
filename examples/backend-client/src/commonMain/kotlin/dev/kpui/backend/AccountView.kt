package dev.kpui.backend

import dev.kpui.*
import kotlinx.coroutines.CancellationException

/**
 * The screen of an app's account on kpui-backend, for any app that syncs: signed out, the form
 * to sign in (the server, a name and a password, and the code of an authenticator app where the
 * account wants one) or to make an account with an invite; signed in, who is signed in, how syncing
 * stands, the account's devices, each of which can be signed out from here (a lost phone), and
 * the passwords of other programs ([AppPasswordsView]).
 * [onBack] adds the back arrow of the app's other screens; [title] names the screen there.
 * [more] adds what an app has to say or to ask about its data, below who is signed in.
 */
class AccountView(
    private val backend: Backend,
    private val sync: Sync? = null,
    private val title: String = "Account",
    private val onBack: (() -> Unit)? = null,
    private val now: () -> Long = System::currentTimeMillis,
    private val more: ((Div) -> Unit)? = null,
) : View() {
    private var server by state(backend.server)
    private var username by state("")
    private var password by state("")
    private var code by state("")

    // The form for a new account in place of the one for signing in, and what only it asks.
    private var creating by state(false)
    private var invite by state("")
    private var displayName by state("")
    private var passwordShown by state(false)
    private val codeField = FocusHandle()

    // Made anew for every account, so that nothing one of them typed is left for the next.
    private var security = SecurityView(backend)

    // The device to sign out, while the question about it shows.
    private var revoking: Device? by state(null)
    private var revokeError: String? by state(null)

    // The invite made last, until the view goes or it is put away.
    private var made: Invite? by state(null)
    private var inviting by state(false)
    private var inviteError: String? by state(null)
    private var copied by state(false)

    // Whether the platform no longer asks about the home network, so that only its settings help.
    private var refusedForGood by state(false)
    private var asking = false

    // Where a handler asks the platform: the window that showed this last.
    private var shownBy: Window? = null

    private val appPasswords = AppPasswordsView(backend, now)

    init {
        if (backend.signedIn) launch { backend.loadDevices() }
        own(backend.onAccountChange { signedIn ->
            made = null
            inviteError = null
            security.release()
            security = SecurityView(backend)
            if (signedIn) launch { backend.loadDevices() }
        })
    }

    // The question before this device is signed out.
    private var confirming by state<Confirmation?>(null)

    override fun render(): Element = div {
        shownBy = Kpui.currentWindow()
        col(); flex1(); minH(0.px)
        confirmDialog(confirming, onClose = { confirming = null })
        val palette = theme.palette
        div {
            row(); itemsCenter(); gap(10.px); h(60.px); px(8.px); flexNone()
            val back = onBack
            if (back != null) {
                div {
                    id("account-back"); role(Role.Button); label("Back")
                    w(44.px); h(44.px); row(); center(); roundedFull(); cursorPointer(); flexNone()
                    active { bg(palette.surfacePressed) }
                    onClick { back() }
                    icon(BACK) { size(22.px); stroke(2f) }
                }
            } else {
                div { w(8.px); flexNone() }
            }
            text(title) { flex1(); size(20.px); weight(FontWeight.SemiBold); ellipsis() }
        }
        div {
            id("account"); col(); flex1(); minH(0.px); overflowYScroll(); gap(20.px); px(24.px); pt(8.px); pb(24.px)
            backend.signedOutBecause?.let { why ->
                div {
                    id("signed-out-note"); row(); itemsCenter(); gap(10.px); p(14.px); rounded(12.px); bg(palette.danger.withAlpha(0.10f))
                    text(why) { flex1(); size(14.px) }
                    button("OK", ButtonVariant.Ghost) { id("signed-out-ok"); onClick { backend.dismissSignedOut() } }
                }
            }
            val account = backend.account
            if (account == null) signInForm() else signedIn(account)
        }
    }

    private fun Div.signInForm() {
        val palette = theme.palette
        text(
            if (creating) "Make your account on a kpui server of somebody you know, or of your own. " +
                "Its admin gives you an invite, and can read what the server stores, so choose one you trust."
            else "Sign in to your own kpui server to keep this app's data in step on all your devices. " +
                "Without an account everything stays on this device, as before.",
        ) { size(14.px); color(palette.textMuted) }
        div {
            col(); gap(10.px)
            field("Server", server, "https://kpui.example.org", "account-server") { server = it; otherAccount() }
            serverSearch()
            if (creating) {
                field("Invite", invite, "What the admin sent you", "account-invite") {
                    // The whole message of the admin may be pasted; it names the server as well.
                    val pasted = Invite.read(it)
                    invite = pasted.token
                    pasted.server?.let { named -> server = named }
                }
                field("Your name", displayName, "As others read it, such as Anna Berg", "account-display-name") { displayName = it }
            }
            val example = if (creating) "Small letters and digits, such as anna" else "The one of your account, such as anna"
            field("Username", username, example, "account-name") { username = it; otherAccount() }
            text("Password") { size(13.px); color(palette.textMuted) }
            textField(password, placeholder = if (creating) "At least 10 characters" else "Password", enabled = !backend.signingIn, style = {
                id("account-password"); minW(0.px)
                if (!creating || !passwordShown) password()
                onSubmit { submit() }
            }) { password = it }
            if (creating) {
                // Nobody can send a forgotten password back, so a typing mistake must be seen now.
                checkbox(passwordShown, "Show the password", style = { id("account-show-password"); selfStart() }) { passwordShown = it }
            } else if (backend.needsCode) {
                text("Code from your authenticator app") { size(13.px); color(palette.textMuted) }
                textField(code, placeholder = "Six digits, or a recovery code", enabled = !backend.signingIn, style = {
                    id("account-code"); minW(0.px); trackFocus(codeField)
                    onSubmit { submit() }
                }) { code = it }
            }
        }
        backend.signInError?.let { text(it) { size(13.px); color(palette.danger) } }
        if (backend.signInOutdated) updateButton(backend)
        homeNetworkNote { submit() }
        unknownServerNote { submit() }
        val label = when {
            backend.signingIn -> if (creating) "Creating the account…" else "Signing in…"
            else -> if (creating) "Create the account" else "Sign in"
        }
        button(label, ButtonVariant.Primary, enabled = !backend.signingIn && canSubmit()) {
            id("sign-in"); selfStart(); onClick { submit() }
        }
        if (!creating) text("A new account needs an invite from the server's admin.") { size(13.px); color(palette.textMuted) }
        button(if (creating) "I have an account" else "I have an invite", ButtonVariant.Ghost, enabled = !backend.signingIn) {
            id("account-other-form"); selfStart()
            onClick {
                creating = !creating
                passwordShown = false
                otherAccount()
            }
        }
    }

    /** What the last answer said was about the account named before. */
    private fun otherAccount() {
        code = ""
        backend.forgetCode()
    }

    private fun Div.field(name: String, value: String, hint: String, key: String, onChange: (String) -> Unit) {
        text(name) { size(13.px); color(theme.palette.textMuted) }
        textField(value, placeholder = hint, enabled = !backend.signingIn, style = { id(key); minW(0.px) }, onChange = onChange)
    }

    /** Searches the network for the user's own server, which has no name to remember. */
    private fun Div.serverSearch() {
        val palette = theme.palette
        button(if (backend.searching) "Searching…" else "Find it in my network", ButtonVariant.Default, enabled = !backend.searching && !backend.signingIn) {
            id("server-search"); selfStart(); onClick { search() }
        }
        val found = backend.foundServers ?: return
        if (found.isEmpty()) {
            text("No kpui server answered. Allow phones over Wi-Fi in kpui Server, and use the same network here as there.") {
                size(13.px); color(palette.textMuted)
            }
        } else if (found.size > 1) {
            text("These servers answered. The code tells which one is yours:") { size(13.px); color(palette.textMuted) }
            for (one in found) button("${one.address.removePrefix("https://")}  ·  ${one.code}", ButtonVariant.Default) {
                id("found-${one.address}"); selfStart(); onClick { server = one.address }
            }
        }
    }

    private fun search() {
        if (asking) return
        launch {
            backend.permissionToSearch?.let { ask(it) }
            backend.findServers()
            backend.foundServers?.singleOrNull()?.let { server = it.address }
        }
    }

    private fun canSubmit() = server.isNotBlank() && username.isNotBlank() && password.isNotEmpty() &&
        if (creating) invite.isNotBlank() && displayName.isNotBlank() else !backend.needsCode || code.isNotBlank()

    /** Signs in, or makes the account: what the form that shows is for. */
    private fun submit() {
        if (!canSubmit() || backend.signingIn || asking) return
        launch {
            allowHomeNetwork(server)
            val done = if (creating) backend.register(server, invite, username, displayName, password)
            else backend.signIn(server, username, password, code)
            if (done) {
                password = ""; code = ""; invite = ""
                creating = false
                passwordShown = false
                server = backend.server
            } else if (backend.needsCode) {
                if (backend.signInError == Backend.CODE_REFUSED) code = ""
                codeField.focus()
            }
        }
    }

    /** Asks for the user's own network if [server] is there; whatever the answer, the call then tells. */
    private suspend fun allowHomeNetwork(server: String) {
        asking = true
        val permission = try {
            backend.permissionFor(server)
        } finally {
            asking = false
        }
        ask(permission ?: return)
    }

    private suspend fun ask(permission: String) {
        asking = true
        try {
            val answer = shownBy?.ask(PermissionRequest(listOf(permission))) ?: return
            refusedForGood = answer.anyDeniedForGood
            backend.checkBarred()
        } finally {
            asking = false
        }
    }

    /** Says why the server is out of reach, when it is for want of a permission; [again] tries once more. */
    private fun Div.homeNetworkNote(again: () -> Unit) {
        if (backend.barredBy == null) return
        val palette = theme.palette
        div {
            id("home-network"); col(); gap(10.px); p(14.px); rounded(12.px); bg(palette.surface)
            text("Allow the devices near you") { size(16.px); weight(FontWeight.SemiBold) }
            text(
                "Your server is in your own network. The phone lets an app reach that only when you allow it" +
                    if (refusedForGood) ": in the phone's settings for this app, under Permissions, Nearby devices." else ".",
            ) { size(13.px); color(palette.textMuted) }
            button(if (refusedForGood) "Try again" else "Allow", ButtonVariant.Default, enabled = !backend.signingIn) {
                id("home-network-allow"); selfStart(); onClick { again() }
            }
        }
    }

    /** Asks whether a server that vouches for itself is the user's own; [again] goes on once it is. */
    private fun Div.unknownServerNote(again: () -> Unit) {
        val server = backend.unknownServer ?: return
        val palette = theme.palette
        div {
            id("unknown-server"); col(); gap(10.px); p(14.px); rounded(12.px)
            bg(if (server.changed) palette.danger.withAlpha(0.10f) else palette.surface)
            text(if (server.changed) "Your server has a new code" else "Is this your server?") { size(16.px); weight(FontWeight.SemiBold) }
            text(
                if (server.changed) "Something else than before answers at ${server.address.removePrefix("https://")}. That is fine if you set your server up " +
                    "again. If not, it may be somebody else's machine. Nothing was sent to it yet."
                else "It is in your own network, where nobody but you can vouch for it. Nothing was sent to it yet.",
            ) { size(13.px); color(palette.textMuted) }
            text("Compare this code with the one that kpui Server shows under \"Connect a phone\":") { size(13.px); color(palette.textMuted) }
            text(server.code) { size(20.px); weight(FontWeight.SemiBold) }
            div {
                row(); gap(10.px); wrap()
                button("The codes match", if (server.changed) ButtonVariant.Danger else ButtonVariant.Primary, enabled = !backend.signingIn) {
                    id("server-trust")
                    onClick {
                        backend.trust(server)
                        again()
                    }
                }
                button("They differ", ButtonVariant.Default) { id("server-distrust"); onClick { backend.distrust() } }
            }
        }
    }

    private fun Div.signedIn(account: Account) {
        val palette = theme.palette
        div {
            id("account-who"); col(); gap(4.px); p(14.px); rounded(12.px); bg(palette.surface)
            text(account.displayName) { size(16.px); weight(FontWeight.SemiBold) }
            text("${account.username} on ${backend.server.removePrefix("https://")}") { size(13.px); color(palette.textMuted) }
            sync?.let { text(describe(it.status)) { size(13.px); color(palette.textMuted) } }
        }
        sync?.let { outdatedNote(it) }
        div {
            row(); gap(10.px); wrap()
            if (sync != null) button("Sync now", ButtonVariant.Default) { id("sync-now"); onClick { launch { sync.syncNow() } } }
            button("Sign out", ButtonVariant.Default) {
                id("sign-out")
                onClick {
                    confirming = Confirmation(
                        "Sign out on this device?", "What is on it stays, but no longer syncs. To sign in again you need your password.", "Sign out",
                    ) { launch { backend.signOut() } }
                }
            }
        }
        homeNetworkNote {
            if (!asking) launch {
                allowHomeNetwork(backend.server)
                sync?.syncNow()
                backend.loadDevices()
                backend.loadAppPasswords()
            }
        }
        unknownServerNote {
            launch {
                sync?.syncNow()
                backend.loadDevices()
            }
        }
        more?.invoke(this)
        div {
            col(); gap(8.px)
            text("Devices") { size(16.px); weight(FontWeight.SemiBold) }
            text("Signing a device out ends its access at once. Its data stays on it, but no longer syncs.") {
                size(13.px); color(palette.textMuted)
            }
            for (device in backend.devices.sortedWith(compareByDescending<Device> { it.current }.thenBy { it.name })) deviceRow(device)
            revokeError?.let { text(it) { size(13.px); color(palette.danger) } }
        }
        child(security)
        if (backend.appPasswords != null) child(appPasswords)
        if (backend.isAdmin) otherPeople()
    }

    /** Lets the admin make invites: new accounts come from nothing else. */
    private fun Div.otherPeople() {
        val palette = theme.palette
        div {
            col(); gap(8.px)
            text("Other people") { size(16.px); weight(FontWeight.SemiBold) }
            text("An invite lets one person make an account of their own on your server. What they store stays apart from yours.") {
                size(13.px); color(palette.textMuted)
            }
            made?.let { invite ->
                val message = invite.message(backend.server)
                div {
                    id("invite"); col(); gap(10.px); p(14.px); rounded(12.px); bg(palette.surface)
                    text(message) { size(14.px) }
                    text("Send it to one person. In the app they choose \"I have an invite\" and paste it.") { size(13.px); color(palette.textMuted) }
                    div {
                        row(); gap(10.px); wrap()
                        button(if (copied) "Copied" else "Copy", ButtonVariant.Primary) {
                            id("invite-copy")
                            onClick {
                                it.window.clipboardText = message
                                copied = true
                            }
                        }
                        button("Done", ButtonVariant.Default) { id("invite-done"); onClick { made = null } }
                    }
                }
            } ?: button(if (inviting) "Making an invite…" else "Invite someone", ButtonVariant.Default, enabled = !inviting) {
                id("invite-someone"); selfStart(); onClick { makeInvite() }
            }
            inviteError?.let { text(it) { size(13.px); color(palette.danger) } }
        }
    }

    private fun makeInvite() {
        if (inviting) return
        inviting = true
        inviteError = null
        copied = false
        launch {
            try {
                made = backend.invite()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ProblemException) {
                inviteError = if (e.problem.status == 404) "This server is too old to make invites here. Update it, or make one on its command line."
                else e.problem.detail ?: e.problem.title
            } catch (e: Exception) {
                inviteError = "No invite was made: the server cannot be reached."
            } finally {
                inviting = false
            }
        }
    }

    private fun Div.deviceRow(device: Device) {
        val palette = theme.palette
        div {
            id("device-${device.id}"); row(); itemsCenter(); gap(12.px); py(8.px)
            div {
                col(); flex1(); minW(0.px); gap(2.px)
                text(if (device.current) "${device.name} (this device)" else device.name) { size(15.px); ellipsis() }
                text("${platformName(device.platform)} · last seen ${device.lastSeenOn}") { size(13.px); color(palette.textMuted) }
            }
            if (revoking == device) {
                button("Cancel", ButtonVariant.Ghost) { id("revoke-cancel"); onClick { revoking = null } }
                button("Sign out", ButtonVariant.Danger) {
                    id("revoke-confirm")
                    onClick {
                        revoking = null
                        launch {
                            revokeError = try {
                                backend.revoke(device); null
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: ProblemException) {
                                "${device.name} could not be signed out. ${backend.wordsFor(e.problem)}"
                            } catch (e: Exception) {
                                "${device.name} could not be signed out. The server cannot be reached. Check the connection and try again."
                            }
                        }
                    }
                }
            } else if (!device.current) {
                button("Sign out", ButtonVariant.Ghost) { id("revoke-${device.id}"); onClick { revoking = device } }
            }
        }
    }

    private fun describe(status: SyncStatus): String = when (status) {
        SyncStatus.Off -> "Not syncing."
        SyncStatus.Syncing -> "Syncing…"
        is SyncStatus.Synced -> "Synced ${ago(status.at)}."
        is SyncStatus.Offline -> "Offline: changes go up once the server can be reached."
        is SyncStatus.Outdated -> "Not syncing until the ${if (status.what == Outdated.App) "app" else "server"} is updated."
        is SyncStatus.Failed -> "Not everything synced: ${status.message}"
    }

    private fun ago(at: Long): String {
        val minutes = ((now() - at) / 60_000L).coerceAtLeast(0)
        return when {
            minutes < 1 -> "just now"
            minutes < 60 -> "$minutes min ago"
            else -> "${minutes / 60} h ago"
        }
    }

    private fun platformName(platform: String) = when (platform) {
        "android" -> "Android"
        "linux" -> "Linux"
        "windows" -> "Windows"
        "macos" -> "macOS"
        "web" -> "Browser"
        else -> "Other"
    }

    override fun release() {
        security.release()
        super.release()
    }

    private companion object {
        const val BACK = "M15 5l-7 7 7 7"
    }
}
