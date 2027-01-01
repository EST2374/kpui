package dev.kpui.shell

import dev.kpui.*

const val TOAST_WIDTH = 380

/** The seconds to choose from for how long a notification shows; 0 until it is closed. */
val TOAST_SECONDS = listOf(3, 5, 10, 30, 0)

/** The notifications that just came, in the corner of the screen and the newest next to its edge; as tall as they are. */
class ToastView(private val model: ShellModel, private val look: Themes) : View() {
    override fun render(): Element = themed(look) {
        col(); gap(8.px); w(TOAST_WIDTH.px); p(8.px); textColor(theme.palette.text); textSize(13.px)
        id("toasts"); onHover { model.holdToasts(it) }
        for (notice in model.shownToasts.let { if (model.toastCorner.bottom) it.asReversed() else it }) div {
            id("toast-${notice.id}")
            animate(1f, 180, from = 0f) { opacity(it) }
            drop(18f); bg(theme.palette.window); border(1.px, if (notice.urgent) theme.palette.danger else theme.palette.border); shadowLg()
            noticeRow(model, notice) { model.leave(notice.id, CloseReason.Dismissed) }
        }
    }
}

/** One notification, on its own or in the history; a click on it is its default action. */
fun ParentElement.noticeRow(model: ShellModel, notice: Notice, onClose: () -> Unit): Div = div {
    val palette = theme.palette
    row(); gap(12.px); p(12.px)
    picture(model.system, notice.icon, PictureKind.Passing, notice.app.ifEmpty { notice.title }, 36f)
    div {
        col(); flex1(); minW(0.px); gap(2.px)
        div {
            row(); itemsCenter(); gap(8.px)
            muted(notice.app) { size(11.px); ellipsis(); flex1() }
            muted(notice.time) { size(11.px) }
        }
        text(notice.title) { weight(FontWeight.Medium); ellipsis() }
        if (notice.body.isNotEmpty()) text(notice.body) { size(12.px); color(palette.textMuted); maxLines(4) }
        val buttons = notice.actions.filter { it.first != DEFAULT && it.second.isNotEmpty() }
        if (buttons.isNotEmpty()) div {
            row(); wrap(); gap(6.px); pt(6.px)
            for ((key, label) in buttons) button(label) { id("action-$key"); h(26.px); textSize(12.px); onClick { model.invoke(notice, key) } }
        }
    }
    iconButton(Icons.Close, "Close") { id("close-${notice.id}"); size(24.px); p(6.px); onClick { onClose() } }
    if (notice.actions.any { it.first == DEFAULT }) { cursorPointer(); onClick { model.invoke(notice, DEFAULT) } }
}

/**
 * [this] as far as a line of the shell can show it, with "…" where it was cut. What other programs say (a
 * notification, a window's title, what plays) may be megabytes, and every letter of it is laid out.
 */
fun String.shortened(most: Int = 300): String {
    if (length <= most) return this
    // Not between the two halves of one sign.
    val end = if (this[most - 1].isHighSurrogate()) most - 1 else most
    return substring(0, end) + "…"
}

/** The action that is a click on the notification itself. */
internal const val DEFAULT = "default"

/** A notification's body may carry a little HTML; this is its text. */
fun plainText(markup: String): String = withoutEntities(withoutTags(withBreaks(markup))).trim()

// Each of these three reads the text once. As patterns they looked from every "<" to the text's end for its ">",
// which a text of thousands of "<a" and no ">" made minutes in which the shell took no click.

/** `<br>`, `<BR/>` and `<br />` as ends of lines. */
private fun withBreaks(text: String): String {
    if ('<' !in text) return text
    val out = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        val end = if (text[i] == '<') breakEnd(text, i) else -1
        if (end < 0) out.append(text[i++]) else { out.append('\n'); i = end }
    }
    return out.toString()
}

/** Where the `<br>` that begins at [start] ends, or -1 if none does. */
private fun breakEnd(text: String, start: Int): Int {
    if (start + 3 >= text.length || text[start + 1] !in "bB" || text[start + 2] !in "rR") return -1
    var i = start + 3
    while (i < text.length && text[i] in " \t\n\u000B\u000C\r") i++
    if (i < text.length && text[i] == '/') i++
    return if (i < text.length && text[i] == '>') i + 1 else -1
}

/** Without what stands between `<` and `>` and begins as a tag does, with a letter or with `/` and a letter. */
private fun withoutTags(text: String): String {
    val last = text.lastIndexOf('>')
    if (last < 0) return text
    val out = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        val name = if (text[i] == '<' && i < last) (if (text[i + 1] == '/') i + 2 else i + 1) else -1
        if (name >= 0 && name < last && (text[name] in 'a'..'z' || text[name] in 'A'..'Z')) i = text.indexOf('>', name) + 1 else out.append(text[i++])
    }
    return out.toString()
}

private val ENTITIES = listOf("&lt;" to '<', "&gt;" to '>', "&quot;" to '"', "&apos;" to '\'', "&#39;" to '\'', "&amp;" to '&')

private fun withoutEntities(text: String): String {
    if ('&' !in text) return text
    val out = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        val entity = if (text[i] == '&') ENTITIES.firstOrNull { text.startsWith(it.first, i) } else null
        if (entity == null) out.append(text[i++]) else { out.append(entity.second); i += entity.first.length }
    }
    return out.toString()
}
