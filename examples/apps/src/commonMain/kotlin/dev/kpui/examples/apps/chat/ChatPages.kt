package dev.kpui.examples.apps.chat

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.avatar
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.tickCorners

/** The people to write to: who is here already, and the contacts who could be invited. */
internal class PeopleView(private val model: ChatModel) : View() {
    private var query by state("")
    private var grouping by state(false)
    private var groupName by state("")
    private var members by state(emptySet<Person>())

    override fun render(): Element = div {
        col(); flex1(); minH(0.px)
        topBar("People")
        div {
            row(); px(12.px); pb(10.px); flexNone()
            searchField(query, placeholder = "Name or @address", field = { includeComposition() }, style = { flex1(); minW(0.px) }) {
                query = it
                model.lookFor(it)
            }
        }
        div {
            id("people-list"); col(); flex1(); minH(0.px); overflowYScroll(); pb(8.px)
            val writes = model.peopleHere("").isNotEmpty()
            if (query.isBlank() && (writes || model.inviteLink.isNotEmpty())) {
                div {
                    row(); gap(8.px); px(12.px); flexNone()
                    if (writes) tile("New group", ChatIcons.People, "new-group") {
                        groupName = ""
                        members = emptySet()
                        grouping = true
                    }
                    if (model.inviteLink.isNotEmpty()) tile("Invite link", AppIcons.Copy, "invite-link") {
                        it.window.clipboardText = model.inviteLink
                        model.say("Link copied. It works once, for seven days.")
                    }
                }
            }
            val here = model.peopleHere(query)
            val contacts = model.contacts(query)
            if (here.isNotEmpty()) section("Already here")
            for (person in here) {
                personRow(person, person.address) {
                    id("person-${person.address}"); cursorPointer(); role(Role.Button); focusable()
                    hover { bg(theme.palette.text.withAlpha(0.04f)) }
                    active { bg(theme.palette.text.withAlpha(0.08f)) }
                    onClick { model.write(person) }
                }
            }
            if (contacts.isNotEmpty()) section("From your contacts")
            for (person in contacts) {
                val asked = person.name in model.invited
                personRow(person, person.address) {
                    button(if (asked) "Invited" else "Invite", enabled = !asked) { id("invite-${person.name}"); h(44.px); onClick { model.invite(person) } }
                }
            }
            val found = model.found
            if (found.isNotEmpty()) section("On your server")
            for (person in found) {
                personRow(person, person.address) {
                    id("found-${person.address}"); cursorPointer(); role(Role.Button); focusable()
                    hover { bg(theme.palette.text.withAlpha(0.04f)) }
                    active { bg(theme.palette.text.withAlpha(0.08f)) }
                    onClick { model.write(person) }
                }
            }
            if (here.isEmpty() && contacts.isEmpty() && found.isEmpty()) {
                div {
                    p(24.px); row(); justifyCenter(); flexNone()
                    val whoElse = if (model.inviteLink.isEmpty()) "" else " Whoever isn't here yet can come with an invite link."
                    text((if (query.isBlank()) "Nobody here yet." else "Nobody by that name.") + whoElse) {
                        size(14.px); color(theme.palette.textMuted); textCenter()
                    }
                }
            }
        }
        groupDialog()
    }

    private fun Div.tile(title: String, icon: String, key: String, action: (ClickEvent) -> Unit) = div {
        id(key); row(); itemsCenter(); gap(12.px); h(58.px); px(16.px); flex1(); minW(0.px); drop(18f); bg(theme.palette.surface)
        cursorPointer(); role(Role.Button); focusable()
        hover { bg(theme.palette.surface.mix(theme.palette.text, 0.09f)) }
        active { bg(theme.palette.surface.mix(theme.palette.text, 0.10f)) }
        onClick { action(it) }
        icon(icon) { size(20.px); stroke(1.8f); flexNone(); color(theme.palette.accent) }
        text(title) { size(15.px); weight(FontWeight.Medium); ellipsis() }
    }

