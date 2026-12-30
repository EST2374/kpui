package dev.kpui.examples.apps

import dev.kpui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * Where the feedback of every app goes (ROADMAP.md "for later", the maintainer's wishes of
 * 2026-12-18 and 2026-12-22): a form in the app, and from there one of three ways, none of
 * which needs more of the sender than the form itself (docs/USER-FEEDBACK.md).
 *
 * - **The project's feedback service**, once [server] names one: the app sends the report
 *   itself and says that it arrived. No account, no other app.
 * - **An e-mail**, while there is no service or when it does not answer: the platform's mail
 *   app opens with a message to [MAIL] filled in, which the sender looks over and sends.
 * - **An issue on GitHub**, for who has an account there: the browser opens a new issue of
 *   the project, filled in.
 *
 * Nothing leaves the device that the sender has not seen in the form, and the app holds no
 * token. The host sets [open], [openMail], [platform], [version] and, where there is one,
 * [server] once at its start; the apps add a [FeedbackButton].
 */
object Feedback {
    /** The page that opens a new issue of the project; the report goes into its query. */
    const val ISSUES = "https://github.com/EST2374/kpui/issues/new"

    /** The label the issues get, to find them among the others. */
    const val LABEL = "feedback"

    /** The project's mailbox for reports from people without a GitHub account. */
    const val MAIL = "kpui2473@gmail.com"

    /** The most characters of a report: more is a document, and a service has to cap it anyway. */
    const val TEXT_LIMIT = 8000

    // The most characters of a sender's address, whatever they typed.
    private const val CONTACT_LIMIT = 200

    // This machine and nothing that only begins like it.
    private val LOCAL = Regex("^http://(localhost|127\\.0\\.0\\.1)(:\\d+)?(/|$)")

    /** Opens an address in the platform's browser; the tests record it. */
    var open: (String) -> Unit = {}

    /**
     * Opens a `mailto:` address in the platform's mail app and says whether one took it.
     * `null` (the default) hands the address to [open] and takes that for a yes.
     */
    var openMail: ((String) -> Boolean)? = null

    /** The platform and its version, as the report names them: "Android 17 (SM-S928B)". */
    var platform: String = "unknown"

    /** kpui's version, which the host sets from its build ("0.3.0-SNAPSHOT", or "0.3.0 (dev.kpui.clock 1.2.0)" in a released app); "unknown" until then. */
    var version: String = "unknown"

    /**
     * The address of the project's feedback service, which takes a report as [report] writes
     * it in a `POST`; `null` or empty while there is none, and the reports go by mail.
     * Only `https://` counts, and `http://` on this machine for trying a service out.
     */
    var server: String? = null

    /**
     * Sends [json] to [address] and gives the answer's status; throws when no answer comes.
     * The tests put their own here; hosts leave it.
     */
    var post: suspend (address: String, json: String) -> Int = ::postJson

    /** The way a report goes when the sender just presses the form's main button. */
    val way: FeedbackWay get() = if (usableServer(server)) FeedbackWay.Server else FeedbackWay.Mail

    /** Whether [address] can be the feedback service's. */
    fun usableServer(address: String?): Boolean {
        if (address.isNullOrBlank()) return false
        return address.startsWith("https://") && address.length > 8 || LOCAL.containsMatchIn(address)
    }

    /** A report's subject: "[Notes] Bug: " and its first line, cut where it is long. */
    fun title(app: String, kind: FeedbackKind, text: String): String {
        val first = text.trim().lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        return "[$app] ${kind.label}: " + if (first.length > 60) first.take(59).trimEnd() + "…" else first
    }

    /** A report's text as a person reads it, in an issue or a mail: [text] and, with [details], the app, kpui's version and the platform under a line. */
    fun body(app: String, text: String, details: Boolean): String = buildString {
        append(text.trim())
        if (details) {
            append("\n\n---\n")
            append("App: ").append(app).append('\n')
            append("kpui: ").append(version).append('\n')
            append("Platform: ").append(platform).append('\n')
        }
    }

    /**
     * The address of a new issue with [kind], [text] and, with [details], the app, kpui's
     * version and the platform filled in.
     */
    fun issueAddress(app: String, kind: FeedbackKind, text: String, details: Boolean): String =
        ISSUES + "?title=" + encode(title(app, kind, text)) + "&body=" + encode(body(app, text, details)) + "&labels=" + encode("$LABEL,${kind.tag}")

    /**
     * The `mailto:` address of a mail to [MAIL] with the same title and text. Lines end as
     * mail wants them (RFC 6068), or a mail app shows the report as one line.
     */
    fun mailAddress(app: String, kind: FeedbackKind, text: String, details: Boolean): String =
        "mailto:$MAIL?subject=" + encode(title(app, kind, text)) + "&body=" + encode(body(app, text, details).replace("\n", "\r\n"))

