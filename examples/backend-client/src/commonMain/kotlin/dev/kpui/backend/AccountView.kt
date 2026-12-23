package dev.kpui.backend

import dev.kpui.*
import kotlinx.coroutines.CancellationException

/**
 * The screen of an app's account on kpui-backend, for any app that syncs: signed out, the form
 * to sign in (the server, a name and a password); signed in, who is signed in, how syncing
 * stands, and the account's devices, each of which can be signed out from here (a lost phone).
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

    // The device to sign out, while the question about it shows.
    private var revoking: Device? by state(null)
    private var revokeError: String? by state(null)

    // Whether the platform no longer asks about the home network, so that only its settings help.
    private var refusedForGood by state(false)
    private var asking = false

    // Where a handler asks the platform: the window that showed this last.
    private var shownBy: Window? = null

    init {
        if (backend.signedIn) launch { backend.loadDevices() }
        own(backend.onAccountChange { signedIn -> if (signedIn) launch { backend.loadDevices() } })
    }

    override fun render(): Element = div {
        shownBy = Kpui.currentWindow()
        col(); flex1(); minH(0.px)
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
            "Sign in to your own kpui server to keep this app's data in step on all your devices. " +
                "Without an account everything stays on this device, as before.",
        ) { size(14.px); color(palette.textMuted) }
        div {
            col(); gap(10.px)
            field("Server", server, "https://kpui.example.org", "account-server") { server = it }
            serverSearch()
            field("Username", username, "The one of your account, such as anna", "account-name") { username = it }
            text("Password") { size(13.px); color(palette.textMuted) }
            textField(password, placeholder = "Password", enabled = !backend.signingIn, style = {
                id("account-password"); password(); minW(0.px)
                onSubmit { signIn() }
            }) { password = it }
        }
        backend.signInError?.let { text(it) { size(13.px); color(palette.danger) } }
        homeNetworkNote { signIn() }
        unknownServerNote { signIn() }
        button(if (backend.signingIn) "Signing in…" else "Sign in", ButtonVariant.Primary, enabled = !backend.signingIn && canSignIn()) {
            id("sign-in"); selfStart(); onClick { signIn() }
        }
        text("A new account needs an invite from the server's admin.") { size(13.px); color(palette.textMuted) }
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

    private fun canSignIn() = server.isNotBlank() && username.isNotBlank() && password.isNotEmpty()

    private fun signIn() {
        if (!canSignIn() || backend.signingIn || asking) return
        launch {
            allowHomeNetwork(server)
            if (backend.signIn(server, username, password)) {
                password = ""
                server = backend.server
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
        div {
            row(); gap(10.px); wrap()
            if (sync != null) button("Sync now", ButtonVariant.Default) { id("sync-now"); onClick { launch { sync.syncNow() } } }
            button("Sign out", ButtonVariant.Default) { id("sign-out"); onClick { launch { backend.signOut() } } }
        }
        homeNetworkNote {
            if (!asking) launch {
                allowHomeNetwork(backend.server)
                sync?.syncNow()
                backend.loadDevices()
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
                            } catch (e: Exception) {
                                "${device.name} could not be signed out: ${e.message ?: "no connection"}"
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

    private companion object {
        const val BACK = "M15 5l-7 7 7 7"
    }
}