    private fun Div.groupDialog() = dialog(grouping, onClose = { grouping = false }, title = "New group", style = { w(360.px) }) {
        id("group-form")
        textField(groupName, placeholder = "Name of the group", style = { id("group-name"); h(CONTROL.px); px(16.px); bg(theme.palette.window) }) { groupName = it }
        div {
            id("group-people"); col(); maxH(300.px); overflowYScroll(); mx((-8).px)
            for (person in model.peopleHere("")) {
                val chosen = person in members
                div {
                    id("member-${person.address}"); row(); itemsCenter(); gap(12.px); h(52.px); pl(8.px); pr(20.px); flexNone(); inside(14f)
                    role(Role.Checkbox); label(person.name); checked(chosen); cursorPointer(); focusable()
                    hover { bg(theme.palette.text.withAlpha(0.04f)) }
                    onClick { members = if (chosen) members - person else members + person }
                    avatar(person.name, person.hue, 36.px)
                    text(person.name) { size(15.px); flex1(); ellipsis() }
                    div {
                        size(24.px); tickCorners(24f); row(); center(); flexNone()
                        if (chosen) {
                            bg(theme.palette.accent)
                            icon(AppIcons.Check) { size(16.px); stroke(2.2f); color(theme.palette.onAccent) }
                        } else {
                            border(1.5f.px, theme.palette.borderStrong)
                        }
                    }
                }
            }
        }
        div {
            row(); justifyEnd(); gap(8.px)
            button("Cancel") { id("group-cancel"); onClick { grouping = false } }
            button("Make group", ButtonVariant.Primary, enabled = members.isNotEmpty()) {
                id("group-make")
                onClick {
                    grouping = false
                    model.newGroup(groupName, members.toList())
                }
            }
        }
    }
}

/** Someone with a second line under the name; [block] adds what stands at the end, or a click. */
private fun ParentElement.personRow(person: Person, line: String, side: Float = 44f, block: Div.() -> Unit = {}) = div {
    row(); itemsCenter(); gap(14.px); minH(60.px); px(20.px); flexNone()
    avatar(person.name, person.hue, side.px)
    div {
        col(); flex1(); minW(0.px); gap(2.px)
        text(person.name) { size(16.px); ellipsis() }
        text(line) { size(13.px); color(theme.palette.textMuted); ellipsis() }
    }
    block()
}

/** The user's own page: who they are, what keeps the messages safe, and what others see. */
internal class YouView(private val model: ChatModel) : View() {
    private var renaming by state(false)
    private var name by state("")
    private var leaving by state(false)
    private var deleting by state(false)
    private var saving by state(false)