    /**
     * A report as the feedback service takes it: a JSON object with `app`, `kind` (`wish`,
     * `bug` or `other`) and `text`, with `kpui` and `platform` when [details] go along, and
     * with `contact` when the sender left a way to answer. The contract is in
     * docs/USER-FEEDBACK.md.
     */
    fun report(app: String, kind: FeedbackKind, text: String, details: Boolean, contact: String = ""): String = buildString {
        append("{\"app\":").append(quote(app))
        append(",\"kind\":").append(quote(kind.name.lowercase()))
        append(",\"text\":").append(quote(text.trim().take(TEXT_LIMIT)))
        if (details) {
            append(",\"kpui\":").append(quote(version))
            append(",\"platform\":").append(quote(platform))
        }
        // One line, as the service wants it: a tab that was pasted along must not cost the report.
        val line = contact.map { if (it.isISOControl()) ' ' else it }.joinToString("").trim().take(CONTACT_LIMIT)
        if (line.isNotEmpty()) append(",\"contact\":").append(quote(line))
        append('}')
    }

    /**
     * Sends [json] to the [server] and says how it went: `null` when the service took it,
     * else what to tell the sender. Never throws for a service that is down or says no.
     */
    suspend fun send(json: String): String? {
        val address = server?.takeIf(::usableServer) ?: return "There is no feedback service."
        return try {
            when (val status = post(address, json)) {
                in 200..299 -> null
                429 -> "Too many reports came in just now."
                else -> "The feedback service answered $status."
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "The feedback service did not answer."
        }
    }

    // The app's own request: nothing but the report goes along, no cookie and no redirect to
    // somewhere else.
    private suspend fun postJson(address: String, json: String): Int = withContext(Dispatchers.IO) {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("User-Agent", "kpui-feedback/1 (+https://github.com/EST2374/kpui)")
            connection.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            connection.responseCode
        } finally {
            connection.disconnect()
        }
    }

    /** [text] as a JSON string, quotes included. */
    internal fun quote(text: String): String {
        val out = StringBuilder(text.length + 2)
        out.append('"')
        for (c in text) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == '\t' -> out.append("\\t")
                c < ' ' -> out.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                else -> out.append(c)
            }
        }
        return out.append('"').toString()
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

/** What a report is: its title starts with [label], and an issue gets the label [tag]. */
enum class FeedbackKind(val label: String, val tag: String) {
    Wish("Wish", "enhancement"),
    Bug("Bug", "bug"),
    Other("Feedback", "question"),
}

/** How a report leaves the app. */
enum class FeedbackWay {
    /** Sent by the app to the project's feedback service ([Feedback.server]). */
    Server,

    /** A mail to [Feedback.MAIL], filled in for the sender's mail app. */
    Mail,

    /** A new issue of the project in the browser, for who has an account on GitHub. */
    GitHub,
}

/**
 * The feedback button of an app: a small round button that opens a form (what kind, what
 * happened or what is wished, whether the app, kpui's version and the platform go along) and
 * sends it the way [Feedback.way] says: through the project's feedback service, or as a mail
 * in the sender's mail app. Neither asks for an account; a line under the form opens the
 * report as an issue on GitHub for who has one. One line in any view:
 * `child(FeedbackButton("Camera"))`.
 */
