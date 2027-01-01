package dev.kpui.examples.apps.chat

import dev.kpui.*

internal const val ASKED_IN_BROWSER = "Your server asks for that in your browser. Say yes there and come back."

/**
 * The server wants to know once more that it is the user, before something that can't be taken
 * back: by the password of the account, which is asked for here, or in the browser. [password]
 * is what is typed so far.
 */
internal fun Div.proofDialog(model: ChatModel, password: String, onPassword: (String) -> Unit) {
    val question = model.asksPassword
    fun close() {
        onPassword("")
        model.stopProving()
    }
    dialog(model.asksInBrowser, onClose = { close() }, title = "Is it you?", style = { w(340.px) }) {
        id("proof-browser")
        text(ASKED_IN_BROWSER) { size(15.px); lineHeight(1.4f); color(theme.palette.textMuted) }
        div { row(); justifyEnd(); button("Cancel") { id("proof-cancel"); onClick { close() } } }
    }
    dialog(question != null, onClose = { close() }, title = question?.title ?: "", style = { w(340.px) }) {
        id("proof")
        fun go() {
            if (password.isEmpty() || model.proving) return
            model.prove(password)
            onPassword("")
        }
        text("Your server asks for the password of your chat account.") { size(15.px); lineHeight(1.4f); color(theme.palette.textMuted) }
        textField(password, placeholder = "Password", enabled = !model.proving, style = {
            id("proof-password"); password(); autoFocus(); h(CONTROL.px); px(16.px); bg(theme.palette.window); onSubmit { go() }
        }) { onPassword(it) }
        question?.problem?.let { text(it) { size(14.px); lineHeight(1.4f); color(theme.palette.danger) } }
        div {
            row(); justifyEnd(); gap(8.px)
            button("Cancel") { id("proof-cancel"); onClick { close() } }
            button(if (model.proving) "Working…" else question?.yes ?: "", ButtonVariant.Danger, enabled = password.isNotEmpty() && !model.proving) { id("proof-go"); onClick { go() } }
        }
    }
}