    override fun render(): Element = div {
        col(); flex1(); minH(0.px)
        topBar("You")
        div {
            id("you-page"); col(); flex1(); minH(0.px); overflowYScroll(); pb(12.px)
            div {
                row(); itemsCenter(); gap(16.px); px(20.px); py(4.px); flexNone()
                avatar(model.me.name, model.me.hue, 64.px)
                div {
                    col(); flex1(); minW(0.px); gap(2.px)
                    text(model.me.name) { size(18.px); weight(FontWeight.Medium); ellipsis() }
                    text(model.me.address) { size(14.px); color(theme.palette.textMuted); ellipsis() }
                }
                tool(AppIcons.Edit, "Change your name", "rename") {
                    name = model.me.name
                    renaming = true
                }
            }
            section("Safety")
            sheetOfRows {
                if (model.recoveryKey.isNotEmpty()) settingRow(ChatIcons.Key, "Recovery key", "Opens old messages on a new device", "recovery", onClick = { model.open(ChatPage.Recovery) }) { forth() }
                val others = model.devices.size
                settingRow(
                    ChatIcons.Phone, "Devices", if (others == 0) "Only this one" else if (others == 1) "This one and one more" else "This one and $others more",
                    "devices", onClick = { model.lookAtDevices(); model.open(ChatPage.Devices) },
                ) { forth() }
                settingRow(ChatIcons.Server, "Server", model.server, "server", onClick = { model.lookAtServer(); model.open(ChatPage.Server) }) { forth() }
            }
            section("What others see")
            sheetOfRows {
                switchRow(AppIcons.DoubleCheck, "Read ticks", "Others see when you have read", "read-ticks", model.readTicks) { model.readTicks = it }
                switchRow(AppIcons.Edit, "Typing", "Others see that you are writing", "typing", model.showsTyping) { model.showsTyping = it }
            }
            section("Chats")
            sheetOfRows {
                if (model.bringsChats) settingRow(ChatIcons.Import, "Bring old chats along", "From WhatsApp", "import", onClick = { model.open(ChatPage.Import) }) { forth() }
                model.alerts?.let { alerts ->
                    settingRow(AppIcons.Chat, "While the app is closed", alerts.line, "alerts", onClick = { model.open(ChatPage.Alerts) }) { forth() }
                }
                if (model.exports) {
                    val running = model.exported
                    if (running == null) settingRow(ChatIcons.Import, "Save your chats", "All of them, as a file", "export", onClick = { saving = true }) { forth() }
                    else settingRow(ChatIcons.Import, "Saving your chats", running, "export") { button("Cancel") { id("export-cancel"); h(44.px); onClick { model.cancelExport() } } }
                }
                switchRow(ChatIcons.Bell, "Words in notifications", "Otherwise only that someone wrote", "previews", model.previews) { model.previews = it }
            }
            div { h(12.px); flexNone() }
            sheetOfRows {
                settingRow(ChatIcons.Leave, "Sign out", "", "sign-out", danger = true, onClick = { leaving = true })
                settingRow(ChatIcons.Trash, "Delete account", "", "delete-account", danger = true, onClick = { deleting = true })
            }
        }
        dialog(renaming, onClose = { renaming = false }, title = "Your name", style = { w(340.px) }) {
            id("rename-form")
            fun keep() {
                model.rename(name)
                renaming = false
            }
            textField(name, placeholder = "Name", style = {
                id("own-name"); autoFocus(); h(CONTROL.px); px(16.px); bg(theme.palette.window); onSubmit { keep() }
            }) { name = it }
            div {
                row(); justifyEnd(); gap(8.px)
                button("Cancel") { id("rename-cancel"); onClick { renaming = false } }
                button("Save", ButtonVariant.Primary, enabled = name.isNotBlank()) { id("rename-save"); onClick { keep() } }
            }
        }
        val waiting = when (val count = if (leaving) model.waiting else 0) {
            0 -> ""
            1 -> " A message that was not sent yet is lost."
            else -> " $count messages that were not sent yet are lost."
        }
        confirm(
            leaving, "Sign out here?", "This device forgets your chats." + (if (model.recoveryKey.isEmpty()) "" else " With your recovery key they come back when you sign in again.") + waiting, "Sign out",
            onClose = { leaving = false },
        ) { model.signOut() }
        confirm(
            deleting, "Delete your account?",
            "Your account on ${model.server}, your chats and your keys are gone for good, on all your devices. The people you wrote to keep what they have. You can't have this address again, not even with your kpui account.",
            "Delete account", onClose = { deleting = false },
        ) { model.deleteAccount() }
        dialog(saving, onClose = { saving = false }, title = "Save your chats?", style = { w(340.px) }) {
            id("export-form")
            text("You get a file with every message in plain words. Whoever has the file can read them.") { size(15.px); lineHeight(1.4f); color(theme.palette.textMuted) }
            div {
                row(); justifyEnd(); gap(8.px)
                button("Cancel") { id("export-no"); onClick { saving = false } }
                button("Save", ButtonVariant.Primary) {
                    id("export-yes")
                    onClick {
                        saving = false
                        model.export(it.window)
                    }
                }
            }
        }
    }
}

/** A row with a switch at its end; the whole row turns it. */
private fun ParentElement.switchRow(icon: String, title: String, line: String, key: String, on: Boolean, change: (Boolean) -> Unit) =
    settingRow(icon, title, line, key, onClick = { change(!on) }) { switch(on, style = { id("switch"); label(title) }) { change(it) } }

/** Asks before something that can't be taken back. */
private fun Div.confirm(open: Boolean, title: String, line: String, yes: String, onClose: () -> Unit, run: () -> Unit) =
    dialog(open, onClose = onClose, title = title, style = { w(340.px) }) {
        text(line) { size(15.px); color(theme.palette.textMuted) }
        div {
            row(); justifyEnd(); gap(8.px); pt(4.px)
            button("Cancel") { id("confirm-no"); onClick { onClose() } }
            button(yes, ButtonVariant.Danger) {
                id("confirm-yes")
                onClick {
                    onClose()
                    run()
                }
            }
        }
    }

