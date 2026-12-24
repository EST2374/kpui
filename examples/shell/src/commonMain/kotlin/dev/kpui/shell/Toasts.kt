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
    picture(model.system, notice.icon, notice.app.ifEmpty { notice.title }, 36f)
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

/** The action that is a click on the notification itself. */
internal const val DEFAULT = "default"

/** A notification's body may carry a little HTML; this is its text. */
fun plainText(markup: String): String = markup
    .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n").replace(Regex("</?[a-zA-Z][^>]*>"), "")
    .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&#39;", "'").replace("&amp;", "&").trim()
