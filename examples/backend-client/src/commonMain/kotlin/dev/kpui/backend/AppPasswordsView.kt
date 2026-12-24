package dev.kpui.backend

import dev.kpui.*
import kotlinx.coroutines.CancellationException
import java.io.IOException

/**
 * The part of [AccountView] about programs that are not kpui's: an address book or a calendar
 * (DAVx⁵, Thunderbird, an iPhone) signs in to the server over CardDAV and CalDAV with the user's
 * name and a password of its own, which opens only that and can be deleted alone. This lists
 * them, makes one, and shows it with what else the program asks for, once.
 */
internal class AppPasswordsView(private val backend: Backend, private val now: () -> Long) : View() {
    // The form for a new one, while it is open.
    private var adding by state(false)
    private var name by state("")
    private var contacts by state(true)
    private var calendar by state(true)
    private var password by state("")
    private var busy by state(false)

    // The one just made: its name and the password, which the server does not tell again.
    private var made: Pair<String, String>? by state(null)

    // The one to delete, while the question about it shows.
    private var deleting: AppPassword? by state(null)
    private var error: String? by state(null)

    // What was copied last, to say so on its row.
    private var copied: String? by state(null)

    init {
        if (backend.signedIn) launch { backend.loadAppPasswords() }
        own(
            backend.onAccountChange { signedIn ->
                // Whoever signs in next must not see what was made or typed before.
                close()
                made = null
                deleting = null
                if (signedIn) launch { backend.loadAppPasswords() }
            },
        )
    }

    override fun render(): Element = div {
        val palette = theme.palette
        id("app-passwords"); col(); gap(8.px)
        text("Passwords for other programs") { size(16.px); weight(FontWeight.SemiBold) }
        text(
            "An address book or a calendar such as DAVx⁵ or Thunderbird signs in with a password of its own. " +
                "It opens nothing else, and deleting it ends that program's access at once.",
        ) { size(13.px); color(palette.textMuted) }
        for (one in backend.appPasswords.orEmpty().sortedBy { it.name.lowercase() }) passwordRow(one)
        made?.let { (name, secret) -> madePanel(name, secret) }
        if (adding) form()
        error?.let { text(it) { size(13.px); color(palette.danger) } }
        if (!adding && made == null) {
            button("New password", ButtonVariant.Default) { id("app-password-new"); selfStart(); onClick { error = null; adding = true } }
        }
    }

    private fun Div.passwordRow(one: AppPassword) {
        val palette = theme.palette
        div {
            id("app-password-${one.id}"); row(); itemsCenter(); gap(12.px); py(8.px)
            div {
                col(); flex1(); minW(0.px); gap(2.px)
                text(one.name) { size(15.px); ellipsis() }
                val over = (Iso.parse(one.expiresAt) ?: Long.MAX_VALUE) <= now()
                text(opens(one.scopes) + if (over) " · ran out on ${one.expiresAt.take(10)}" else " · until ${one.expiresAt.take(10)}") {
                    size(13.px); color(if (over) palette.danger else palette.textMuted)
                }
                text("last used ${one.lastUsedOn}") { size(13.px); color(palette.textMuted) }
            }
            if (deleting == one) {
                button("Cancel", ButtonVariant.Ghost) { id("app-password-keep"); onClick { deleting = null } }
                button("Delete", ButtonVariant.Danger) { id("app-password-delete-confirm"); onClick { delete(one) } }
            } else {
                button("Delete", ButtonVariant.Ghost) { id("app-password-delete-${one.id}"); onClick { deleting = one } }
            }
        }
    }