/** The page above the tabs, whichever [ChatModel.page] names. */
internal class PageView(private val model: ChatModel) : View() {
    private var leaving by state(false)

    override fun render(): Element = div {
        col(); flex1(); minW(0.px); minH(0.px)
        val chat = model.shown
        when (model.page) {
            ChatPage.Info -> if (chat != null) info(chat)
            ChatPage.Recovery -> page("Recovery key") { recoveryKey(model) }
            ChatPage.Import -> page("Bring old chats along") { importChats(model) }
            ChatPage.Devices -> page("Devices") { devices() }
            ChatPage.Server -> page("Server") { server() }
            ChatPage.Alerts -> page("Messages for you") { alertWays(model) }
            null -> Unit
        }
    }

    private fun Div.page(title: String, content: Div.() -> Unit) {
        topBar(title, onBack = { model.closePage() })
        div {
            id("page-content"); col(); flex1(); minH(0.px); overflowYScroll()
            div { col(); wFull(); maxW(PAGE.px); mxAuto(); minH(Fraction(1f)); pb(16.px); content() }
        }
    }

    // -----------------------------------------------------------------------------------------
    // About a chat
    // -----------------------------------------------------------------------------------------

    private fun Div.info(chat: Chat) {
        val palette = theme.palette
        relative()
        // The light of what heads the page, in its own colour (docs/LOOK.md, "a glow").
        val glow = hsla(chat.hue, 0.60f, 0.55f, if (theme.isDark) 0.20f else 0.16f)
        canvas({ absolute(); left(0.px); right(0.px); top(0.px); h(360.px) }) {
            soft(Rect(width / 2f - 150f, -20f, 300f, 300f), glow, 90f)
        }
        topBar("", onBack = { model.closePage() })
        div {
            id("page-content"); col(); flex1(); minH(0.px); overflowYScroll()
            div {
                col(); wFull(); maxW(PAGE.px); mxAuto(); pb(16.px)
                div {
                    col(); itemsCenter(); gap(4.px); px(20.px); pb(18.px); flexNone()
                    avatar(chat.name, chat.hue, 104.px)
                    text(chat.name) { size(24.px); weight(FontWeight.Medium); textCenter(); role(Role.Heading); mt(12.px) }
                    text(if (chat.group) "${chat.people.size + 1} people" else chat.people.firstOrNull()?.address.orEmpty()) { size(14.px); color(palette.textMuted) }
                }
                val person = chat.people.singleOrNull().takeIf { !chat.group }
                sheetOfRows {
                    val on = !chat.muted
                    settingRow(if (on) ChatIcons.Bell else ChatIcons.BellOff, "Notifications", if (on) "Everything" else "None", "notifications", onClick = { model.setMuted(chat.id, on) }) {
                        switch(on, style = { id("switch"); label("Notifications") }) { model.setMuted(chat.id, !it) }
                    }
                    when {
                        !chat.private -> settingRow(ChatIcons.Server, "Not private", chat.readers.replace("this chat", "it"), "private")
                        person == null -> settingRow(AppIcons.Lock, "Private", chat.readers.replace("this chat", "it"), "private")
                        person.address in model.checked -> settingRow(AppIcons.Lock, "Private", "Checked in person", "private")
                        else -> settingRow(AppIcons.Lock, "Private", "Make sure it is really ${person.firstName}", "private", onClick = { model.compare(person) }) { forth() }
                    }
                }
                val pictures = chat.messages.filter { it.picture != null || it.file?.kind == ChatFile.Kind.Picture }
                if (pictures.isNotEmpty()) {
                    section(if (pictures.size == 1) "1 picture" else "${pictures.size} pictures")
                    div {
                        id("pictures"); row(); gap(8.px); px(12.px); flexNone(); overflowXScroll()
                        for (message in pictures.asReversed()) {
                            div {
                                id("picture-${message.id}"); w(96.px); h(80.px); relative(); overflowHidden(); flexNone(); drop(14f)
                                role(Role.Image); label(message.picture?.label ?: "Picture")
                                val sample = message.picture
                                if (sample != null) canvas({ absolute(); inset(0.px) }) { paint(sample) }
                                else img(model.picture(chat.id, message, whole = false)) { absolute(); inset(0.px); fit(ObjectFit.Cover); bg(theme.palette.text.withAlpha(0.06f)) }
                            }
                        }
                    }
                }
                if (chat.group) {
                    section("People")
                    sheetOfRows {
                        personRow(model.me, "You", side = 40f) { px(16.px) }
                        for (member in chat.people) {
                            personRow(member, if (member.address in model.checked) "Checked in person" else member.address, side = 40f) {
                                px(16.px); id("member-${member.address}"); cursorPointer(); role(Role.Button); focusable()
                                hover { bg(palette.text.withAlpha(0.04f)) }
                                active { bg(palette.text.withAlpha(0.08f)) }
                                onClick { model.write(member) }
                            }
                        }
                    }
                }
                div { h(16.px); flexNone() }
                sheetOfRows {
                    if (chat.group) settingRow(ChatIcons.Leave, "Leave group", "", "leave", danger = true, onClick = { leaving = true })
                    else settingRow(ChatIcons.Trash, "Delete chat", "", "leave", danger = true, onClick = { leaving = true })
                }
            }
        }
        confirm(
            leaving, if (chat.group) "Leave ${chat.name}?" else "Delete this chat?",
            if (chat.group) "You no longer get what is written there. Somebody in the group can let you in again."
            else "It goes from your devices. ${chat.firstName} keeps their copy.",
            if (chat.group) "Leave" else "Delete", onClose = { leaving = false },
        ) { model.remove(chat.id) }
    }

