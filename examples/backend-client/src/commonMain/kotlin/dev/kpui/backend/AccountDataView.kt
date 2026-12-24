package dev.kpui.backend

import dev.kpui.*
import kotlinx.coroutines.CancellationException
import java.io.IOException

/**
 * The part of [AccountView] that keeps nobody on a server: everything it has of the account to take
 * along as one file, where the host can save one ([Backend.savePlace]), and the account to delete.
 */
internal class AccountDataView(private val backend: Backend) : View() {
    private var deleting by state(false)
    private var password by state("")
    private var busy by state(false)
    private var error: String? by state(null)
    private val field = FocusHandle()

    init {
        // Whoever signs in next must not find a half-typed password.
        own(backend.onAccountChange { close() })
    }

    override fun render(): Element = div {
        val palette = theme.palette
        id("account-data"); col(); gap(8.px)
        text("Your data") { size(16.px); weight(FontWeight.SemiBold) }
        val running = backend.download as? Download.Running
        if (backend.savePlace != null) {
            text("Take everything that the server keeps of you along, as one ZIP file. Other programs can read it, and a text in it explains the files.") {
                size(13.px); color(palette.textMuted)
            }
            when (val download = backend.download) {
                is Download.Running -> text("Downloading, ${size(download.bytes)} so far…") { size(13.px) }
                Download.Done -> text("Saved. The file is not locked: keep it where only you can open it.") { size(13.px) }
                is Download.Failed -> text(download.message) { size(13.px); color(palette.danger) }
                null -> {}
            }
        }
        if (deleting) panel(running != null)
        else div {
            row(); gap(10.px); wrap()
            if (running != null) button("Stop the download", ButtonVariant.Default) { id("download-stop"); onClick { backend.cancelDownload() } }
            else if (backend.savePlace != null) button("Download everything", ButtonVariant.Default) { id("download-all"); onClick { backend.downloadAll(it.window) } }
            button("Delete my account", ButtonVariant.Ghost) {
                id("delete-account"); textColor(palette.danger)
                onClick {
                    deleting = true
                    field.focus()
                }
            }
        }
    }

    private fun Div.panel(downloading: Boolean) {
        val palette = theme.palette
        div {
            id("delete-panel"); col(); gap(10.px); p(14.px); rounded(12.px); bg(palette.danger.withAlpha(0.10f))
            text("Delete your account?") { size(16.px); weight(FontWeight.SemiBold) }
            text(
                "The server deletes your account and all that it keeps for you, at once, and signs all your devices out. Nobody can bring it back. " +
                    "What is on your devices stays there. What you put into a space with others stays with them.",
            ) { size(14.px) }
            text("If the server makes backups, your data is gone from them after a few weeks.") { size(13.px); color(palette.textMuted) }
            if (backend.isAdmin) {
                text("You manage this server. Without another admin, new people can only be invited on the server itself.") { size(13.px); color(palette.textMuted) }
            }
            text("Your password") { size(13.px); color(palette.textMuted) }
            textField(password, enabled = !busy, style = {
                id("delete-password"); minW(0.px); password(); trackFocus(field)
                onSubmit { delete() }
            }) { password = it }
            if (downloading) text("Your data is still being downloaded. Wait for that first.") { size(13.px); color(palette.textMuted) }
            error?.let { text(it) { size(13.px); color(palette.danger) } }
            div {
                row(); gap(10.px); wrap()
                button(if (busy) "One moment…" else "Delete for good", ButtonVariant.Danger, enabled = canDelete()) { id("delete-go"); onClick { delete() } }
                button("Cancel", ButtonVariant.Default, enabled = !busy) { id("delete-cancel"); onClick { close() } }
            }
        }
    }

    private fun canDelete() = password.isNotEmpty() && !busy && backend.download !is Download.Running

    private fun delete() {
        if (!canDelete()) return
        busy = true
        error = null
        launch {
            try {
                backend.deleteAccount(password)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SignedOutException) {
                // The account page says so.
            } catch (e: ProblemException) {
                error = backend.wordsFor(e.problem)
            } catch (e: IOException) {
                error = "The server cannot be reached, so nothing was deleted. Check the connection and try again."
            } finally {
                busy = false
                if (error != null) field.focus()
            }
        }
    }

    private fun close() {
        deleting = false
        password = ""
        error = null
    }

    private fun size(bytes: Long): String = when {
        bytes < 1_000_000 -> "${bytes / 1000} KB"
        bytes < 1_000_000_000 -> "${bytes / 1_000_000} MB"
        else -> "${bytes / 1_000_000_000}.${bytes / 100_000_000 % 10} GB"
    }
}
