package dev.kpui.examples.apps.chat

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.avatar
import dev.kpui.examples.apps.drop

/** What the app shows before there are chats: the welcome with the ways in, and right after signing in the recovery key. */
internal class StartView(private val model: ChatModel) : View() {
    // Which question the dialog asks, and what is typed into it.
    private var asking by state<Question?>(null)
    private var answer by state("")
    private var password by state("")
    private var kept by state(false)

    // The recovery key that opens the messages on this device, while it is typed.
    private var key by state("")
    private var losing by state(false)

    private enum class Question { Invite, Server, Login }

    override fun render(): Element = div {
        col(); flex1(); minH(0.px); wFull(); maxW(460.px); mxAuto()
        val account = model.accountPage
        when {
            model.keepingKey -> {
                underTop(bar = { topBar("Recovery key") }) { room -> scrolled(room) { recoveryKey(model, KeyStep(kept, keep = { kept = it }, done = { model.keyIsSafe() })) } }
            }
            model.signedIn -> {
                onBack { model.unlockLater() }
                underTop(bar = { topBar("New device", onBack = { model.unlockLater() }) }) { room -> scrolled(room) { unlock() } }
                loseOldKey()
            }
            account != null -> {
                onBack { model.closeAccount() }
                child(account)
            }
            else -> welcome()
        }
    }

    /** A page that scrolls under its bar, which takes [room] at the top. */
    private fun Div.scrolled(room: Px, content: Div.() -> Unit) = div {
        id("page-content"); col(); flex1(); minH(0.px); overflowYScroll(); pt(room); scrollPadding(top = room)
        div { col(); minH(Fraction(1f)); pb(16.px); content() }
    }

    /** What lets a new device in to the messages the user has already. */
    private fun Div.unlock() {
        val locked = model.locked ?: return
        div { px(20.px); pb(10.px); flexNone(); text("Unlock your messages") { size(22.px); weight(FontWeight.Medium); lineHeight(1.25f); role(Role.Heading) } }
        lead(
            "Until you do, this device can't read them. " + when {
                locked.byKey && locked.byDevice -> "Type in your recovery key, or use a device where you read them already."
                locked.byKey -> "Type in the recovery key you wrote down when you started."
                locked.byDevice -> "Use a device where you read them already."
                else -> "There is no recovery key for them and no other device, so you need a new key."
            },
        )
        val busy = model.entering && !losing
        val wide: Div.() -> Unit = { h(50.px); mx(12.px); flexNone() }
        if (locked.byKey) {
            fun go() {
                if (key.isNotBlank()) model.unlock(key)
            }
            div {
                col(); px(12.px); pb(12.px); gap(8.px); flexNone()
                textArea(key, placeholder = "Recovery key", minLines = 2, enabled = !busy, style = {
                    id("unlock-key"); wFull(); px(16.px); py(12.px); fontFamily("monospace"); onSubmit { go() }
                }) { key = it }
                if (!losing) problem { px(10.px) }
            }
            button(if (busy) "Unlocking…" else "Unlock", ButtonVariant.Primary, enabled = key.isNotBlank() && !busy) { id("unlock-go"); wide(); onClick { go() } }
        }
        if (locked.byDevice) {
            button("Use another device", if (locked.byKey) ButtonVariant.Default else ButtonVariant.Primary, enabled = !busy) {
                id("unlock-device"); wide(); if (locked.byKey) mt(10.px); onClick { model.compare(null) }
            }
        }
        div { flex1(); minH(24.px) }
        button(if (locked.byKey || locked.byDevice) "I have neither" else "Make a new key", ButtonVariant.Ghost, enabled = !busy) {
            id("unlock-lost"); wide()
            onClick {
                password = ""
                model.cancelEntry()
                losing = true
            }
        }
    }

    /** The way on for somebody who has lost the key and every device, and what it costs. */
    private fun Div.loseOldKey() {
        fun leave() {
            losing = false
            password = ""
            model.cancelEntry()
        }
        dialog(losing, onClose = { leave() }, title = "Make a new key?", style = { w(340.px) }) {
            id("new-key")
            text("Messages from before now stay locked for good, unless you find your old device. People who compared emoji with you have to do it again.") {
                size(15.px); lineHeight(1.4f); color(theme.palette.textMuted)
            }
            val asks = model.newKeyNeedsPassword
            fun go() {
                if (!asks || password.isNotEmpty()) model.newKey(password.takeIf { asks })
            }
            if (asks) {
                textField(password, placeholder = "Password of your account", enabled = !model.entering, style = {
                    id("new-key-password"); password(); autoFocus(); h(CONTROL.px); px(16.px); bg(theme.palette.window); onSubmit { go() }
                }) { password = it }
            }
            if (model.asksInBrowser) text(ASKED_IN_BROWSER) { size(15.px); lineHeight(1.4f) }
            problem()
            div {
                row(); justifyEnd(); gap(8.px)
                button("Cancel") { id("new-key-cancel"); onClick { leave() } }
                button(if (model.entering) "Working…" else "Make a new key", ButtonVariant.Danger, enabled = !model.entering && (!asks || password.isNotEmpty())) { id("new-key-go"); onClick { go() } }
            }
        }
    }

