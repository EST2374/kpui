package dev.kpui.examples.apps.chat

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.avatar
import dev.kpui.examples.apps.drop

/** What the app shows before there are chats: the welcome, and right after signing in the recovery key. */
internal class StartView(private val model: ChatModel) : View() {
    // The field for an invite or a server's address, whichever the user asked for.
    private var asking by state<String?>(null)
    private var answer by state("")
    private var kept by state(false)

    override fun render(): Element = div {
        col(); flex1(); minH(0.px); wFull(); maxW(460.px); mxAuto()
        if (model.keepingKey) {
            topBar("Recovery key")
            div { id("page-content"); col(); flex1(); minH(0.px); overflowYScroll(); div { col(); minH(Fraction(1f)); pb(16.px); recoveryKey(model, KeyStep(kept, keep = { kept = it }, done = { model.keyIsSafe() })) } }
        } else {
            welcome()
        }
    }

    private fun Div.welcome() = div {
        id("welcome"); col(); flex1(); minH(0.px); overflowYScroll(); px(24.px); py(24.px)
        div { flex1(); minH(200.px); col(); center(); bubbles() }
        text("Write to the people you know") { size(28.px); weight(FontWeight.Medium); lineHeight(1.2f); role(Role.Heading) }
        text("Messages are locked on your device before they leave it. The server passes them on and can't read them. No phone number needed.") {
            size(15.px); lineHeight(1.45f); color(theme.palette.textMuted); mt(12.px); mb(24.px)
        }
        val wide: Div.() -> Unit = { wFull(); h(50.px); flexNone() }
        button("Sign in with your kpui account", ButtonVariant.Primary) { id("sign-in"); wide(); onClick { signIn() } }
        button("I have an invite") { id("have-invite"); wide(); mt(10.px); onClick { ask("Your invite") } }
        button("Use another server", ButtonVariant.Ghost) { id("other-server"); wide(); mt(6.px); onClick { ask("Address of the server") } }
        dialog(asking != null, onClose = { asking = null }, title = asking, style = { w(340.px) }) {
            id("start-form")
            fun go() {
                if (answer.isBlank()) return
                asking = null
                signIn()
            }
            textField(answer, placeholder = if (asking == "Your invite") "Link or code" else "chat.example", style = {
                id("start-answer"); autoFocus(); h(CONTROL.px); px(16.px); bg(theme.palette.window); onSubmit { go() }
            }) { answer = it }
            div {
                row(); justifyEnd(); gap(8.px)
                button("Cancel") { id("start-cancel"); onClick { asking = null } }
                button("Continue", ButtonVariant.Primary, enabled = answer.isNotBlank()) { id("start-go"); onClick { go() } }
            }
        }
    }

    private fun signIn() {
        kept = false
        model.signIn()
    }

    private fun ask(what: String) {
        answer = ""
        asking = what
    }

    /** Two bubbles, one answering the other: the app in one picture. */
    private fun Div.bubbles() = div {
        relative(); w(300.px); h(210.px); flexNone()
        val palette = theme.palette
        fun Div.lines(color: Color, first: Float, second: Float) {
            col(); justifyCenter(); gap(14.px); pl(26.px)
            div { w(first.px); h(10.px); roundedFull(); bg(color) }
            div { w(second.px); h(10.px); roundedFull(); bg(color) }
        }
        div {
            absolute(); left(0.px); top(0.px); w(182.px); h(114.px); bubbleCorners(mine = false, first = true, 30f); bg(palette.surface)
            lines(palette.text.withAlpha(0.12f), 110f, 76f)
        }
        div {
            absolute(); right(0.px); bottom(0.px); w(184.px); h(128.px); bubbleCorners(mine = true, first = true, 30f); bg(palette.accent)
            // Around it the page's colour, where it lies over the other one.
            shadow(palette.window, blur = 0.px, spread = 6.px)
            lines(palette.onAccent.withAlpha(0.85f), 124f, 96f)
            pb(18.px)
            icon(AppIcons.Check) { absolute(); right(20.px); bottom(14.px); size(30.px); stroke(3f); color(palette.onAccent) }
        }
    }
}