    // -----------------------------------------------------------------------------------------
    // The user's devices and their server
    // -----------------------------------------------------------------------------------------

    private fun Div.devices() {
        lead("Every device here can read your messages. Sign out what you no longer use.")
        sheetOfRows {
            settingRow(ChatIcons.Phone, "This device", "In use now", "this-device")
            for (device in model.devices) {
                settingRow(ChatIcons.Computer, device.name, device.lastUsed, "device-${device.id}") {
                    button("Sign out", enabled = !model.proving) { id("sign-out-${device.id}"); h(44.px); onClick { model.signOutDevice(device) } }
                }
            }
        }
    }

    private fun Div.server() {
        val private = model.encrypts && model.chats.all { it.private }
        lead("Your messages go through this server and wait there until everyone has them." + if (private) " It can't read them." else "")
        sheetOfRows {
            settingRow(ChatIcons.Server, model.server, "You are ${model.me.address} there", "server-name")
            settingRow(AppIcons.Lock, "What it knows", if (private) "Who writes with whom, and when. Not what." else "Who writes with whom, when, and in chats that are not private also what.", "server-knows")
        }
        model.aboutServer?.let { about ->
            section("Who runs it")
            sheetOfRows {
                for (contact in about.contacts) copied(contact, "For questions about your data")
                about.page?.let { copied(it, "Their page for questions") }
                if (about.contacts.isEmpty() && about.page == null) settingRow(ChatIcons.People, "It doesn't say", "Ask whoever invited you", "server-people")
            }
        }
        section("Who this app talks to")
        sheetOfRows {
            for (one in model.contacted) settingRow(ChatIcons.Forward, one.server, one.why, "contacted-${one.server}")
        }
        div {
            px(20.px); pt(12.px); flexNone()
            text("Nobody else. The app counts nothing, and never looks up a link that somebody sends you.") { size(13.px); lineHeight(1.4f); color(theme.palette.textMuted) }
        }
    }

    private fun ParentElement.copied(what: String, line: String) = settingRow(ChatIcons.People, what, line, "contact-$what") {
        tool(AppIcons.Copy, "Copy $what", "copy-$what") {
            it.window.clipboardText = what
            model.say("Copied")
        }
    }

    private companion object {
        /** As wide as a page of settings gets in a wide window. */
        const val PAGE = 620
    }
}

/** What a page is about, in a sentence or two above the rest. */
internal fun ParentElement.lead(line: String) = div {
    px(20.px); pt(4.px); pb(14.px); flexNone()
    text(line) { size(15.px); lineHeight(1.45f); color(theme.palette.textMuted) }
}