    private fun Div.welcome() = div {
        id("welcome"); col(); flex1(); minH(0.px); overflowYScroll(); px(24.px); py(24.px)
        div { flex1(); minH(200.px); col(); center(); bubbles() }
        text("Write to the people you know") { size(28.px); weight(FontWeight.Medium); lineHeight(1.2f); role(Role.Heading) }
        val locked = "Messages are locked on your device before they leave it. The server passes them on and can't read them."
        text((if (model.encrypts) locked else "Messages are not locked yet: whoever runs the server could read them.") + " No phone number needed.") {
            size(15.px); lineHeight(1.45f); color(theme.palette.textMuted); mt(12.px); mb(24.px)
        }
        // A dialog says itself what went wrong in it.
        val trouble = (model.entryProblem ?: model.signedOutBecause)?.takeIf { asking == null }
        if (trouble != null) text(trouble) { size(15.px); lineHeight(1.4f); color(theme.palette.danger); mb(16.px); flexNone() }
        val wide: Div.() -> Unit = { wFull(); h(50.px); flexNone() }
        val busy = model.entering && asking == null
        if (!model.inPage) {
            button(if (busy) "Signing in…" else "Sign in with your kpui account", ButtonVariant.Primary, enabled = !busy) { id("sign-in"); wide(); onClick { signIn() } }
            button("I have an invite", enabled = !busy) { id("have-invite"); wide(); mt(10.px); onClick { if (!model.openAccount()) ask(Question.Invite) } }
            button("Use another server", ButtonVariant.Ghost, enabled = !busy) { id("other-server"); wide(); mt(6.px); onClick { ask(Question.Server) } }
        } else {
            // Where the device has no account of its own, the server's name is the way in; its own page asks for the rest.
            button(if (busy) "Signing in…" else "Sign in", ButtonVariant.Primary, enabled = !busy) { id("other-server"); wide(); onClick { ask(Question.Server) } }
        }
        question()
    }

    /** The dialog for what a way in needs: an invite, a server's name, and then what that server asks for. */
    private fun Div.question() {
        val server = model.entryServer
        val question = if (asking == Question.Server && server != null) Question.Login else asking
        val title = when (question) {
            Question.Invite -> "Your invite"
            Question.Login -> "Sign in to ${server?.name}"
            else -> "Name of the server"
        }
        dialog(question != null, onClose = { close() }, title = title, style = { w(340.px) }) {
            id("start-form")
            when (question) {
                Question.Login -> if (server != null) login(server)
                else -> single(question == Question.Invite)
            }
        }
    }

    /** The form with one field. */
    private fun Div.single(invite: Boolean) {
        fun go() {
            if (answer.isBlank()) return
            if (invite) {
                close()
                signIn()
            } else {
                model.findServer(answer)
                answer = ""
            }
        }
        textField(answer, placeholder = if (invite) "Link or code" else "chat.example", enabled = !model.entering, style = {
            id("start-answer"); autoFocus(); h(CONTROL.px); px(16.px); bg(theme.palette.window); onSubmit { go() }
        }) { answer = it }
        problem()
        actions(if (model.entering) "Looking…" else "Continue", "start-go", answer.isNotBlank()) { go() }
    }

    /** What [server] takes: a name and a password, its own page in the browser, or either. */
    private fun Div.login(server: ChatServer) {
        fun go() {
            if (answer.isNotBlank() && password.isNotEmpty()) model.signIn(server, answer, password)
        }
        if (server.password) {
            val field: TextInput.() -> Unit = { h(CONTROL.px); px(16.px); bg(theme.palette.window); onSubmit { go() } }
            textField(answer, placeholder = "Name", enabled = !model.entering, style = { id("start-name"); autoFocus(); field() }) { answer = it }
            textField(password, placeholder = "Password", enabled = !model.entering, style = { id("start-password"); password(); field() }) { password = it }
        } else {
            val how = if (model.inPage) "It opens in place of this one and brings you back here." else "It opens in your browser and brings you back here."
            text("${server.name} asks for your name on its own page. $how") {
                size(15.px); lineHeight(1.4f); color(theme.palette.textMuted)
            }
        }
        if (!server.password && !server.browser) text("This app can't sign in there from this device.") { size(15.px); color(theme.palette.danger) }
        problem()
        if (server.password && server.browser) {
            button(if (model.inPage) "Use the server's page instead" else "Use the browser instead", ButtonVariant.Ghost, enabled = !model.entering) { id("start-browser"); selfStart(); onClick { model.signInWithBrowser(server) } }
        }
        if (server.password) actions(if (model.entering) "Signing in…" else "Sign in", "start-go", answer.isNotBlank() && password.isNotEmpty()) { go() }
        else {
            val go = if (model.inPage) "Go to its page" else "Open the browser"
            val going = if (model.inPage) "Going there…" else "Waiting for the browser…"
            actions(if (model.entering) going else go, "start-go", server.browser) { model.signInWithBrowser(server) }
        }
    }

    private fun Div.problem(style: Text.() -> Unit = {}) {
        model.entryProblem?.let { text(it) { size(14.px); lineHeight(1.4f); color(theme.palette.danger); style() } }
    }

    private fun Div.actions(label: String, key: String, ready: Boolean, go: () -> Unit) = div {
        row(); justifyEnd(); gap(8.px)
        button("Cancel") { id("start-cancel"); onClick { close() } }
        button(label, ButtonVariant.Primary, enabled = ready && !model.entering) { id(key); onClick { go() } }
    }

    private fun close() {
        asking = null
        password = ""
        model.cancelEntry()
    }

    private fun signIn() {
        kept = false
        model.signIn()
    }

    private fun ask(what: Question) {
        answer = ""
        password = ""
        model.cancelEntry()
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