class FeedbackButton(
    /** The app's name, which starts the report's title. */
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

    /** Where the sender can be answered, if they say; it goes along only through the service. */
    var contact by state("")

    /** Whether the report is on its way to the service. */
    var sending by state(false)
        private set

    /** Whether the service took the last report: the form says thanks instead of asking. */
    var sent by state(false)
        private set

    /** What went wrong with the last try, in words for the sender; `null` when nothing did. */
    var problem: String? by state(null)
        private set

    /** Whether the report lies written in the mail app: the form says that sending it is still to be done there. */
    var mailed by state(false)
        private set

    // The way the form's main button takes: the service's, until it failed once for this report.
    private var mailInstead by state(false)

    // Whether no mail app took the report: the address and a copy are all there is to offer.
    private var noMailApp by state(false)

    // Whether [problem] is about the words of the report: it goes with the next change of them.
    private var insulting by state(false)

    private val way: FeedbackWay get() = if (mailInstead) FeedbackWay.Mail else Feedback.way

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
        // On a page of glass, as the weather's over its sky, the surface is a veil and no ground
        // to write on: there the form takes the app's own light or dark theme.
        val ask: ParentElement.() -> Unit = {
            dialog(open, onClose = { close() }, title = "Feedback on $app") {
                id("feedback-form")
                if (sent) thanks() else if (mailed) sendItThere() else form()
            }
        }
        if (theme.palette.surface.alpha < 0xFF) themed(themes()) { ask() } else ask()
    }

    private fun Div.thanks() {
        text("Thank you. Your report has arrived.")
        caption("The people who make kpui read every one.")
        div {
            row(); justifyEnd()
            button("Close", ButtonVariant.Primary) { id("feedback-close"); onClick { close() } }
        }
    }

    // A form that just closed looked as if the report was on its way, and the mail stayed a draft.
    private fun Div.sendItThere() {
        text("Now press send in your mail app.")
        caption("Your report is written there as an e-mail, but nothing is sent until you send it. If no mail app opened, write to ${Feedback.MAIL}.")
        div {
            row(); gap(8.px); justifyEnd(); wrap()
            button("Open it again") { id("feedback-again"); onClick { mail() } }
            button("Done", ButtonVariant.Primary) { id("feedback-done"); onClick { close() } }
        }
    }

    private fun Div.form() {
        val by = way
        caption(
            when (by) {
                FeedbackWay.Server -> "Wishes, bugs, anything. It goes straight to the people who make kpui, without your name or e-mail address. No account needed."
                else -> "Wishes, bugs, anything. It opens as an e-mail in your mail app, which you look over and send. No account needed, but we will see your e-mail address."
            },
        )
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
        // Phone keyboards compose every word until a space ends it: with one word written the
        // button would wait for that space.
        textArea(text, placeholder = placeholder(kind), minLines = 4, enabled = !sending, style = { id("feedback-text"); includeComposition() }) {
            text = it.take(Feedback.TEXT_LIMIT)
            if (insulting) {
                insulting = false
                problem = null
            }
        }
        if (by == FeedbackWay.Server) {
            // A mail carries its sender's address anyway; the service knows nobody.
            textField(contact, placeholder = "Your e-mail for an answer (optional)", enabled = !sending, style = { id("feedback-contact"); includeComposition(); w(100.percent) }) { contact = it }
        }
        checkbox(details, "Add the app, kpui's version and the platform (${Feedback.platform})") { details = it }
        problem?.let { said ->
            text(said) { size(13.px); color(theme.palette.danger) }
        }
        div {
            row(); gap(8.px); justifyEnd(); wrap()
            if (noMailApp) {
                button("Copy my text") { id("feedback-copy"); onClick { it.window.clipboardText = Feedback.body(app, text, details) } }
            }
            button("Cancel") { id("feedback-cancel"); onClick { close() } }
            val label = when {
                sending -> "Sending…"
                by == FeedbackWay.Server -> "Send"
                else -> "Send by e-mail"
            }
            button(label, ButtonVariant.Primary, enabled = text.isNotBlank() && !sending) {
                id("feedback-send")
                onClick { send() }
            }
        }
        div {
            id("feedback-github"); row(); justifyEnd(); cursorPointer()
            role(Role.Button); label("Open as an issue on GitHub instead")
            onClick { sendToGitHub() }
            caption("On GitHub? Open it as an issue instead") { underline() }
        }
    }

    /**
     * Sends the report the way the form's main button says: to the service, which answers in
     * the form, or to the mail app, after which the form says that the mail is to be sent there.
     */
    fun send() {
        if (text.isBlank() || sending) return
        problem = null
        if (!isDecent()) return
        if (way == FeedbackWay.Server) {
            val json = Feedback.report(app, kind, text, details, contact)
            sending = true
            launch {
                val failed = Feedback.send(json)
                sending = false
                if (failed == null) {
                    sent = true
                    text = ""
                } else {
                    // The report is not lost: the same form sends it as a mail.
                    problem = "$failed You can send it by e-mail instead."
                    mailInstead = true
                }
            }
            return
        }
        mail()
    }

    // Writes the report in the mail app; it is kept here until the form closes, for another try.
    private fun mail() {
        val address = Feedback.mailAddress(app, kind, text, details)
        val opener = Feedback.openMail
        val taken = if (opener != null) opener(address) else { Feedback.open(address); true }
        if (taken) {
            mailed = true
        } else {
            mailed = false
            noMailApp = true
            problem = "No mail app took the report. You can write to ${Feedback.MAIL} from anywhere; \"Copy my text\" takes what you wrote along."
        }
    }

    /** Opens the report as a new issue of the project in the browser, and closes the form. */
    fun sendToGitHub() {
        if (text.isBlank() || sending || !isDecent()) return
        Feedback.open(Feedback.issueAddress(app, kind, text, details))
        finish()
    }

    // Whether the report can go as it is; insults keep it in the form, which names them. They are
    // looked for only now: a form that watches every word would scold someone still writing.
    private fun isDecent(): Boolean {
        val insults = Insults.find(text)
        insulting = insults.isNotEmpty()
        if (insulting) {
            val named = insults.take(3).joinToString(", ") { "\"$it\"" }
            problem = "Please say it without insults or threats: $named. Nothing was sent, your text is still here."
        }
        return !insulting
    }

    // The report is in other hands: the form closes, emptied for the next one.
    private fun finish() {
        text = ""
        close()
    }

    private fun close() {
        // Handed to the mail app: the next report starts empty.
        if (mailed) text = ""
        mailed = false
        open = false
        sent = false
        problem = null
        mailInstead = false
        noMailApp = false
        insulting = false
    }

    private fun placeholder(kind: FeedbackKind) = when (kind) {
        FeedbackKind.Wish -> "What would you like the app to do?"
        FeedbackKind.Bug -> "What happened, and what did you expect?"
        FeedbackKind.Other -> "What would you like to tell us?"
    }

    private companion object {
        /** A speech bubble with a line in it. */
        const val FeedbackIcon = "M4 6h16v11H9l-5 4zM8 10.5h8M8 13.5h5"
    }
}