    private fun Div.form() {
        val palette = theme.palette
        div {
            id("app-password-form"); col(); gap(10.px); p(14.px); rounded(12.px); bg(palette.surface)
            text("Which program is it for?") { size(13.px); color(palette.textMuted) }
            textField(name, placeholder = "DAVx⁵ on my phone", enabled = !busy, style = { id("app-password-name"); minW(0.px); autoFocus() }) { name = it.take(64) }
            text("What it may read and change") { size(13.px); color(palette.textMuted) }
            checkbox(contacts, "Contacts") { contacts = it }.id("app-password-contacts")
            checkbox(calendar, "Calendar") { calendar = it }.id("app-password-calendar")
            text("The password of your account, to be sure it is you") { size(13.px); color(palette.textMuted) }
            textField(password, placeholder = "Password", enabled = !busy, style = {
                id("app-password-account"); password(); minW(0.px)
                onSubmit { create() }
            }) { password = it }
            div {
                row(); justifyEnd(); gap(8.px)
                button("Cancel", ButtonVariant.Ghost, enabled = !busy) { id("app-password-cancel"); onClick { close() } }
                button(if (busy) "Creating…" else "Create", ButtonVariant.Primary, enabled = canCreate()) { id("app-password-create"); onClick { create() } }
            }
        }
    }

    /** What to type into the other program, each with a button that copies it. */
    private fun Div.madePanel(name: String, secret: String) {
        val palette = theme.palette
        div {
            id("app-password-made"); col(); gap(10.px); p(14.px); rounded(12.px); bg(palette.surface)
            text("Enter this in $name") { size(16.px); weight(FontWeight.SemiBold) }
            copyRow("server", "Server", backend.server)
            copyRow("user", "Name", backend.account?.username.orEmpty())
            copyRow("secret", "Password", secret)
            text("The password shows only now. If it gets lost, delete it and make a new one. It lasts a year.") {
                size(13.px); color(palette.textMuted)
            }
            if (backend.server.startsWith("http://")) {
                text("Your server has no https yet. Most programs refuse to sign in without it.") { size(13.px); color(palette.danger) }
            }
            button("Done", ButtonVariant.Primary) { id("app-password-done"); selfEnd(); onClick { made = null; copied = null } }
        }
    }

    private fun Div.copyRow(key: String, label: String, value: String) {
        val palette = theme.palette
        div {
            row(); itemsCenter(); gap(12.px)
            div {
                col(); flex1(); minW(0.px); gap(2.px)
                text(label) { size(13.px); color(palette.textMuted) }
                text(value) { size(15.px) }
            }
            button(if (copied == key) "Copied" else "Copy", ButtonVariant.Default) {
                id("app-password-copy-$key"); flexNone()
                onClick { it.window.clipboardText = value; copied = key }
            }
        }
    }

    private fun canCreate() = !busy && name.isNotBlank() && password.isNotEmpty() && (contacts || calendar)

    private fun create() {
        if (!canCreate()) return
        busy = true
        error = null
        val called = name.trim()
        val scopes = (if (contacts) AppPassword.CONTACTS else emptyList()) + if (calendar) AppPassword.CALENDAR else emptyList()
        launch {
            try {
                val secret = backend.createAppPassword(called, scopes, password)
                close()
                copied = null
                made = called to secret
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = why(e)
            } finally {
                busy = false
            }
        }
    }

    private fun delete(one: AppPassword) {
        deleting = null
        error = null
        launch {
            try {
                backend.deleteAppPassword(one)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "${one.name} was not deleted. ${why(e)}"
            }
        }
    }

    private fun close() {
        adding = false
        name = ""
        password = ""
        contacts = true
        calendar = true
        error = null
    }

    private fun why(e: Exception): String = when (e) {
        is ProblemException -> when (e.problem.code) {
            "auth.password_mismatch" -> "The password of your account is wrong."
            "auth.too_many_tokens" -> "There are too many passwords. Delete one that is no longer used first."
            "rate_limited" -> "Too many tries. Wait a minute and try again."
            else -> e.problem.title.ifBlank { "The server refused: ${e.problem.code}" }
        }
        is IOException -> "The server cannot be reached."
        else -> "That did not work."
    }

    // Newer servers may know more scopes than this names.
    private fun opens(scopes: List<String>): String {
        val names = listOfNotNull(
            "Contacts".takeIf { scopes.any { it.startsWith("contacts:") } },
            "Calendar".takeIf { scopes.any { it.startsWith("calendar:") } },
            "All synced data".takeIf { scopes.any { it.startsWith("sync:") } },
        )
        return names.joinToString(", ").ifEmpty { "Other access" }
    }
}
