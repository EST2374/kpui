package dev.kpui.examples.apps.chat

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.asButton
import dev.kpui.examples.apps.CARD_EDGE
import dev.kpui.examples.apps.CARD_GAP
import dev.kpui.examples.apps.FeedbackButton
import dev.kpui.examples.apps.awayWhileTyping
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.searchPill
import dev.kpui.examples.apps.titleHeight

/** The search field's row under the list's title: the 44 px field and 8 px under it. */
private const val SEARCH_ROW = 52f

/**
 * A messenger: the chats with search and unread counts, the people to write to, the user's
 * own page, and a conversation with bubbles, answers, reactions, pictures, voice messages and
 * polls. What a phone shows one after the other, a wide window shows side by side: the list
 * with its tabs at the left, the conversation or a page at the right.
 *
 * The look is described in docs/MESSENGER-ROADMAP.md ("The look"); the conversation is in
 * ChatConversation.kt, the pages in ChatPages.kt and the first start in ChatStart.kt.
 */
class ChatView(
    val model: ChatModel = ChatModel(),
    /** The app's look, which it brings into whatever window shows it. */
    val themes: Themes = chatThemes(),
) : View() {
    // Wishes and bugs, as an issue of the project (Feedback.kt).
    private val feedback = FeedbackButton("Chat")

    private val conversation = ConversationView(model)
    private val people = PeopleView(model)
    private val you = YouView(model)
    private val pages = PageView(model)
    private val start = StartView(model)

    init {
        model.follow()
    }

    private var menuOpen by state(false)

    // What is asked before an invitation is declined.
    private var asking by state<Confirmation?>(null)

    // For the server that wants to know that it is the user.
    private var password by state("")

    /** A phone's layout; asked in `render`, so the view renders again when the window crosses a breakpoint. */
    private val compact: Boolean get() = windowSizeClass() == SizeClass.Compact

    override fun render(): Element = surface(themes) {
        // Asking the system for the session takes a moment at the start, too short for a sign.
        if (!model.ready) return@surface
        if (!model.signedIn || model.keepingKey || model.unlocking) {
            col(); child(start)
            compareDialog(model)
            return@surface
        }
        // A wide window always has a conversation open beside the list.
        val open = if (compact) model.selected else model.shown
        val page = model.page
        row(); relative()
        when {
            // Back leaves a page, then the conversation, then the other tabs, and only then the app.
            page != null -> onBack { model.closePage() }
            compact && open != null -> onBack { model.closeChat() }
            model.tab != ChatTab.Chats -> onBack { model.show(ChatTab.Chats) }
            else -> Unit
        }
        if (!compact || (page == null && open == null)) {
            div {
                id("main"); col(); flexNone()
                if (compact) flex1() else { w(Fraction(0.34f)); minW(300.px); maxW(380.px); borderR(1.px); borderColor(theme.palette.text.withAlpha(0.10f)) }
                when (model.tab) {
                    ChatTab.Chats -> chatsPage(if (compact || (page != null && page != ChatPage.Info)) null else open?.id)
                    ChatTab.People -> div { id("people"); col(); flex1(); minH(0.px); child(people) }
                    ChatTab.You -> div { id("you"); col(); flex1(); minH(0.px); child(you) }
                }
                tabs()
            }
        }
        if (page != null) {
            div { id("page-$page"); col(); flex1(); minW(0.px); if (compact) comesIn(); child(pages) }
        } else if (open != null) {
            div { id("open-${open.id}"); col(); flex1(); minW(0.px); if (compact) comesIn(); child(conversation) }
        } else if (!compact) {
            div { flex1() }
        }
        // Whoever asks to compare does so whatever is open.
        compareDialog(model)
        proofDialog(model, password) { password = it }
        confirmDialog(asking, onClose = { asking = null }) { w(340.px) }
        model.said?.let { said ->
            // Above the tabs and the composer, which keep clear of what floats.
            snackbar(said, style = {
                if (!compact) { left(24.px); right(24.px); bottom(24.px); mxAuto(); maxW(420.px) }
            })
        }
    }

    // -----------------------------------------------------------------------------------------
    // The chats
    // -----------------------------------------------------------------------------------------

    private fun Div.tabs() {
        navigationBar(style = { px(12.px) }) {
            for (tab in ChatTab.entries) {
                navigationItem(tab.label, iconOf(tab), selected = tab == model.tab) { model.show(tab) }
            }
        }
    }

    private fun iconOf(tab: ChatTab): String = when (tab) {
        ChatTab.Chats -> AppIcons.Chat
        ChatTab.People -> ChatIcons.People
        ChatTab.You -> AppIcons.Contacts
    }

    private fun Div.chatsPage(selected: String?) {
        val forwarding = model.asksForChat
        if (forwarding) onBack { model.cancelForwarding() }
        // The title and the search stay at the top; the filters and the chats run on under them and
        // the status bar (docs/LOOK.md, "The top is the page's").
        underTop(height = (titleHeight() + SEARCH_ROW).px, bar = {
            chatsBar()
            div {
                px(12.px); pb(8.px); flexNone()
                searchPill(model.search, "Search chats and messages", "search-chats") { model.search = it }
            }
        }) { room -> chatsList(selected, forwarding, room) }
    }

    private fun Div.chatsBar() {
        topBar("Chats", style = { awayWhileTyping() }) {
            child(feedback)
            tool(AppIcons.Edit, "New chat", "new-chat") { model.show(ChatTab.People) }
            val more = tool(AppIcons.MoreVertical, "More", "list-menu", filled = true) { menuOpen = !menuOpen }
            more.menu(menuOpen, onClose = { menuOpen = false }, placement = Placement.BelowEnd) {
                item("Mark all as read", enabled = model.chats.any { it.unread > 0 }) { model.markAllRead() }
                if (model.bringsChats) item("Bring old chats along") { model.open(ChatPage.Import) }
            }
        }
    }

    private fun Div.chatsList(selected: String?, forwarding: Boolean, room: Px) = div {
        id("chats"); col(); flex1(); minH(0.px); overflowYScroll(); fadeFoot(); pt(room); pb(8.px); scrollPadding(top = room)
        if (forwarding) {
            div {
                id("forwarding")
                row(); itemsCenter(); gap(12.px); mx(CARD_EDGE.px); mb(CARD_GAP.px); pl(18.px); pr(6.px); py(8.px); flexNone(); drop(18f)
                bg(ChatColors.of(theme).mine)
                div {
                    col(); flex1(); minW(0.px); gap(2.px)
                    text(if (model.forwarding != null) "Forward to…" else "Send to…") { size(15.px); weight(FontWeight.Medium) }
                    text(model.goesOn) { size(13.px); color(ChatColors.of(theme).mineMeta); ellipsis() }
                }
                button("Cancel", ButtonVariant.Ghost) { id("cancel-forwarding"); onClick { model.cancelForwarding() } }
            }
        } else {
            div {
                row(); gap(8.px); px(12.px); pb(8.px); flexNone()
                for (filter in ChatFilter.entries) {
                    chip(filter.label, selected = filter == model.filter) { id("filter-${filter.name}"); onClick { model.filter = filter } }
                }
            }
        }
        run {
            if (model.offline && model.chatsKnown) {
                div {
                    id("offline"); row(); justifyCenter(); px(20.px); pb(8.px); flexNone()
                    text("Your server can't be reached. What you write is sent once it can.") { size(13.px); color(theme.palette.textMuted); textCenter() }
                }
            }
            if (model.locked != null && !forwarding && model.search.isBlank()) locked()
            if (model.asksForAlerts && !forwarding && model.search.isBlank()) alerts()
            // Somebody who wants to write stands first, and only where the user looks for chats.
            if (!forwarding && model.search.isBlank() && model.filter == ChatFilter.All) {
                for (invite in model.invites) invite(invite)
                for (request in model.requests) request(request)
            }
            val chats = model.visibleChats
            if (chats.isEmpty()) {
                div {
                    p(24.px); row(); justifyCenter(); flexNone()
                    val query = model.search.trim()
                    val none = if (model.chatsKnown) "No chats here." else model.waitsFor ?: if (model.offline) "Your chats come once your server can be reached." else "Getting your chats…"
                    text(if (query.isNotEmpty()) "No chats match “$query”." else none) { size(14.px); color(theme.palette.textMuted); textCenter() }
                }
            }
            for (chat in chats) chatRow(chat, chat.id == selected)
        }
    }

    /** This device can't open the messages, and the user has put off letting it. */
    private fun ParentElement.locked() = div {
        id("locked")
        row(); itemsCenter(); gap(14.px); mx(CARD_EDGE.px); mb(CARD_GAP.px); pl(18.px); pr(10.px); py(10.px); flexNone(); drop(18f); bg(theme.palette.surface)
        icon(AppIcons.Lock) { size(20.px); stroke(1.8f); flexNone(); color(theme.palette.accent) }
        text("Your messages can't be read on this device yet") { size(15.px); lineHeight(1.35f); flex1(); minW(0.px) }
        button("Unlock", ButtonVariant.Primary) { id("unlock"); px(14.px); flexNone(); onClick { model.showUnlocking() } }
    }

    /** The user has never said whether, and how, messages should reach them while the app is closed. */
    private fun ParentElement.alerts() = div {
        id("ask-alerts")
        row(); itemsCenter(); gap(14.px); mx(CARD_EDGE.px); mb(CARD_GAP.px); pl(18.px); pr(10.px); py(10.px); flexNone(); drop(18f); bg(theme.palette.surface)
        icon(ChatIcons.Bell) { size(20.px); stroke(1.8f); flexNone(); color(theme.palette.accent) }
        text(WAITING) { size(15.px); lineHeight(1.35f); flex1(); minW(0.px) }
        button("Change") { id("change-alerts"); px(14.px); flexNone(); onClick { model.open(ChatPage.Alerts) } }
    }

    private fun ParentElement.invite(invite: Invite) = div {
        val person = invite.from
        val title = invite.group ?: person.name
        id("invite-${invite.id}")
        row(); itemsCenter(); gap(10.px); mx(CARD_EDGE.px); mb(CARD_GAP.px); pl(12.px); pr(10.px); py(10.px); flexNone(); drop(18f); bg(theme.palette.surface)
        face(model, title, person.hue, invite.picture, 40f)
        div {
            col(); flex1(); minW(0.px); gap(1.px)
            text(title) { size(15.px); weight(FontWeight.Medium); ellipsis() }
            text(if (invite.group == null) "wants to write to you" else "${person.firstName} asks you to join") { size(13.px); color(theme.palette.textMuted); ellipsis() }
        }
        tool(AppIcons.Close, "Decline $title", "decline") {
            // It is gone with that: only who sent it can send another.
            val group = invite.group
            asking = Confirmation(
                if (group == null) "Decline ${person.name}?" else "Decline to join $group?",
                if (group == null) "${person.firstName} can only write to you after another invitation." else "You can only come in after another invitation.",
                "Decline",
            ) { model.decline(invite) }
        }
        button("Accept", ButtonVariant.Primary) { id("accept"); px(14.px); onClick { model.accept(invite) } }
    }

    /** A group that has not said yet whether the user may come in. */
    private fun ParentElement.request(request: JoinRequest) = div {
        val title = request.group ?: "A group"
        id("request-${request.id}")
        row(); itemsCenter(); gap(10.px); mx(CARD_EDGE.px); mb(CARD_GAP.px); pl(12.px); pr(10.px); py(10.px); flexNone(); drop(18f); bg(theme.palette.surface)
        face(model, title, request.hue, request.picture, 40f)
        div {
            col(); flex1(); minW(0.px); gap(1.px)
            text(title) { size(15.px); weight(FontWeight.Medium); ellipsis() }
            text("You asked to join") { size(13.px); color(theme.palette.textMuted); ellipsis() }
        }
        tool(AppIcons.Close, "Take back that you asked to join $title", "take-back") { model.takeBack(request) }
    }

    private fun ParentElement.chatRow(chat: Chat, selected: Boolean) = div {
        val palette = theme.palette
        id("chat-${chat.id}")
        row(); itemsCenter(); gap(14.px); h(ROW_HEIGHT.px); mx(8.px); px(12.px); flexNone(); drop(18f)
        cursorPointer()
        if (selected) bg(palette.surface) else hover { bg(palette.text.withAlpha(0.04f)) }
        asButton(); active { bg(palette.text.withAlpha(0.07f)) }
        onClick { if (model.asksForChat) model.forwardTo(chat.id) else model.select(chat.id) }
        val unread = chat.unread > 0
        face(model, chat, 48f)
        div {
            col(); flex1(); minW(0.px); gap(3.px)
            div {
                row(); itemsCenter(); gap(6.px)
                text(chat.name) { size(16.px); weight(FontWeight.Medium); ellipsis() }
                if (chat.muted) icon(ChatIcons.BellOff) { size(15.px); stroke(1.8f); flexNone(); color(palette.textMuted) }
                spacer()
                (chat.last?.at ?: chat.notes.lastOrNull()?.at)?.let { at ->
                    text(model.dates.listTime(at)) { size(12.px); flexNone(); color(if (unread && !chat.muted) palette.accent else palette.textMuted) }
                }
            }
            div {
                row(); itemsCenter(); gap(6.px); h(20.px)
                preview(chat, unread)
                if (unread) {
                    div {
                        row(); center(); h(20.px); minW(20.px); px(6.px); roundedFull(); flexNone()
                        bg(if (chat.muted) palette.textMuted else palette.accent)
                        text("${chat.unread}") { size(11.px); weight(FontWeight.SemiBold); color(if (chat.muted) palette.window else palette.onAccent) }
                    }
                }
            }
        }
    }

    /** The second line of a chat's row: what is being typed there or here, or the last message. */
    private fun Div.preview(chat: Chat, unread: Boolean) {
        val palette = theme.palette
        val last = chat.last
        val draft = model.draft(chat.id)
        when {
            chat.typing -> text("typing…") { flex1(); size(14.px); color(palette.accent) }
            // Not of the open chat: its draft stands in the composer.
            draft.isNotBlank() && chat.id != model.selectedId -> text {
                flex1(); size(14.px); color(palette.textMuted); ellipsis()
                span("Draft: ") { textColor(palette.accent) }
                append(draft.replace('\n', ' '))
            }
            last != null -> {
                if (last.mine && !last.deleted) ticks(last, palette.textMuted)
                val carries = when {
                    last.voice != null -> AppIcons.Mic
                    last.picture != null || last.file?.kind == ChatFile.Kind.Picture -> AppIcons.Photo
                    last.file != null -> ChatIcons.File
                    else -> null
                }
                if (carries != null) icon(carries) { size(15.px); stroke(1.8f); flexNone(); color(palette.textMuted) }
                val from = if (chat.group && !last.mine) last.sender?.firstName?.let { "$it: " }.orEmpty() else ""
                text(from + last.summary) { flex1(); size(14.px); ellipsis(); color(if (unread && !chat.muted) palette.text else palette.textMuted) }
            }
            else -> text(chat.notes.lastOrNull()?.text ?: if (chat.older) "Getting messages…" else "Nothing written yet") { flex1(); size(14.px); color(palette.textMuted); ellipsis() }
        }
    }

    private companion object {
        const val ROW_HEIGHT = 72
    }
}

/** A clock while it is on its way, one tick when sent, two once read, in green, and a red mark if it did not get through. */
internal fun ParentElement.ticks(message: Message, sent: Color, read: Color = theme.palette.accent) {
    val sign = when (message.state) {
        MessageState.Sending -> AppIcons.Clock
        MessageState.Sent -> AppIcons.Check
        MessageState.Read -> AppIcons.DoubleCheck
        MessageState.Failed -> ChatIcons.NotSent
    }
    icon(sign) {
        size(if (message.state == MessageState.Sending) 13.px else 16.px); stroke(1.8f); flexNone()
        color(if (message.read) read else if (message.state == MessageState.Failed) theme.palette.danger else sent)
    }
}
