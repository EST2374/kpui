package dev.kpui.backend

import dev.kpui.*

/**
 * The version of the server's contract this client is written for: `info.version` of the copy
 * beside it (openapi.yaml), which a test compares. Every request names it (the header
 * `Kpui-Contract`), and so does every answer the server's, so that an app and a server of
 * different age can say which of them needs an update instead of failing at something.
 */
const val CONTRACT = "0.23.0"

internal const val CONTRACT_HEADER = "Kpui-Contract"

/**
 * The app as it introduces itself to the server: its [name] ("notes"), its [version] and the
 * [platform] ("Android"). Without it the platform's HTTP would send its own line, which on
 * Android names the phone's model and its build.
 */
class AppInfo(
    val name: String,
    val version: String,
    val platform: String,
    /** Opens the page the app is updated from; `null` where there is none, and no button leads to it. */
    val update: (() -> Unit)? = null,
) {
    /** The `User-Agent`: `kpui-notes/1.2.0 (Android)`. */
    val userAgent: String get() = "kpui-${plain(name)}/${plain(version)} (${plain(platform)})"

    // A header takes no line breaks and the like; a version such as "1.2.0-dev" stays as it is.
    private fun plain(text: String) = text.filter { it.isLetterOrDigit() && it.code < 128 || it in ".-_+" }.ifEmpty { "unknown" }
}

/** Which of the two needs an update before syncing goes on. */
enum class Outdated {
    /** The server no longer takes this version of the app. */
    App,

    /** The server does not know yet what the app keeps there. */
    Server,
}

/**
 * Says that nothing syncs until the app or the server is updated, and that nothing is lost by it;
 * adds nothing while both understand each other. For the first screen of an app that syncs, since
 * nobody looks at the account's screen as long as all seems well. [look] places it there.
 */
fun ParentElement.outdatedNote(sync: Sync, look: Div.() -> Unit = {}) {
    val outdated = sync.outdated ?: return
    val palette = theme.palette
    val box = Div()
    box.apply {
        id("outdated"); col(); gap(6.px); p(14.px); rounded(12.px); bg(palette.surface); flexNone()
        look()
        text(if (outdated == Outdated.App) "Update to keep syncing" else "Your server needs an update") { size(16.px); weight(FontWeight.SemiBold) }
        text(
            if (outdated == Outdated.App) "Your server no longer works with this version of the app. Everything you have is still here, and what you change goes up after the update."
            else "It is older than this app and cannot keep its data yet. Everything stays on this device, and goes up once the server is updated.",
        ) { size(13.px); color(palette.textMuted) }
        // For whoever runs the server, or helps with it. A server before 0.21.0 does not say.
        text("Sync version: app $CONTRACT, server ${sync.backend.serverContract ?: "before 0.21.0"}") { size(12.px); color(palette.textMuted) }
        if (outdated == Outdated.App) updateButton(sync.backend)
    }
    add(box)
}

/** Leads to the page the app is updated from, where the host knows one ([AppInfo.update]). */
internal fun ParentElement.updateButton(backend: Backend) {
    val update = backend.app?.update ?: return
    button("Get the update", ButtonVariant.Default) { id("get-update"); selfStart(); onClick { update() } }
}