/**
 * The recovery key and why it matters. With [step] it is the step after signing in: a check
 * box says that the key is kept before the button goes on.
 */
internal fun Div.recoveryKey(model: ChatModel, step: KeyStep? = null) {
    val palette = theme.palette
    if (step != null) {
        div { px(20.px); pb(10.px); flexNone(); text("Write this down now") { size(22.px); weight(FontWeight.Medium); lineHeight(1.25f) } }
    }
    lead("With this key a new device can open your old messages. Without the key and without your old device they are gone. Nobody can reset it, not even us.")
    div {
        id("key"); mx(12.px); p(18.px, 12.px); drop(18f); bg(palette.surface); flexNone(); grid(); gridCols(3); gapY(14.px)
        label("Recovery key: " + model.recoveryKey.joinToString(" "))
        for (group in model.recoveryKey) text(group) { size(18.px); fontFamily("monospace"); textCenter() }
    }
    div {
        row(); px(12.px); pt(12.px); flexNone()
        button("Copy") {
            id("copy-key"); flex1()
            onClick {
                it.window.clipboardText = model.recoveryKey.joinToString(" ")
                model.say("Copied. Keep it where only you find it.")
            }
        }
    }
    if (step != null) {
        div {
            col(); flex1(); justifyEnd(); gap(12.px); px(12.px); pt(24.px)
            checkbox(step.kept, "I have kept it somewhere safe", style = { id("kept"); h(44.px); px(8.px); textSize(15.px) }) { step.keep(it) }
            button("Continue", ButtonVariant.Primary, enabled = step.kept) { id("key-done"); h(50.px); onClick { step.done() } }
        }
    }
}

/** The recovery key as a step of the first start: whether the user said they kept it, and what follows. */
internal class KeyStep(val kept: Boolean, val keep: (Boolean) -> Unit, val done: () -> Unit)

/** How chats come over from WhatsApp, and how far they are. */
internal fun Div.importChats(model: ChatModel) {
    val palette = theme.palette
    lead("WhatsApp can export a chat, one at a time. Share the export with this app and it lands in the right place, with its dates and pictures.")
    for ((index, step) in listOf("Open a chat in WhatsApp", "Menu, More, Export chat", "Choose this app").withIndex()) {
        div {
            row(); itemsCenter(); gap(16.px); px(20.px); h(38.px); flexNone()
            text("${index + 1}") { size(15.px); weight(FontWeight.Medium); color(palette.accent); w(12.px); flexNone() }
            text(step) { size(15.px); flex1() }
        }
    }
    div { h(12.px); flexNone() }
    if (model.imported.isNotEmpty()) {
        sheetOfRows {
            for (chat in model.imported) {
                div {
                    row(); itemsCenter(); gap(14.px); minH(64.px); px(14.px); flexNone()
                    avatar(chat.name, chat.hue, 42.px)
                    div {
                        col(); flex1(); minW(0.px); gap(2.px)
                        text(chat.name) { size(16.px); ellipsis() }
                        text(chat.contents) { size(13.px); color(palette.textMuted); ellipsis() }
                    }
                    when (chat.percent) {
                        0 -> text("Waiting") { size(13.px); color(palette.textMuted); flexNone() }
                        100 -> icon(AppIcons.Check) { size(22.px); stroke(2f); color(palette.accent); flexNone() }
                        else -> text("${chat.percent}%") { size(14.px); weight(FontWeight.Medium); color(palette.accent); flexNone() }
                    }
                }
            }
        }
    }
    div { px(20.px); pt(12.px); flexNone(); text("Calls, status and stickers stay behind. WhatsApp is not changed, so you can keep both.") { size(13.px); lineHeight(1.4f); color(palette.textMuted) } }
    div { flex1(); minH(24.px) }
    div {
        row(); px(12.px); flexNone()
        when {
            model.imported.isEmpty() -> button("Choose exported chats", ButtonVariant.Primary) { id("import-start"); flex1(); h(50.px); onClick { model.startImport() } }
            else -> button("Go to my chats", ButtonVariant.Primary, enabled = model.importDone) { id("import-done"); flex1(); h(50.px); onClick { model.show(ChatTab.Chats) } }
        }
    }
}
