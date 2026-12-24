package dev.kpui.backend

import dev.kpui.*
import kotlinx.coroutines.CancellationException
import java.io.IOException

/**
 * The part of [AccountView] about the other people on a server, for its admin: new accounts come
 * from invites and nothing else. It makes one, with the text to send, and lists those that nobody
 * used yet, so that one that went to the wrong person can be withdrawn.
 */
internal class PeopleView(private val backend: Backend) : View() {
    // The invite made last, until the view goes or it is put away.
    private var made: Invite? by state(null)
    private var inviting by state(false)
    private var copied by state(false)

    // The one to withdraw, while the question about it shows.
    private var withdrawing: OpenInvite? by state(null)
    private var error: String? by state(null)

    init {
        launch { backend.loadInvites() }
        own(
            backend.onAccountChange { signedIn ->
                made = null
                withdrawing = null
                error = null
                if (signedIn) launch { backend.loadInvites() }
            },
        )
    }

    override fun render(): Element = div {
        val palette = theme.palette
        col(); gap(8.px)
        text("Other people") { size(16.px); weight(FontWeight.SemiBold) }
        text("An invite lets one person make an account of their own on your server. What they store stays apart from yours.") {
            size(13.px); color(palette.textMuted)
        }
        for (one in backend.invites.orEmpty()) openRow(one)
        made?.let { madePanel(it) } ?: button(if (inviting) "Making an invite…" else "Invite someone", ButtonVariant.Default, enabled = !inviting) {
            id("invite-someone"); selfStart(); onClick { make() }
        }
        error?.let { text(it) { size(13.px); color(palette.danger) } }
    }

    private fun Div.openRow(one: OpenInvite) {
        val palette = theme.palette
        val asked = withdrawing == one
        div {
            id("open-invite-${one.id}"); row(); itemsCenter(); gap(12.px); py(8.px)
            div {
                col(); flex1(); minW(0.px); gap(2.px)
                text(if (asked) "Withdraw this invite?" else "Invite until ${one.expiresAt.take(10)}") { size(15.px) }
                val by = when (one.createdBy) {
                    null -> "on the server itself"
                    backend.account?.username -> "by you"
                    else -> "by ${one.createdBy}"
                }
                text(if (asked) "Whoever has it can no longer make an account with it." else "made ${one.createdAt.take(10)} $by") {
                    size(13.px); color(palette.textMuted)
                }
            }
            if (asked) {
                button("Cancel", ButtonVariant.Ghost) { id("invite-keep"); onClick { withdrawing = null } }
                button("Withdraw", ButtonVariant.Danger) { id("invite-withdraw-confirm"); onClick { withdraw(one) } }
            } else {
                button("Withdraw", ButtonVariant.Ghost) { id("invite-withdraw-${one.id}"); onClick { withdrawing = one } }
            }
        }
    }

    private fun Div.madePanel(invite: Invite) {
        val palette = theme.palette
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
    }

    private fun make() {
        if (inviting) return
        inviting = true
        copied = false
        run("No invite was made") {
            try {
                made = backend.invite()
            } finally {
                inviting = false
            }
        }
    }

    private fun withdraw(one: OpenInvite) {
        withdrawing = null
        run("The invite was not withdrawn") {
            val open = backend.withdraw(one)
            // Its text is worth nothing now, and must not be sent.
            if (made?.id == one.id) made = null
            if (!open) error = "This invite was used already, or ran out."
        }
    }

    private fun run(failed: String, block: suspend () -> Unit) {
        error = null
        launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SignedOutException) {
                // The account page says so.
            } catch (e: ProblemException) {
                error = if (e.problem.status == 404) "This server is too old to make invites here. Update it, or make one on its command line."
                else "$failed. ${backend.wordsFor(e.problem)}"
            } catch (e: IOException) {
                error = "$failed: the server cannot be reached."
            }
        }
    }
}
