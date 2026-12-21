package dev.kpui.examples.apps

import dev.kpui.*

/**
 * Where the feedback of every app goes (ROADMAP.md "for later", the maintainer's wish of
 * 2026-12-18): a form in the app, then the platform's browser with a new issue of the project
 * filled in, which the sender looks over and sends there. GitHub mails the maintainer each new
 * issue, so one press makes both the issue and the mail. Nothing leaves the phone before the
 * sender sees it, and the app holds no token.
 *
 * The host sets [open] (Android: an `ACTION_VIEW` intent; the desktop: the browser) and
 * [platform] once at its start; the apps add a [FeedbackButton].
 */
object Feedback {
    /** The page that opens a new issue of the project; the report goes into its query. */
    const val ISSUES = "https://github.com/EST2374/kpui/issues/new"

    /** The label the issues get, to find them among the others. */
    const val LABEL = "feedback"

    /** Opens an address in the platform's browser or mail app; the tests record it. */
    var open: (String) -> Unit = {}

    /** The platform and its version, as the report names them: "Android 17 (SM-S928B)". */
    var platform: String = "unknown"

    /** kpui's version, which the host sets from its build ("0.3.0-SNAPSHOT"); "unknown" until then. */
    var version: String = "unknown"

    /**
     * Where [FeedbackButton] sends a report: the address of a new issue with [kind], [text]
     * and, with [details], the app, kpui's version and the platform filled in.
     */
    fun issueAddress(app: String, kind: FeedbackKind, text: String, details: Boolean): String {
        val first = text.trim().lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        val title = "[$app] ${kind.label}: " + if (first.length > 60) first.take(59).trimEnd() + "…" else first
        val body = buildString {
            append(text.trim())
            if (details) {
                append("\n\n---\n")
                append("App: ").append(app).append('\n')
                append("kpui: ").append(version).append('\n')
                append("Platform: ").append(platform).append('\n')
            }
        }
        return ISSUES + "?title=" + encode(title) + "&body=" + encode(body) + "&labels=" + encode("$LABEL,${kind.tag}")
    }

    /** [text] for a URL's query: UTF-8, each byte that is not unreserved as `%XX`. */
    internal fun encode(text: String): String {
        val out = StringBuilder()
        for (byte in text.encodeToByteArray()) {
            val b = byte.toInt() and 0xFF
            val c = b.toChar()
            if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '_' || c == '.' || c == '~') {
                out.append(c)
            } else {
                out.append('%').append(HEX[b shr 4]).append(HEX[b and 15])
            }
        }
        return out.toString()
    }

    private const val HEX = "0123456789ABCDEF"
}

/** What a report is: the issue's title starts with it and it gets the label [tag]. */
enum class FeedbackKind(val label: String, val tag: String) {
    Wish("Wish", "enhancement"),
    Bug("Bug", "bug"),
    Other("Feedback", "question"),
}

/**
 * The feedback button of an app: a small round button that opens a form (what kind, what
 * happened or what is wished, whether the app, kpui's version and the platform go along) and
 * hands it to [Feedback.open] as a new issue to look over and send. One line in any view:
 * `child(FeedbackButton("Camera"))`.
 */
class FeedbackButton(
    /** The app's name, which starts the issue's title. */
    private val app: String,
    /** The button's look beyond its size and shape: its colours on the app's background. */
    private val look: Div.() -> Unit = {},
) : View() {
    /** Whether the form is open. */
    var open by state(false)
        private set

    var kind by state(FeedbackKind.Wish)
    var text by state("")
    var details by state(true)

    override fun render(): Element = div {
        flexNone()
        div {
            id("feedback"); size(40.px); roundedFull(); row(); center(); cursorPointer()
            role(Role.Button); label("Send feedback")
            active { opacity(0.7f) }
            look()
            onClick { open = true }
            icon(FeedbackIcon) { size(20.px); stroke(1.8f) }
        }
        // Beside the button, not in it: a tap in the form must not reach the button.
        dialog(open, onClose = { open = false }, title = "Feedback on $app") {
            id("feedback-form")
            caption("Wishes, bugs, anything. It opens as an issue of kpui on GitHub, which you look over and send there.")
            div {
                row(); gap(8.px)
                for (k in FeedbackKind.entries) {
                    val on = k == kind
                    div {
                        id("feedback-${k.name.lowercase()}"); px(14.px); h(36.px); row(); center(); roundedFull(); cursorPointer()
                        role(Role.Button); label(k.label)
                        if (on) bg(theme.palette.accent) else border(1.px, theme.palette.border)
                        onClick { kind = k }
                        text(k.label) { color(if (on) theme.palette.onAccent else theme.palette.text) }
                    }
                }
            }
            textArea(text, placeholder = placeholder(kind), minLines = 4) { text = it }
            checkbox(details, "Add the app, kpui's version and the platform (${Feedback.platform})") { details = it }
            div {
                row(); gap(8.px); justifyEnd()
                button("Cancel") { id("feedback-cancel"); onClick { open = false } }
                button("Open as issue", ButtonVariant.Primary, enabled = text.isNotBlank()) {
                    id("feedback-send")
                    onClick { send() }
                }
            }
        }
    }

    /** Hands the report to the browser and closes the form, emptied for the next one. */
    fun send() {
        if (text.isBlank()) return
        Feedback.open(Feedback.issueAddress(app, kind, text, details))
        open = false
        text = ""
    }

    private fun placeholder(kind: FeedbackKind) = when (kind) {
        FeedbackKind.Wish -> "What would you like the app to do?"
        FeedbackKind.Bug -> "What happened, and what did you expect?"
        FeedbackKind.Other -> "What would you like to tell us?"
    }

    private companion object {
        /** A speech bubble with a line in it. */
        const val FeedbackIcon = "M4 5h16v11H9l-5 4zM8 9.5h8M8 12.5h5"
    }
}
