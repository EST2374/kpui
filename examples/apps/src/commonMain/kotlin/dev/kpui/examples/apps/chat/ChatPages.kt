package dev.kpui.examples.apps.chat

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.headColor
import dev.kpui.examples.apps.headGlow
import dev.kpui.examples.apps.shadeOnceScrolled

/** The people to write to: who is here already, and the contacts who could be invited. */
internal class PeopleView(private val model: ChatModel) : View() {
    private var query by state("")
    private var grouping by state(false)
    private var groupName by state("")
    private val picker = PeoplePicker(model)

    override fun render(): Element = div {
        col(); flex1(); minH(0.px)
        // The page runs on under its title and the status bar (docs/LOOK.md, "The top is the page's").
        underTop(bar = { topBar("People") }) { room ->
            div {
                id("people-list"); col(); flex1(); minH(0.px); overflowYScroll(); fadeFoot(); pt(room); pb(8.px); scrollPadding(top = room)
                div {
                    row(); px(12.px); pb(10.px); flexNone()
                    searchField(query, placeholder = "Name, @address or a group's link", field = { includeComposition() }, style = { flex1(); minW(0.px) }) {
                        query = it
                        model.lookFor(it)
                    }
                }
                val writes = model.peopleHere("").isNotEmpty()
                if (query.isBlank() && (writes || model.inviteLink.isNotEmpty())) {
                    div {
                        row(); gap(8.px); px(12.px); flexNone()
                        if (writes) tile("New group", ChatIcons.People, "new-group") {
                            groupName = ""
                            model.dropGroupPicture()
                            picker.begin()
                            grouping = true
                        }
                        if (model.inviteLink.isNotEmpty()) tile("Invite link", AppIcons.Copy, "invite-link") {
                            it.window.clipboardText = model.inviteLink
                            model.say("Link copied. It works once, for seven days.")
                        }
                    }
                }
                val link = model.isGroupLink(query)
                if (link) {
                    section("A group's link")
                    settingRow(ChatIcons.People, "Join this group", "Or ask to, where somebody has to let you in", "group-link") {
                        button("Join", ButtonVariant.Primary) {
                            id("join-group"); h(44.px)
                            onClick {
                                model.joinGroup(query)
                                query = ""
                            }
                        }
                    }
                }
                val here = model.peopleHere(query)
                val contacts = model.contacts(query)
                if (here.isNotEmpty()) section("Already here")
                for (person in here) {
                    personRow(model, person, person.address) {
                        id("person-${person.address}"); cursorPointer(); role(Role.Button); focusable()
                        hover { bg(theme.palette.text.withAlpha(0.04f)) }
                        active { bg(theme.palette.text.withAlpha(0.08f)) }
                        onClick { model.write(person) }
                    }
                }
                if (contacts.isNotEmpty()) section("From your contacts")
                for (person in contacts) {
                    val asked = person.name in model.invited
                    personRow(model, person, person.address) {
                        button(if (asked) "Invited" else "Invite", enabled = !asked) { id("invite-${person.name}"); h(44.px); onClick { model.invite(person) } }
                    }
                }
                val found = model.found
                if (found.isNotEmpty()) section("On your server")
                for (person in found) {
                    personRow(model, person, person.address) {
                        id("found-${person.address}"); cursorPointer(); role(Role.Button); focusable()
                        hover { bg(theme.palette.text.withAlpha(0.04f)) }
                        active { bg(theme.palette.text.withAlpha(0.08f)) }
                        onClick { model.write(person) }
                    }
                }
                if (here.isEmpty() && contacts.isEmpty() && found.isEmpty() && !link) {
                    div {
                        p(24.px); row(); justifyCenter(); flexNone()
                        val whoElse = if (model.inviteLink.isEmpty()) "" else " Whoever isn't here yet can come with an invite link."
                        text((if (query.isBlank()) "Nobody here yet." else "Nobody by that name.") + whoElse) {
                            size(14.px); color(theme.palette.textMuted); textCenter()
                        }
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
        div {
            row(); itemsCenter(); gap(14.px)
            groupPicture()
            textField(groupName, placeholder = "Name of the group", style = { id("group-name"); h(CONTROL.px); px(16.px); flex1(); minW(0.px); bg(theme.palette.window) }) { groupName = it }
        }
        if (model.groupPicture != null) text("Everybody in the group sees the picture, and so does your server.") {
            size(13.px); lineHeight(1.4f); color(theme.palette.textMuted)
        }
        with(picker) { people(emptySet()) { notify() } }
        div {
            row(); justifyEnd(); gap(8.px)
            button("Cancel") { id("group-cancel"); onClick { grouping = false } }
            button("Make group", ButtonVariant.Primary, enabled = picker.chosen.isNotEmpty() && !model.readingGroupPicture) {
                id("group-make")
                onClick {
                    grouping = false
                    model.newGroup(groupName, picker.chosen)
                }
            }
        }
    }

    /** A tap picks the picture of the group, and a cross takes it away again. */
    private fun Div.groupPicture() = div {
        val palette = theme.palette
        val image = model.groupPicture?.small?.image
        relative(); size(56.px); flexNone()
        div {
            id("group-picture"); size(56.px); roundedFull(); overflowHidden(); relative(); row(); center(); bg(palette.window)
            role(Role.Button); label(if (image == null) "Pick a picture" else "Pick another picture"); cursorPointer(); focusable(); keepFocus()
            hover { bg(palette.window.mix(palette.text, 0.05f)) }
            active { bg(palette.window.mix(palette.text, 0.10f)) }
            onClick { model.pickGroupPicture(it.window) }
            when {
                image != null -> img(image) { absolute(); inset(0.px); roundedFull(); fit(ObjectFit.Cover) }
                model.readingGroupPicture -> progressCircle()
                else -> icon(AppIcons.Photo) { size(22.px); stroke(1.8f); color(palette.accent) }
            }
        }
        if (image != null) div {
            id("group-no-picture"); absolute(); top((-4).px); right((-4).px); size(26.px); roundedFull(); row(); center(); cursorPointer(); focusable(); keepFocus()
            role(Role.Button); label("No picture"); bg(palette.surface); border(1.px, palette.border)
            onClick { model.dropGroupPicture() }
            icon(AppIcons.Close) { size(14.px); stroke(2.4f); color(palette.text) }
        }
    }
}

/** Someone with a second line under the name; [block] adds what stands at the end, or a click. */
private fun ParentElement.personRow(model: ChatModel, person: Person, line: String, side: Float = 44f, block: Div.() -> Unit = {}) = div {
    row(); itemsCenter(); gap(14.px); minH(60.px); px(20.px); flexNone()
    face(model, person, side)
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
        // The page runs on under its title and the status bar (docs/LOOK.md, "The top is the page's").
        underTop(bar = { topBar("You") }) { room ->
            div {
                id("you-page"); col(); flex1(); minH(0.px); overflowYScroll(); fadeFoot(); pt(room); pb(12.px); scrollPadding(top = room)
                div {
                    row(); itemsCenter(); gap(16.px); px(20.px); py(4.px); flexNone()
                    face(model, model.me, 64f)
                    div {
                        col(); flex1(); minW(0.px); gap(2.px)
                        text(model.me.name) { size(18.px); weight(FontWeight.Medium); ellipsis() }
                        text(model.me.address) { size(14.px); color(theme.palette.textMuted); ellipsis() }
                    }
                    tool(AppIcons.Edit, "Change your name and picture", "rename") {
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
                        settingRow(AppIcons.Chat, "While the ${alerts.closed} is closed", alerts.line, "alerts", onClick = { model.open(ChatPage.Alerts) }) { forth() }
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
        }
        profileDialog(model, renaming, null, name, onName = { name = it }, onClose = { renaming = false })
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
internal fun Div.confirm(open: Boolean, title: String, line: String, yes: String, danger: Boolean = true, onClose: () -> Unit, run: () -> Unit) =
    dialog(open, onClose = onClose, title = title, style = { w(340.px) }) {
        text(line) { size(15.px); color(theme.palette.textMuted) }
        div {
            row(); justifyEnd(); gap(8.px); pt(4.px)
            button("Cancel") { id("confirm-no"); onClick { onClose() } }
            button(yes, if (danger) ButtonVariant.Danger else ButtonVariant.Primary) {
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
    private val infoScroll = ScrollHandle()
    private var changing by state(false)
    private var name by state("")
    private var adding by state(false)
    private val picker = PeoplePicker(model)

    /** Whose menu is open in a group, and who is about to be sent away. */
    private var menuOf by state<String?>(null)
    private var removes by state<Person?>(null)
    private var removing by state(false)

    /** Whether they are also kept out afterwards. */
    private var forGood by state(false)

    /** Who is about to become an admin for good. */
    private var appoints by state<Person?>(null)
    private var appointing by state(false)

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
        underTop(bar = { topBar(title, onBack = { model.closePage() }) }) { room ->
            div {
                id("page-content"); col(); flex1(); minH(0.px); overflowYScroll(); pt(room); scrollPadding(top = room)
                div { col(); wFull(); maxW(PAGE.px); mxAuto(); minH(Fraction(1f)); pb(16.px); content() }
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // About a chat
    // -----------------------------------------------------------------------------------------

    private fun Div.info(chat: Chat) {
        underTop(bar = {
            topBar("", onBack = { model.closePage() }) {
                if (chat.rights?.change == true) tool(AppIcons.Edit, "Change the name and picture", "change-group") {
                    name = chat.name
                    changing = true
                }
            }
        }, shade = Color.Transparent) { room ->
            infoBody(chat, room)
            shadeOnceScrolled { infoScroll.scrollY }
        }
    }

    private fun Div.infoBody(chat: Chat, room: Px) {
        val palette = theme.palette
        headGlow(headColor(null, chat.hue), size = 104f, middle = room.value + 52f) { infoScroll.scrollY }
        div {
            id("page-content"); col(); flex1(); minH(0.px); overflowYScroll(); trackScroll(infoScroll); pt(room); scrollPadding(top = room)
            div {
                col(); wFull(); maxW(PAGE.px); mxAuto(); pb(16.px)
                div {
                    col(); itemsCenter(); gap(4.px); px(20.px); pb(18.px); flexNone()
                    face(model, chat, 104f)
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
                    if (chat.group) joining(chat)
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
                if (chat.group) groupPeople(chat)
                div { h(16.px); flexNone() }
                sheetOfRows {
                    if (chat.group) settingRow(ChatIcons.Leave, "Leave group", "", "leave", danger = true, onClick = { leaving = true })
                    else settingRow(ChatIcons.Trash, "Delete chat", "", "leave", danger = true, onClick = { leaving = true })
                }
            }
        }
        confirm(
            leaving, if (chat.group) "Leave ${chat.name}?" else "Delete this chat?",
            if (chat.group) "You no longer get what is written there. Somebody in the group can let you in again." + onlyAdmin(chat)
            else "It goes from your devices. ${chat.firstName} keeps their copy.",
            if (chat.group) "Leave" else "Delete", onClose = { leaving = false },
        ) { model.remove(chat.id) }
        if (!chat.group) return
        profileDialog(model, changing, chat, name, onName = { name = it }, onClose = { changing = false })
        dialog(adding, onClose = { adding = false }, title = "Add people", style = { w(360.px) }) {
            id("add-form")
            with(picker) { people((chat.people + chat.asked + chat.knocking + chat.keptOut).mapTo(HashSet()) { it.address }) { notify() } }
            div {
                row(); justifyEnd(); gap(8.px)
                button("Cancel") { id("add-cancel"); onClick { adding = false } }
                button("Add", ButtonVariant.Primary, enabled = picker.chosen.isNotEmpty()) {
                    id("add-yes")
                    onClick {
                        adding = false
                        model.addPeople(chat.id, picker.chosen)
                    }
                }
            }
        }
        val gone = removes
        val line = "They no longer get what is written in ${chat.name}. What they have, they keep."
        if (forGood) {
            confirm(removing, "Remove ${gone?.name.orEmpty()} for good?", "$line Nobody can ask them in again until an admin or a moderator allows it.", "Remove for good", onClose = { removing = false }) {
                if (gone != null) model.keepOut(chat.id, gone)
            }
        } else {
            confirm(removing, "Remove ${gone?.name.orEmpty()}?", line, "Remove", onClose = { removing = false }) {
                if (gone != null) model.removePerson(chat.id, gone)
            }
        }
        val next = appoints
        confirm(appointing, "Make ${next?.name.orEmpty()} an admin?", "They can do everything you can here. You can't take it back later, only they can.", "Make admin", danger = false, onClose = { appointing = false }) {
            if (next != null) model.setAdmin(chat.id, next, true)
        }
    }

    // A group without an admin can never be changed again.
    private fun onlyAdmin(chat: Chat): String {
        val admins = chat.rights?.admins.orEmpty()
        return if (chat.people.isEmpty() || admins != setOf(model.me.address)) "" else " You are its only admin: make somebody else one first, or nobody can change the group any more."
    }

    private fun Div.groupPeople(chat: Chat) {
        val rights = chat.rights ?: GroupRights()
        // They wait for an answer, so they come first.
        if (chat.knocking.isNotEmpty()) {
            section(if (chat.knocking.size == 1) "Wants to join" else "Want to join")
            sheetOfRows {
                for (person in chat.knocking) personRow(model, person, person.address, side = 40f) {
                    px(16.px); gap(10.px); id("knocking-${person.address}")
                    if (person.address in rights.below) tool(AppIcons.Close, "Don't let ${person.name} in", "refuse") { model.removePerson(chat.id, person) }
                    if (rights.add) button("Let in", ButtonVariant.Primary) { id("let-in"); h(44.px); label("Let ${person.name} in"); onClick { model.addPeople(chat.id, listOf(person)) } }
                }
            }
        }
        section("People")
        sheetOfRows {
            if (rights.add) settingRow(AppIcons.Plus, "Add people", "", "add-people", onClick = { picker.begin(); adding = true })
            personRow(model, model.me, "You", side = 40f) { px(16.px); standing(rights, model.me) }
            for (member in chat.people) {
                val isAdmin = member.address in rights.admins
                val isModerator = member.address in rights.moderators
                val below = member.address in rights.below
                val keepsOut = member.address in rights.keepsOut
                personRow(model, member, if (member.address in model.checked) "Checked in person" else member.address, side = 40f) {
                    px(16.px); id("member-${member.address}"); cursorPointer(); role(Role.Button); focusable()
                    hover { bg(theme.palette.text.withAlpha(0.04f)) }
                    active { bg(theme.palette.text.withAlpha(0.08f)) }
                    onClick { model.write(member) }
                    standing(rights, member)
                    val mayAppoint = rights.appoint && (below || !isAdmin)
                    if (mayAppoint || below || keepsOut) {
                        val more = tool(AppIcons.MoreVertical, "More about ${member.name}", "manage-${member.address}", filled = true) { menuOf = member.address }.mr((-10).px)
                        more.menu(menuOf == member.address, onClose = { menuOf = null }, placement = Placement.BelowEnd) {
                            if (mayAppoint && !isAdmin) item(if (isModerator) "No longer a moderator" else "Make moderator") { model.setModerator(chat.id, member, !isModerator) }
                            if (mayAppoint) item(if (isAdmin) "No longer an admin" else "Make admin") {
                                if (isAdmin || rights.above) {
                                    model.setAdmin(chat.id, member, !isAdmin)
                                } else {
                                    appoints = member
                                    appointing = true
                                }
                            }
                            if (below) item("Remove from the group", danger = true) { removes = member; forGood = false; removing = true }
                            if (keepsOut) item("Remove for good", danger = true) { removes = member; forGood = true; removing = true }
                        }
                    }
                }
            }
        }
        if (chat.asked.isNotEmpty()) {
            section("Asked, and not here yet")
            sheetOfRows {
                for (person in chat.asked) personRow(model, person, person.address, side = 40f) {
                    px(16.px); id("asked-${person.address}")
                    if (person.address in rights.below) tool(AppIcons.Close, "Take the invite of ${person.name} back", "take-back") { model.removePerson(chat.id, person) }.mr((-10).px)
                }
            }
        }
        if (chat.keptOut.isEmpty()) return
        section("Removed for good")
        sheetOfRows {
            for (person in chat.keptOut) personRow(model, person, person.address, side = 40f) {
                px(16.px); id("kept-out-${person.address}")
                if (person.address in rights.keepsOut) button("Allow back") { id("let-in"); label("Allow ${person.name} back"); onClick { model.letIn(chat.id, person) } }
            }
        }
    }

    // Whether anybody comes in who has the group's link, for who may decide that; the link for everybody.
    private fun ParentElement.joining(chat: Chat) {
        val link = chat.link
        val decides = chat.rights?.opens == true
        if (!decides && link == null) return
        val line = if (link == null) "Only who is asked can join" else if (chat.asksFirst) "Anybody with the link can ask to join" else "Anybody with the link can join"
        settingRow(ChatIcons.Link, "Join by link", line, "open", onClick = if (decides) ({ model.setOpen(chat.id, link == null) }) else null) {
            if (decides) switch(link != null, style = { id("switch"); label("Join by link") }) { model.setOpen(chat.id, it) }
        }
        if (link != null && decides) {
            val first = chat.asksFirst
            settingRow(ChatIcons.People, "Ask first", if (first) "Somebody here lets each one in" else "Whoever has the link is in at once", "ask-first", onClick = { model.setOpen(chat.id, open = true, asksFirst = !first) }) {
                switch(first, style = { id("switch"); label("Ask first") }) { model.setOpen(chat.id, open = true, asksFirst = it) }
            }
        }
        if (link != null) settingRow(AppIcons.Copy, "Copy the link", "", "copy-link").apply {
            role(Role.Button); cursorPointer(); focusable()
            hover { bg(theme.palette.text.withAlpha(0.04f)) }
            active { bg(theme.palette.text.withAlpha(0.08f)) }
            onClick {
                it.window.clipboardText = link
                model.say(if (chat.asksFirst) "Link copied. Anybody who has it can ask to join." else "Link copied. Anybody who has it can join.")
            }
        }
    }

    // What somebody is in a group besides a member of it.
    private fun Div.standing(rights: GroupRights, person: Person) {
        val word = if (person.address in rights.admins) "Admin" else if (person.address in rights.moderators) "Moderator" else return
        text(word) { size(13.px); flexNone(); color(theme.palette.textMuted) }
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
