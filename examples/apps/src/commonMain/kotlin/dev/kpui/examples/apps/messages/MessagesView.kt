package dev.kpui.examples.apps.messages

import dev.kpui.*
import dev.kpui.examples.apps.AppThemes
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.emptyPage
import dev.kpui.examples.apps.FeedbackButton
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.accessGate
import dev.kpui.examples.apps.avatar
import dev.kpui.examples.apps.awayWhileTyping
import dev.kpui.examples.apps.heldSideways
import dev.kpui.examples.apps.pageColumn
import dev.kpui.examples.apps.pageWidth

/** The accent of the messages app: a calm blue, as in the phone's own messages apps. */
private val messagesAccent = rgb(0x3367D6)

/** The messages app's light and dark theme, starting in [mode]. */
fun messagesThemes(mode: ThemeMode = ThemeMode.System): Themes = AppThemes(
    light = Theme.light().withAccent(messagesAccent),
    dark = Theme.dark().withAccent(rgb(0x8AB4F8), onAccent = rgb(0x0B1E3F)),
    mode = mode,
)

/** From this many characters left in the last part on, the composer shows the count. */
private const val COUNTER_FROM = 20

/** How long a code's chip says "Copied" after a tap. */
private const val COPIED_MILLIS = 1600L

/** From this width on, the list and a conversation are side by side: a tablet, upright too. */
private const val SIDE_BY_SIDE = 720f

/** How wide the list beside a conversation gets. */
private const val LIST_WIDTH = 400f

/** How wide a link's preview is, on a screen with room for it. */
private const val PREVIEW_WIDTH = 270f

/** A page with a picture and lines on it: the preview of a link. */
private const val PREVIEW_ICON = "M5 4h14a1.5 1.5 0 0 1 1.5 1.5v13A1.5 1.5 0 0 1 19 20H5a1.5 1.5 0 0 1-1.5-1.5v-13A1.5 1.5 0 0 1 5 4zM3.5 12h17M7.5 16h9M7 8h.01"

/** Messages of one sender this close together form a run: one time under the last of them. */
private const val RUN_MILLIS = 2 * 60_000L

/**
 * The messages app's screen: the conversations, and one of them open. Until it may read the
 * messages it explains why it needs them.
 */
class MessagesView(val model: MessagesModel, val themes: Themes = messagesThemes()) : View() {
    // Wishes and bugs, as an issue of the project (Feedback.kt).
    private val feedback = FeedbackButton("Messages")

    // The conversation's menu in its header.
    private var menuOpen by state(false)

    // The list's menu in its header (S7).
    private var listMenuOpen by state(false)

    // The composer's list of SIMs (S6).
    private var simMenuOpen by state(false)

    // The open conversation's list, which a search moves to the message it found (S6), and
    // the message it moved to last, so that it moves there once.
    private val messagesHandle = ListHandle()
    private var jumpedTo: String? = null

    // The message whose code was copied last, whose chip says so for a moment (S1).
    private var copiedCode by state<String?>(null)

    // The question before something is lost, or before a sender no longer reaches the user.
    private var asking by state<Confirmation?>(null)

    // Leaves the conversation; one with a voice message that was not sent asks first.
    private fun leaveConversation(leave: () -> Unit) {
        if (!model.holdsVoiceMessage) leave()
        else askVoiceMessage("It is not sent yet.", leave)
    }

    // The list is beside an open conversation on a tablet: what is chosen there may leave it,
    // for the conversation [next] or for none.
    private fun leaveFromList(next: Long? = null, leave: () -> Unit) {
        val open = model.nav.stack.lastOrNull { it is MessagesScreen.Thread } as? MessagesScreen.Thread
        if (open == null || open.id == next) leave() else leaveConversation(leave)
    }

    // A page over the conversation keeps what is attached there, only a running recording ends.
    private fun pageFromList(show: () -> Unit) {
        if (model.recording) leaveFromList(leave = show) else show()
    }

    private fun askVoiceMessage(detail: String, run: () -> Unit) {
        asking = Confirmation("Delete the voice message?", detail, "Delete", cancel = "Keep it", run = run)
    }

    private fun askBlock(conversation: Conversation) {
        asking = Confirmation(
            "Block ${conversation.title}?", "Calls and messages from this number no longer reach you, in any app. You can undo it under \"Blocked numbers\".", "Block",
        ) { model.block(conversation) }
    }

    private fun askSpam(conversation: Conversation) {
        val blocks = model.canBlock && !conversation.group && !model.isBlocked(conversation)
        asking = Confirmation(
            "Report this as spam?",
            "The conversation moves to the spam folder and no longer notifies." + if (blocks) " Its number is blocked too: calls from it no longer reach you." else "",
            "Report",
        ) { model.reportSpam(conversation) }
    }

    override fun render(): Element = surface(themes) {
        val beside = sideBySide()
        bg(theme.palette.window)
        if (beside) {
            row()
            listBeside()
        } else {
            col(); pageColumn()
        }
        navHost(
            model.nav, style = { minW(0.px) },
            back = { if (model.nav.top is MessagesScreen.Thread) leaveConversation { model.nav.pop() } else model.nav.pop(); true },
        ) { screen ->
            when (screen) {
                in MessagesScreen.Lists if beside -> nothingOpen()
                MessagesScreen.Conversations -> conversationsScreen()
                is MessagesScreen.Thread -> model.conversationOf(screen.id)?.let { conversationScreen(it) }
                MessagesScreen.BecomeDefault -> becomeDefaultScreen()
                MessagesScreen.Backup -> backupScreen()
                MessagesScreen.Blocked -> blockedScreen()
                MessagesScreen.Spam -> spamScreen()
                MessagesScreen.Archived -> archivedScreen()
                MessagesScreen.Chats -> chatsScreen()
            }
        }
        chosenSheet()
        confirmDialog(asking, onClose = { asking = null })
    }

    // A tablet has room for the list and a conversation. Without the messages there is no list
    // yet, and a phone held sideways is too low for two of everything.
    private fun sideBySide(): Boolean = model.access.allowed && pageWidth() >= SIDE_BY_SIDE && !heldSideways()

    /** The list on the left of a tablet: the conversations, or the archived ones or the spam while they are open. */
    private fun Div.listBeside() {
        div {
            id("list-beside"); col(); flexNone(); w((pageWidth() * 0.4f).coerceAtMost(LIST_WIDTH).px)
            borderR(1.px); borderColor(theme.palette.border)
            when (model.nav.stack.last { it in MessagesScreen.Lists }) {
                MessagesScreen.Archived -> archivedScreen()
                MessagesScreen.Spam -> spamScreen()
                else -> conversationsScreen()
            }
        }
    }

    /** The place of the conversation on a tablet, until one is chosen. */
    private fun Div.nothingOpen() {
        id("nothing-open"); center(); gap(12.px); px(32.px)
        icon(AppIcons.Chat) { size(40.px); stroke(); color(theme.palette.textMuted) }
        text("Choose a conversation.") { color(theme.palette.textMuted) }
    }

    // -----------------------------------------------------------------------------------------
    // The conversations
    // -----------------------------------------------------------------------------------------

    private fun Div.conversationsScreen() {
        topBar("Messages", style = { awayWhileTyping() }) {
            child(feedback)
            if (model.access.allowed) {
                val more = div {
                    id("list-menu"); w(44.px); h(44.px); row(); center(); roundedFull(); cursorPointer(); flexNone()
                    label("More")
                    active { bg(theme.palette.surfacePressed) }
                    onClick { listMenuOpen = !listMenuOpen }
                    icon(AppIcons.MoreVertical) { size(22.px) }
                }
                more.menu(listMenuOpen, onClose = { listMenuOpen = false }, placement = Placement.BelowEnd) {
                    if (model.canBackUp) item("Back up and restore") { pageFromList { model.showBackup() } }
                    if (model.canBlock) item("Blocked numbers") { pageFromList { model.showBlocked() } }
                    val archivedCount = model.archivedConversations.size
                    item(if (archivedCount == 0) "Archived" else "Archived ($archivedCount)") { leaveFromList { model.showArchived() } }
                    item(if (model.spam.isEmpty()) "Spam" else "Spam (${model.spam.size})") { leaveFromList { model.showSpam() } }
                    if (model.canShowChats) item("Chat messages (RCS)") { pageFromList { model.showChats() } }
                }
            }
        }
        accessGate(
            model.access,
            title = "Your messages",
            why = "The app shows your SMS and MMS conversations, with the names from your contacts. " +
                "Nothing leaves the phone but what you send and the links you open.",
            icon = AppIcons.Chat,
        ) {
            val forwarding = model.forwarding
            if (forwarding != null) {
                div {
                    id("forwarding")
                    row(); itemsCenter(); gap(12.px); mx(16.px); mb(8.px); pl(16.px); pr(6.px); py(6.px); drop(14f)
                    bg(theme.palette.accent.withAlpha(0.12f))
                    div {
                        col(); flex1(); minW(0.px); gap(2.px)
                        text("Forward to…") { size(13.px); weight(FontWeight.SemiBold) }
                        text(forwarding) { size(13.px); color(theme.palette.textMuted); ellipsis() }
                    }
                    button("Cancel", ButtonVariant.Ghost) { id("cancel-forwarding"); onClick { model.cancelForwarding() } }
                }
            }
            // Beside the phone's own app (S8) nothing is missing: that app receives, kpui shows.
            if (model.role.held == false && model.mode != MessagesMode.Beside) {
                div {
                    id("not-default")
                    row(); itemsCenter(); gap(12.px); mx(16.px); mb(8.px); pl(16.px); pr(6.px); py(6.px); drop(14f); bg(theme.palette.surface)
                    text("New messages go to another app.") { flex1(); size(13.px); color(theme.palette.textMuted) }
                    button("Change", ButtonVariant.Ghost) { id("become-default-banner"); onClick { model.showBecomeDefault() } }
                }
            }
            conversationList()
        }
    }

    private fun Div.conversationList() {
        div {
            row(); px(16.px); pb(8.px); flexNone()
            textField(model.query, placeholder = "Search messages", style = {
                includeComposition(); id("message-search"); flex1(); h(40.px); rounded(20.px); px(16.px)
            }) { model.search(it) }
        }
        if (model.query.isNotBlank()) {
            hitList()
            return
        }
        val conversations = model.listed
        if (model.loaded && conversations.isEmpty()) {
            div {
                emptyPage("No messages yet.", "What you write and get is listed here, one row for each person.")
            }
            return
        }
        list(count = conversations.size, key = { conversations[it].id }, estimatedHeight = 76.px,
            block = { id("conversations"); flex1() }) { index ->
            conversationRow(conversations[index])
        }
    }

    /** What a search found (S6): a row per message, with its conversation and the words around the match. */
    private fun Div.hitList() {
        val hits = model.hits
        if (hits.isEmpty()) {
            div {
                id("no-hits"); col(); flex1(); center()
                text(if (model.searched) "No message holds “${model.query.trim()}”." else "Searching…") { color(theme.palette.textMuted) }
            }
            return
        }
        list(count = hits.size, key = { hits[it].messageId }, estimatedHeight = 76.px, block = { id("hits"); flex1() }) { index ->
            hitRow(hits[index])
        }
    }

    private fun Div.hitRow(hit: MessageHit) {
        val palette = theme.palette
        val conversation = model.conversationOf(hit.conversation)
        id("hit-${hit.messageId}")
        row(); itemsCenter(); gap(14.px); h(76.px); px(16.px); cursorPointer()
        active { bg(palette.surfacePressed) }
        // The same message again: the list moves back to it.
        onClick { leaveFromList(hit.conversation) { jumpedTo = null; model.openHit(hit) } }
        if (conversation != null) portrait(conversation, 48.px)
        div {
            col(); flex1(); minW(0.px); gap(3.px)
            text(conversation?.title ?: "Conversation") { size(16.px); ellipsis() }
            text((if (hit.outgoing) "You: " else "") + excerpt(hit.text, model.query.trim())) {
                size(14.px); ellipsis(); color(palette.textMuted)
            }
        }
        text(model.timeOf(hit.at)) { size(12.px); flexNone(); color(palette.textMuted) }
    }

    private fun Div.conversationRow(conversation: Conversation) {
        val palette = theme.palette
        val unread = conversation.unread > 0
        id("conversation-${conversation.id}")
        row(); itemsCenter(); gap(14.px); h(76.px); px(16.px); cursorPointer()
        // Beside its messages, the open conversation's row says that it is the one.
        if (sideBySide() && model.open?.id == conversation.id) bg(palette.accent.withAlpha(0.12f))
        active { bg(palette.surfacePressed) }
        onClick { leaveFromList(conversation.id) { model.openConversation(conversation) } }
        portrait(conversation, 48.px)
        div {
            col(); flex1(); minW(0.px); gap(3.px)
            text(conversation.title) {
                size(16.px); ellipsis()
                if (unread) weight(FontWeight.SemiBold)
            }
            if (conversation.draft.isNotEmpty()) {
                div {
                    row(); minW(0.px)
                    text("Draft: ") { size(14.px); flexNone(); color(palette.danger) }
                    text(conversation.draft.replace('\n', ' ')) { size(14.px); ellipsis(); color(palette.textMuted) }
                }
            } else {
                text(conversation.snippet.ifEmpty { "Chat message" }) {
                    size(14.px); ellipsis()
                    if (unread) color(palette.text) else color(palette.textMuted)
                }
            }
        }
        div {
            col(); itemsEnd(); gap(6.px); flexNone()
            if (model.isBlocked(conversation)) text("Blocked") { size(11.px); weight(FontWeight.SemiBold); color(palette.danger) }
            // A conversation that only the notifications know (S8).
            if (conversation.chat != null) text("Chat") { size(11.px); weight(FontWeight.SemiBold); color(palette.textMuted) }
            text(model.timeOf(conversation.at)) {
                size(12.px)
                if (unread) color(palette.accent) else color(palette.textMuted)
            }
            if (unread) {
                div {
                    h(20.px); minW(20.px); px(6.px); roundedFull(); row(); center(); bg(palette.accent)
                    text(conversation.unread.toString()) { size(11.px); weight(FontWeight.SemiBold); color(palette.onAccent) }
                }
            }
        }
    }

    private fun ParentElement.portrait(conversation: Conversation, diameter: Px) {
        val photo = conversation.photo
        when {
            photo != null -> img(photo) { size(diameter); roundedFull(); flexNone() }
            conversation.named -> avatar(conversation.title, conversation.people.first().hue, diameter)
            // A number or a sender's name without a contact: a silhouette, as the phone's apps show.
            else -> div {
                size(diameter); roundedFull(); flexNone(); row(); center(); bg(theme.palette.surfacePressed)
                icon(AppIcons.Contacts) { size(diameter * 0.5f); stroke(2f); color(theme.palette.textMuted) }
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // One conversation
    // -----------------------------------------------------------------------------------------

    private fun Div.conversationScreen(conversation: Conversation) {
        val palette = theme.palette
        val number = conversation.people.first().takeIf { !conversation.group && it.name != null }?.formatted
        topBar(
            conversation.title, onBack = if (sideBySide()) null else ({ leaveConversation { model.close() } }), subtitle = number,
            leading = { portrait(conversation, 36.px) },
            style = { borderB(1.px); borderColor(palette.border); awayWhileTyping() },
        ) {
            val blockable = model.canBlock && !conversation.group
            val more = div {
                id("conversation-menu"); w(44.px); h(44.px); row(); center(); roundedFull(); cursorPointer(); flexNone()
                label("More")
                active { bg(palette.surfacePressed) }
                onClick { menuOpen = !menuOpen }
                icon(AppIcons.MoreVertical) { size(22.px) }
            }
            // The menu hangs from its button, so it opens below it.
            more.menu(menuOpen, onClose = { menuOpen = false }, placement = Placement.BelowEnd) {
                if (model.hasNotificationSettings) item("Notifications") { model.openNotificationSettings(conversation) }
                if (blockable) {
                    if (model.isBlocked(conversation)) item("Unblock number") { model.unblock(conversation.people.first().number) }
                    else item("Block number") { askBlock(conversation) }
                }
                // Archiving is kpui's own mark: the phone's messages stay as they are (S1).
                if (model.isArchived(conversation)) item("Unarchive") { model.unarchive(conversation) }
                else item("Archive") { model.archive(conversation) }
                if (model.isSpam(conversation)) item("Not spam") { model.notSpam(conversation) }
                else item("Report spam") { askSpam(conversation) }
            }
        }
        val messages = model.messages
        // A header before the first message of each day, and the time under the last of a run.
        val rows = ArrayList<Any>(messages.size + 16)
        var day: Long? = null
        for (message in messages) {
            val d = model.dates.day(message.at)
            if (d != day) {
                rows += d
                day = d
            }
            rows += message
        }
        // A search led here: the list moves to the message it found, once it is loaded.
        val target = model.marked
        if (target == null) {
            jumpedTo = null
        } else if (target != jumpedTo) {
            val at = rows.indexOfFirst { it is Message && it.id == target }
            if (at >= 0) {
                jumpedTo = target
                messagesHandle.scrollToItem(maxOf(0, at - 1))
            }
        }
        // A short conversation sits at the bottom, above the composer, as in Google's Messages.
        list(count = rows.size, key = { rows[it].let { row -> if (row is Message) row.id else "day-$row" } },
            estimatedHeight = 56.px, handle = messagesHandle,
            block = { id("messages"); flex1(); py(8.px); fillFromBottom(); stickToBottom() }) { index ->
            messageRow(rows, index, conversation)
        }
        // The list says something came later, but it is not here: an RCS chat.
        val last = messages.lastOrNull()
        if (last != null && conversation.at > last.at + 60_000L) {
            div {
                id("rcs-note"); row(); itemsCenter(); gap(10.px); mx(16.px); mb(8.px); p(12.px); drop(14f); bg(palette.surface); flexNone()
                icon(AppIcons.Chat) { size(18.px); stroke(2f); color(palette.textMuted); flexNone() }
                val beside = model.mode == MessagesMode.Beside
                text(
                    if (beside) "Later chat messages here did not reach kpui: it sees those that ${model.systemApp} notifies of."
                    else "Later messages here were chat messages (RCS). Only the phone's own messages app can show them.",
                ) {
                    flex1(); size(13.px); color(palette.textMuted)
                }
                // Not as the default app, which has chat turned off, nor where it is on already.
                if (model.canShowChats && model.mode == MessagesMode.Reading) {
                    button("Show chats", ButtonVariant.Ghost) { id("rcs-more"); onClick { model.showChats() } }
                }
            }
        }
        if (model.isSpam(conversation)) {
            div {
                id("spam-banner")
                row(); itemsCenter(); gap(12.px); mx(16.px); mb(8.px); pl(16.px); pr(6.px); py(6.px); drop(14f); flexNone()
                bg(palette.danger.withAlpha(0.10f))
                text("You reported this conversation as spam. It stays out of the list, and its messages arrive silently.") { flex1(); size(13.px) }
                button("Not spam", ButtonVariant.Ghost) { id("not-spam"); onClick { model.notSpam(conversation) } }
            }
        } else if (model.isBlocked(conversation)) {
            div {
                id("blocked-banner")
                row(); itemsCenter(); gap(12.px); mx(16.px); mb(8.px); pl(16.px); pr(6.px); py(6.px); drop(14f); flexNone()
                bg(palette.danger.withAlpha(0.10f))
                text("You blocked this number. Its messages and calls no longer reach you.") { flex1(); size(13.px) }
                button("Unblock", ButtonVariant.Ghost) { id("unblock"); onClick { model.unblock(conversation.people.first().number) } }
            }
        }
        if (model.canWrite(conversation)) composer(conversation) else replyBar(conversation)
    }

    /**
     * Where the user writes (S3): a field that grows to a few lines, the send button, and above
     * it, once the text nears the end of an SMS, how much fits and in how many parts it goes.
     * While a voice message records (S4), the field makes way for the bar that shows it; an
     * attachment that does not fit in an MMS is named in a line above it.
     */
    private fun Div.composer(conversation: Conversation) {
        val palette = theme.palette
        val draft = model.draft
        val length = SmsLength.of(draft)
        val mms = model.sendsMms(conversation)
        val chat = model.repliesAsChat(conversation)
        val attaches = model.canAttach(conversation)
        val empty = !model.canSend
        val attachments = model.attachments
        if (attachments.isNotEmpty()) {
            div {
                id("attachments")
                row(); gap(8.px); px(12.px); pt(8.px); flexNone(); overflowXScroll(); borderT(1.px); borderColor(palette.border)
                for ((i, attachment) in attachments.withIndex()) attachmentChip(i, attachment)
            }
        }
        val notice = model.notice
        if (notice != null) {
            div {
                row(); itemsCenter(); gap(8.px); pl(16.px); pr(4.px); pt(6.px); flexNone()
                if (attachments.isEmpty()) { borderT(1.px); borderColor(palette.border) }
                text(notice) { size(13.px); color(palette.danger); flex1() }
                div {
                    id("dismiss-notice")
                    role(Role.Button); label("Dismiss")
                    size(32.px); roundedFull(); row(); center(); flexNone(); cursorPointer()
                    active { bg(palette.surfacePressed) }
                    onClick { model.dismissNotice() }
                    icon(AppIcons.Close) { size(16.px); stroke(2f); color(palette.textMuted) }
                }
            }
        }
        if (model.recording) {
            div {
                id("recording")
                row(); itemsCenter(); gap(8.px); px(12.px); py(8.px); flexNone(); borderT(1.px); borderColor(palette.border)
                div {
                    id("cancel-recording")
                    role(Role.Button); label("Cancel recording")
                    size(44.px); roundedFull(); row(); center(); flexNone(); cursorPointer()
                    active { bg(palette.surfacePressed) }
                    onClick {
                        if (model.worthAsking) askVoiceMessage("It is still being recorded.") { model.cancelRecording() } else model.cancelRecording()
                    }
                    icon(AppIcons.Close) { size(20.px); stroke(2f); color(palette.textMuted) }
                }
                div {
                    // The words above the times, so that a narrow phone or a wide font breaks neither.
                    col(); gap(2.px); flex1(); minW(0.px)
                    text("Recording a voice message") { size(13.px); color(palette.textMuted) }
                    div {
                        row(); itemsCenter(); gap(6.px)
                        div { size(10.px); roundedFull(); bg(palette.danger); flexNone() }
                        text(clipTime(model.recordedMillis)) { size(15.px); weight(FontWeight.Medium); tabularNums(); flexNone() }
                        // What still fits in the message, so that the stop at the end is no surprise.
                        text("/ " + clipTime(model.recordLimitMillis)) { size(13.px); color(palette.textMuted); flexNone() }
                    }
                }
                div {
                    id("stop-recording")
                    role(Role.Button); label("Stop recording")
                    size(44.px); roundedFull(); row(); center(); flexNone(); cursorPointer()
                    bg(palette.accent)
                    active { bg(palette.accent.darken(0.1f)) }
                    onClick { model.stopRecording() }
                    icon(AppIcons.Stop) { size(20.px); color(palette.onAccent) }
                }
            }
            return
        }
        // A conversation of chats whose notification is gone (S8): the answer goes as SMS, and
        // the user hears of it before sending, not after.
        if (!chat && model.mode == MessagesMode.Beside && (conversation.chat != null || model.messages.lastOrNull()?.chat == true)) {
            div {
                id("sms-instead"); row(); px(20.px); pt(6.px); flexNone()
                text("${model.systemApp} shows no notification of this chat to answer. Your message goes as SMS.") {
                    flex1(); size(12.px); color(palette.textMuted)
                }
            }
        }
        // As in the chat apps people know: the text in a filled, round field that also holds the
        // buttons for files and pictures, and one round button beside it that sends, or records a
        // voice message while there is nothing to send.
        div {
            id("composer-bar")
            // No line above it: the filled field sets the bar apart from the conversation.
            row(); itemsEnd(); gap(6.px); px(8.px); py(8.px); flexNone()
            div {
                id("composer-field")
                row(); itemsEnd(); flex1(); minW(0.px); minH(48.px); pl(6.px); pr(2.px); rounded(24.px)
                // White on the light window, like the bubbles of the other side; a lighter grey on
                // the dark one, where the bubbles' grey would hardly stand out.
                bg(if (theme.isDark) palette.surfacePressed else palette.surface)
                textArea(draft, placeholder = if (chat) "Chat message" else if (mms) "MMS" else "Text message", minLines = 1, style = {
                    id("composer"); flex1(); minW(0.px); maxH(140.px); px(10.px)
                    // One line sits in the middle of the round field.
                    py(14.px)
                    // The round field around it is the look: the text area itself shows nothing.
                    bg(Color.Transparent); border(0.px, Color.Transparent)
                    hover { borderColor(Color.Transparent) }
                    // shadowNone, not a transparent shadow: shadow() adds to the field's focus
                    // ring, which then showed as a square frame inside the round field (#342).
                    focus { borderColor(Color.Transparent); shadowNone() }
                }) { model.editDraft(it) }
                if (attaches) {
                    fieldButton("attach-file", "Attach a file", AppIcons.Attach) { model.attachFile() }
                    fieldButton("attach", "Attach pictures", AppIcons.Photo) { model.attach() }
                }
                // With only attachments to send, the round button sends: the microphone moves in here.
                if (attaches && model.canRecord && !empty && draft.isBlank()) {
                    fieldButton("record", "Record voice message", AppIcons.Mic) { model.startRecording() }
                }
            }
            div {
                col(); itemsCenter(); gap(2.px); flexNone()
                val sim = model.sim
                if (sim != null) simChooser(sim)
                if (chat) {
                    text("Chat") { size(11.px); color(palette.textMuted) }
                } else if (mms) {
                    text("MMS") { size(11.px); color(palette.textMuted) }
                } else if (draft.isNotBlank() && (length.parts > 1 || length.remaining <= COUNTER_FROM)) {
                    text("${length.remaining} / ${length.parts}") { size(11.px); color(palette.textMuted) }
                }
                val records = empty && model.canRecord && attaches
                div {
                    id(if (records) "record" else "send")
                    role(Role.Button); label(if (records) "Record voice message" else "Send")
                    size(48.px); roundedFull(); row(); center(); flexNone()
                    // The field keeps the focus, and with it the keyboard and the word being typed.
                    keepFocus()
                    if (empty && !records) {
                        bg(palette.surfacePressed)
                    } else {
                        bg(palette.accent); cursorPointer()
                        active { bg(palette.accent.darken(0.1f)) }
                    }
                    if (records) {
                        onClick { model.startRecording() }
                        icon(AppIcons.Mic) { size(22.px); stroke(2f); color(palette.onAccent) }
                    } else {
                        onClick { model.send() }
                        icon(AppIcons.Send) { size(20.px); color(if (empty) palette.textMuted else palette.onAccent) }
                    }
                }
            }
        }
    }

    /**
     * The SIM the conversation sends with (S6), on a phone with two: a small label over the
     * send button, as the phone's own app has it, that opens the list of SIMs.
     */
    private fun ParentElement.simChooser(sim: Sim) {
        val palette = theme.palette
        val chip = div {
            id("sim")
            role(Role.Button); label("Sends with ${sim.label}, ${sim.name}. Choose another SIM")
            row(); itemsCenter(); gap(2.px); h(24.px); px(8.px); roundedFull(); cursorPointer(); flexNone()
            keepFocus()
            bg(palette.surfacePressed)
            active { bg(palette.border) }
            onClick { simMenuOpen = true }
            text(sim.label) { size(11.px); weight(FontWeight.SemiBold); color(palette.textMuted) }
        }
        chip.menu(simMenuOpen, onClose = { simMenuOpen = false }, placement = Placement.AboveEnd) {
            for (each in model.sims) {
                // The one in use is named on the right: a check mark is not in every font.
                item("${each.label} · ${each.name}", shortcut = if (each.id == sim.id) "In use" else null) { model.chooseSim(each) }
            }
        }
    }

    /** A button inside the composer's round field: an icon in a circle that lights up when pressed. */
    private fun ParentElement.fieldButton(key: String, name: String, glyph: String, action: () -> Unit) {
        val palette = theme.palette
        div {
            id(key)
            role(Role.Button); label(name)
            size(44.px); roundedFull(); row(); center(); flexNone(); cursorPointer()
            keepFocus()
            active { bg(palette.border) }
            onClick { action() }
            icon(glyph) { size(22.px); stroke(2f); color(palette.textMuted) }
        }
    }

    /** A picked picture, video or sound above the composer, with the button that takes it out again. */
    private fun ParentElement.attachmentChip(index: Int, attachment: Attachment) {
        val palette = theme.palette
        div {
            id("attachment-$index")
            size(72.px); rounded(12.px); flexNone(); bg(palette.surfacePressed)
            when {
                attachment.type.startsWith("image/", ignoreCase = true) -> {
                    val image = model.picture(attachment.key)
                    if (image != null) img(image) { size(72.px); rounded(12.px); fit(ObjectFit.Cover) }
                }
                else -> {
                    // A sound, a video or a file: what it is, in place of a picture.
                    div {
                        size(72.px); rounded(12.px); col(); center(); gap(4.px); p(6.px)
                        if (attachment.type.startsWith("video/", ignoreCase = true)) {
                            val frame = model.picture(attachment.key)
                            if (frame != null) {
                                img(frame) { size(72.px); rounded(12.px); fit(ObjectFit.Cover) }
                            } else {
                                div {
                                    size(72.px); rounded(12.px); row(); center(); bg(palette.surfacePressed)
                                    icon(AppIcons.Play) { size(22.px); color(palette.textMuted) }
                                }
                            }
                        } else {
                            icon(AppIcons.Mic) { size(20.px); stroke(2f); color(palette.textMuted) }
                            text(attachment.name.ifEmpty { "Voice message" }) {
                                size(9.px); color(palette.textMuted); ellipsis(); textCenter()
                            }
                        }
                    }
                }
            }
            div {
                id("detach-$index")
                absolute(); top(4.px); right(4.px); size(24.px); roundedFull(); row(); center(); cursorPointer()
                bg(Color.Black.withAlpha(0.55f))
                keepFocus()
                onClick {
                    if (model.isRecording(attachment)) askVoiceMessage("It is taken out of this message for good.") { model.detach(attachment) } else model.detach(attachment)
                }
                icon(AppIcons.Close) { size(14.px); stroke(2.5f); color(Color.White) }
            }
        }
    }

    // Where the user cannot write, the bar says why.
    private fun Div.replyBar(conversation: Conversation) {
        val palette = theme.palette
        div {
            id("reply-bar")
            row(); itemsCenter(); gap(12.px); px(20.px); py(12.px); flexNone(); borderT(1.px); borderColor(palette.border)
            if (conversation.chat != null || (model.mode == MessagesMode.Beside && conversation.group)) {
                // A chat without a number for an SMS, or a group, which only MMS or chat reach (S8).
                text("You can answer here while ${model.systemApp} shows a notification of this chat. It shows none now.") {
                    flex1(); size(13.px); color(palette.textMuted); textCenter()
                }
            } else if (model.role.held == true) {
                text("This conversation has no number to reply to.") {
                    flex1(); size(13.px); color(palette.textMuted); textCenter()
                }
            } else {
                text("To reply, make kpui your messages app.") { flex1(); size(13.px); color(palette.textMuted) }
                button("Learn more", ButtonVariant.Ghost) { id("become-default-more"); onClick { model.showBecomeDefault() } }
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // A long-pressed message (I4)
    // -----------------------------------------------------------------------------------------

    private fun Div.chosenSheet() {
        val message = model.chosen
        sheet(message != null, onClose = { model.dismissChosen() }) {
            id("message-sheet")
            if (message == null) return@sheet
            when (model.chosenView) {
                // One column without the sheet's gap: rows of a list, not blocks of a form.
                ChosenView.Actions -> div { col(); chosenActions(message) }
                ChosenView.Details -> chosenDetails(message)
                ChosenView.ConfirmDelete -> confirmDelete()
            }
        }
    }

    private fun Div.chosenActions(message: Message) {
        val text = message.text
        if (text.isNotBlank()) {
            sheetAction("copy", "Copy text") { event ->
                event.window.clipboardText = text
                model.dismissChosen()
            }
            sheetAction("forward", "Forward") { model.forwardChosen() }
        }
        // Only the default app may change the phone's messages; a captured chat is kpui's own.
        if (model.canDelete(message)) sheetAction("delete", "Delete") { model.showChosen(ChosenView.ConfirmDelete) }
        sheetAction("details", "Details") { model.showChosen(ChosenView.Details) }
    }

    private fun Div.sheetAction(key: String, label: String, action: (MouseEvent) -> Unit) {
        div {
            id("message-$key")
            row(); itemsCenter(); h(52.px); px(8.px); rounded(12.px); cursorPointer()
            active { bg(theme.palette.surfacePressed) }
            onClick { action(it) }
            text(label) { size(16.px) }
        }
    }

    private fun Div.chosenDetails(message: Message) {
        val palette = theme.palette
        val conversation = model.open
        val dates = model.dates
        val at = "${dates.shortDate(dates.day(message.at))}, ${dates.time(message.at)}"
        val other = message.from?.shown ?: conversation?.people?.joinToString(", ") { it.formatted }.orEmpty()
        text("Details") { size(18.px); weight(FontWeight.Medium) }
        div {
            col(); gap(10.px)
            fun line(label: String, value: String) = div {
                row(); gap(12.px)
                text(label) { w(90.px); flexNone(); size(14.px); color(palette.textMuted) }
                text(value) { flex1(); size(14.px) }
            }
            line("Type", if (message.chat) "Chat message (RCS)" else if (message.mms) "Picture message (MMS)" else "Text message (SMS)")
            if (message.chat) line("Seen in", "a notification of ${model.systemApp}; kept by kpui")
            line(if (message.outgoing) "To" else "From", other)
            line(if (message.outgoing) "Sent" else "Received", at)
            if (message.outgoing) {
                line("Status", when (message.delivery) {
                    Delivery.Sending -> "Sending"
                    Delivery.Sent -> "Sent, no delivery report yet"
                    Delivery.Delivered -> "Delivered"
                    Delivery.Failed -> "Not sent"
                })
            }
            if (!message.mms && !message.chat) {
                val length = SmsLength.of(message.text)
                line("Size", if (length.parts == 1) "1 SMS" else "${length.parts} SMS, sent as one message")
            }
        }
        div {
            row(); justifyEnd()
            button("Close", ButtonVariant.Ghost) { id("details-close"); onClick { model.dismissChosen() } }
        }
    }

    private fun Div.confirmDelete() {
        text("Delete this message?") { size(18.px); weight(FontWeight.Medium) }
        text("It is removed from this phone and cannot be brought back.") { size(14.px); color(theme.palette.textMuted) }
        div {
            row(); gap(8.px); justifyEnd()
            button("Cancel", ButtonVariant.Ghost) { id("delete-cancel"); onClick { model.dismissChosen() } }
            button("Delete", ButtonVariant.Danger) { id("delete-confirm"); onClick { model.deleteChosen() } }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Becoming the default SMS app
    // -----------------------------------------------------------------------------------------

    private fun Div.becomeDefaultScreen() {
        val palette = theme.palette
        div {
            row(); itemsCenter(); gap(10.px); h(60.px); px(8.px); flexNone()
            div {
                id("back"); w(44.px); h(44.px); row(); center(); roundedFull(); cursorPointer()
                active { bg(palette.surfacePressed) }
                onClick { model.nav.pop() }
                icon(AppIcons.Back) { size(22.px); stroke(2f) }
            }
        }
        div {
            id("become-default"); col(); flex1(); minH(0.px); overflowYScroll(); gap(18.px); px(24.px); pb(24.px)
            div {
                size(64.px); roundedFull(); row(); center(); bg(palette.accent.withAlpha(0.14f)); flexNone()
                icon(AppIcons.Chat) { size(30.px); stroke(); color(palette.accent) }
            }
            text("Make kpui your messages app") { size(24.px); weight(FontWeight.Medium) }
            val held = model.role.held == true
            for ((title, body) in listOf(
                "New messages come here" to
                    "kpui receives your SMS and MMS and stores them on the phone, where every messages app finds them.",
                "Chat messages (RCS) stop" to
                    "Only the phone's own messages app can use chat. While kpui is the default, the phone sends and " +
                    "receives SMS and MMS, and people who wrote to you in chat get SMS from you.",
                "Or keep chat" to
                    "kpui can also run beside the phone's own messages app, which then stays the default and keeps " +
                    "chat on: see “Chat messages (RCS)” in the list's menu.",
                "You can switch back" to
                    "In the phone's settings, under default apps, choose another SMS app. Your messages stay where they are.",
            )) {
                div {
                    col(); gap(4.px)
                    text(title) { size(16.px); weight(FontWeight.Medium) }
                    text(body) { size(14.px); color(palette.textMuted) }
                }
            }
            if (held) {
                div {
                    id("default-held"); row(); itemsCenter(); gap(10.px); mt(6.px)
                    icon(AppIcons.Check) { size(20.px); stroke(2f); color(palette.accent) }
                    text("kpui is your messages app.") { size(15.px) }
                }
                if (model.canOpenDefaultApps) {
                    button("Switch to another app", ButtonVariant.Default) {
                        id("switch-back"); selfStart(); onClick { model.openDefaultApps() }
                    }
                }
            } else {
                button("Make default", ButtonVariant.Primary, enabled = !model.role.asking) {
                    id("become-default-button"); mt(6.px); selfStart(); onClick { model.becomeDefault() }
                }
            }
        }
    }

    /**
     * Saving every message into a file and putting a backup back (S7), and the way back to
     * another messages app: what makes trying kpui as the default safe.
     */
    private fun Div.backupScreen() {
        val palette = theme.palette
        val progress = model.backupProgress
        val busy = progress != null
        topBar("Back up and restore", onBack = { model.nav.pop() })
        div {
            id("backup"); col(); flex1(); minH(0.px); overflowYScroll(); gap(22.px); px(24.px); pt(8.px); pb(24.px)
            backupSection(
                "Back up",
                "Saves all your SMS and MMS, pictures and voice messages included, in one file where you " +
                    "choose. kpui reads it back, and so does SMS Backup & Restore, whose format it uses.",
            ) {
                div {
                    row(); gap(10.px); wrap()
                    button("Back up", ButtonVariant.Primary, enabled = !busy) { id("backup-xml"); onClick { model.backUp() } }
                    button("Save as text", ButtonVariant.Default, enabled = !busy) { id("backup-text"); onClick { model.backUp(asText = true) } }
                }
                text("The text is for reading: it names pictures but does not hold them, and it cannot be restored.") {
                    size(13.px); color(palette.textMuted)
                }
            }
            backupSection(
                "Restore",
                "Puts the messages of a backup back on the phone. Messages that are there already are left out, " +
                    "so a backup can be restored twice.",
            ) {
                if (model.role.held == true) {
                    button("Restore…", ButtonVariant.Default, enabled = !busy) { id("restore"); selfStart(); onClick { model.restore() } }
                } else {
                    text("Only the default messages app can write messages. Make kpui the default first.") {
                        size(13.px); color(palette.textMuted)
                    }
                    button("Make default", ButtonVariant.Default) { id("restore-become-default"); selfStart(); onClick { model.showBecomeDefault() } }
                }
            }
            if (progress != null) {
                div {
                    id("backup-progress"); col(); gap(8.px); p(14.px); drop(14f); bg(palette.surface)
                    val what = if (progress.restoring) "Restoring" else "Saving"
                    val count = if (progress.total > 0) "${progress.done} of ${progress.total}" else "${progress.done}"
                    text("$what… $count") { size(14.px) }
                    if (progress.total > 0) progressBar((progress.done.toFloat() / progress.total).coerceIn(0f, 1f))
                }
            }
            model.backupResult?.let { result ->
                div {
                    id("backup-result"); row(); itemsCenter(); gap(10.px); p(14.px); drop(14f); bg(palette.accent.withAlpha(0.10f))
                    text(result) { flex1(); size(14.px) }
                }
            }
            backupSection(
                "Switch to another app",
                "Your messages stay on the phone, where every messages app finds them. In the phone's settings, " +
                    "choose another app for SMS; kpui stops receiving messages then.",
            ) {
                button("Open default apps", ButtonVariant.Default) { id("open-default-apps"); selfStart(); onClick { model.openDefaultApps() } }
            }
        }
    }

    /**
     * Chat messages beside the phone's own messages app (S8): what kpui sees with the access to
     * notifications, what it cannot do that way, and the button to the system's page. It says
     * which of the two ways of running the app is on.
     */
    private fun Div.chatsScreen() {
        val palette = theme.palette
        val app = model.systemApp
        topBar("Chat messages (RCS)", onBack = { model.nav.pop() })
        div {
            id("chats"); col(); flex1(); minH(0.px); overflowYScroll(); gap(22.px); px(24.px); pt(8.px); pb(24.px)
            div {
                id("chat-mode"); col(); gap(4.px); p(14.px); drop(14f); bg(palette.surface)
                val (title, body) = when (model.mode) {
                    MessagesMode.Default -> "Now: kpui is your messages app" to
                        "The phone has chat turned off, and everything comes as SMS and MMS. To get chats back, make " +
                        "$app the default again; kpui can then show them from its notifications."
                    MessagesMode.Beside -> "Now: beside $app" to
                        "$app stays your messages app and keeps chat on. kpui shows its chats as they arrive, " +
                        "together with your SMS and MMS."
                    MessagesMode.Reading -> "Now: SMS and MMS only" to
                        "$app is your messages app. kpui shows the phone's SMS and MMS, but no chats."
                }
                text(title) { size(15.px); weight(FontWeight.Medium) }
                text(body) { size(14.px); color(palette.textMuted) }
            }
            backupSection(
                "How it works",
                "No app but the phone's own may read or send chat messages. What Android allows, if you say so, is " +
                    "reading another app's notifications and answering through them, as a watch or a car does. " +
                    "kpui keeps the chat messages it sees in the notifications of $app, and sends your answers through them.",
            ) {}
            backupSection(
                "What kpui can see then",
                "Android gives this access for the notifications of every app at once. kpui looks only at those of " +
                    "Google Messages and Samsung Messages, keeps their messages on this phone, and sends nothing anywhere.",
            ) {
                if (model.mode == MessagesMode.Default) {
                    text("While kpui is the default app there are no chats to see.") { size(13.px); color(palette.textMuted) }
                    if (model.canOpenDefaultApps) {
                        button("Open default apps", ButtonVariant.Default) { id("chats-default-apps"); selfStart(); onClick { model.openDefaultApps() } }
                    }
                } else if (model.chatAccess) {
                    div {
                        id("chat-access-on"); row(); itemsCenter(); gap(10.px)
                        icon(AppIcons.Check) { size(20.px); stroke(2f); color(palette.accent) }
                        text("kpui sees the notifications of $app.") { flex1(); size(15.px) }
                    }
                    button("Turn off…", ButtonVariant.Default) { id("chat-access-off"); selfStart(); onClick { model.openChatAccess() } }
                } else {
                    button("Open notification access", ButtonVariant.Primary) { id("chat-access"); selfStart(); onClick { model.openChatAccess() } }
                    text(
                        "If Android says the setting is restricted: it locks this switch for apps installed from a file. " +
                            "Open kpui's page under Apps in the phone's settings, tap ⋮ there and choose “Allow restricted " +
                            "settings”, then come back.",
                    ) { size(13.px); color(palette.textMuted) }
                }
            }
            div {
                col(); gap(8.px)
                text("What it cannot do") { size(17.px); weight(FontWeight.Medium) }
                for (limit in listOf(
                    "Show chats from before you turned this on.",
                    "Show messages that never notify: a chat that is open in $app or muted, and messages you read " +
                        "first on the web or a watch.",
                    "Show what you send from $app itself.",
                    "Show pictures, videos and voice messages of a chat: they appear as the words the notification has for them.",
                    "Start a new chat. You answer one while $app shows its notification; without one, your message goes as SMS.",
                    "Show typing and read receipts.",
                )) {
                    div {
                        row(); gap(10.px)
                        text("•") { size(14.px); color(palette.textMuted); flexNone() }
                        text(limit) { flex1(); size(14.px); color(palette.textMuted) }
                    }
                }
            }
        }
    }

    /** The conversations reported as spam (S6); one opens as from the list. */
    private fun Div.spamScreen() {
        val palette = theme.palette
        topBar("Spam", onBack = { leaveFromList { model.close() } })
        val spam = model.spamConversations
        if (spam.isEmpty()) {
            div {
                id("no-spam"); col(); flex1(); center(); px(32.px)
                text("No spam. A conversation you report as spam waits here, out of the list.") { color(palette.textMuted) }
            }
            return
        }
        list(count = spam.size, key = { spam[it].id }, estimatedHeight = 76.px, block = { id("spam"); flex1() }) { index ->
            conversationRow(spam[index])
        }
    }

    /** The archived conversations (S1); one opens as from the list, and a new message brings it back there. */
    private fun Div.archivedScreen() {
        val palette = theme.palette
        topBar("Archived", onBack = { leaveFromList { model.close() } })
        val archived = model.archivedConversations
        if (archived.isEmpty()) {
            div {
                id("no-archived"); col(); flex1(); center(); px(32.px)
                text("Nothing archived. A conversation you archive waits here until a new message brings it back.") {
                    color(palette.textMuted); textCenter()
                }
            }
            return
        }
        list(count = archived.size, key = { archived[it].id }, estimatedHeight = 76.px, block = { id("archived"); flex1() }) { index ->
            conversationRow(archived[index])
        }
    }

    /** The phone's blocked numbers (S6), each with the name of its conversation where there is one. */
    private fun Div.blockedScreen() {
        val palette = theme.palette
        topBar("Blocked numbers", onBack = { model.nav.pop() })
        div {
            id("blocked"); col(); flex1(); minH(0.px); overflowYScroll(); gap(4.px); pb(24.px)
            text("Messages and calls from these numbers do not reach you. The list is the phone's own: its phone app uses it too.") {
                size(14.px); color(palette.textMuted); px(24.px); pb(12.px)
            }
            val numbers = model.blocked
            if (numbers.isEmpty()) {
                text("No numbers are blocked.") { size(15.px); px(24.px); pt(12.px); color(palette.textMuted) }
            }
            for ((i, number) in numbers.withIndex()) {
                val person = model.conversations.firstOrNull { c -> !c.group && sameSender(c.people.first().number, number) }?.people?.first()
                div {
                    row(); itemsCenter(); gap(12.px); h(64.px); pl(24.px); pr(12.px)
                    div {
                        col(); flex1(); minW(0.px); gap(2.px)
                        text(person?.shown ?: number) { size(16.px); ellipsis() }
                        if (person?.name != null) text(person.formatted) { size(13.px); color(palette.textMuted); ellipsis() }
                    }
                    button("Unblock", ButtonVariant.Ghost) { id("unblock-$i"); onClick { model.unblock(number) } }
                }
            }
        }
    }

    private fun Div.backupSection(title: String, body: String, content: Div.() -> Unit) {
        div {
            col(); gap(8.px)
            text(title) { size(17.px); weight(FontWeight.Medium) }
            text(body) { size(14.px); color(theme.palette.textMuted) }
            div { col(); gap(10.px); pt(4.px); content() }
        }
    }

    /** Row [index] of a conversation: a message, or the header of the day that the next ones are of. */
    private fun Div.messageRow(rows: List<Any>, index: Int, conversation: Conversation) {
        when (val row = rows[index]) {
            is Message -> {
                val next = rows.getOrNull(index + 1) as? Message
                val previous = rows.getOrNull(index - 1) as? Message
                bubble(row, conversation, firstOfRun = !sameRun(previous, row), lastOfRun = !sameRun(row, next))
            }
            else -> div {
                row(); justifyCenter(); pt(16.px); pb(8.px)
                text(dayLabel(row as Long)) { size(12.px); weight(FontWeight.SemiBold); color(theme.palette.textMuted) }
            }
        }
    }

    private fun sameRun(a: Message?, b: Message?): Boolean =
        a != null && b != null && a.outgoing == b.outgoing && a.from == b.from &&
            b.at - a.at < RUN_MILLIS && model.dates.day(a.at) == model.dates.day(b.at)

    private fun dayLabel(day: Long): String {
        val today = model.dates.day(model.dates.now())
        return when (day) {
            today -> "Today"
            today - 1 -> "Yesterday"
            else -> model.dates.dayName(day)
        }
    }

    private fun Div.bubble(message: Message, conversation: Conversation, firstOfRun: Boolean, lastOfRun: Boolean) {
        val palette = theme.palette
        col(); px(12.px); pt(if (firstOfRun) 8.px else 2.px)
        if (message.outgoing) itemsEnd() else itemsStart()
        // Nobody opens a link by mistake in what was reported as spam.
        val links = model.links.available && !model.isSpam(conversation)
        // The message a search led to stands out until the conversation is left.
        if (message.id == model.marked) {
            bg(palette.accent.withAlpha(0.14f)); pb(4.px)
        }
        val from = message.from
        if (conversation.group && !message.outgoing && from != null && firstOfRun) {
            text(from.shown) { size(12.px); color(palette.textMuted); pl(12.px); pb(2.px) }
        }
        div {
            id(message.id)
            col(); gap(6.px); maxW(Fraction(0.78f)); rounded(18.px)
            if (message.delivery == Delivery.Failed && message.outgoing) {
                cursorPointer()
                onClick { model.retry(message) }
            }
            // A finger holds it, a mouse right-clicks it: copy, forward, delete, details.
            onLongPress { model.choose(message) }
            onContextMenu { model.choose(message) }
            val hasText = message.text.isNotBlank()
            if (hasText) p(10.px, 14.px) else p(4.px)
            if (message.outgoing) bg(palette.accent) else bg(palette.surface)
            for (part in message.parts) {
                when (part) {
                    is MessagePart.Text -> if (part.text.isNotBlank()) text(part.text) {
                        size(15.px)
                        if (message.outgoing) color(palette.onAccent)
                        if (links) for (find in findsIn(part.text, model.dates.day(message.at))) span(find.start, find.end) {
                            id("link-${message.id}-${find.start}")
                            underline()
                            if (!message.outgoing) textColor(palette.accent)
                            onClick { model.links.open(find.target) }
                        }
                    }
                    is MessagePart.Picture -> picture(part)
                    is MessagePart.Video -> video(part, message.outgoing)
                    is MessagePart.NotFetched -> notFetched(message, part, message.outgoing)
                    is MessagePart.Audio -> voice(part, message.outgoing)
                    is MessagePart.File -> div {
                        row(); itemsCenter(); gap(8.px)
                        icon(AppIcons.Attach) { size(18.px); stroke(2f) }
                        text(part.name.ifEmpty { part.kind }) { size(14.px); ellipsis() }
                    }
                }
            }
        }
        if (links) linksIn(message.text).firstOrNull()?.let { linkPreview(message, it) }
        if (lastOfRun || message.delivery == Delivery.Failed || message.delivery == Delivery.Sending) {
            // On a phone with two SIMs, which one it came in on or went with (S6).
            val time = model.dates.time(message.at) + (model.simLabelOf(message)?.let { " · $it" } ?: "")
            val delivered = message.outgoing && message.delivery == Delivery.Delivered
            val status = when {
                message.delivery == Delivery.Failed && model.role.held == true -> "Not sent · Tap to retry"
                message.delivery == Delivery.Failed -> "Not sent"
                message.delivery == Delivery.Sending -> "Sending…"
                // The small mark of a message that came from the phone's own app's notification (S8).
                message.chat -> "$time · Chat"
                message.mms && delivered -> "$time · MMS · Delivered"
                message.mms -> "$time · MMS"
                delivered -> "$time · Delivered"
                else -> time
            }
            text(status) {
                size(11.px); pt(3.px); px(6.px)
                color(if (message.delivery == Delivery.Failed) palette.danger else palette.textMuted)
            }
        }
        // A one-time code someone sent: one tap copies it, as Google's Messages offers (S1).
        if (!message.outgoing) oneTimeCode(message.text)?.let { code -> codeChip(message, code) }
    }

    /**
     * Under a message with a link: the way to its preview, and the preview once it is there.
     * Loading it takes a tap ([LinkPreviews] says why).
     */
    private fun ParentElement.linkPreview(message: Message, link: TextLink) {
        val palette = theme.palette
        when (val state = model.links.of(link.address)) {
            is LinkState.Loaded -> previewCard(message, state.preview)
            LinkState.None -> text("No preview for ${siteOf(link.address)}") { size(12.px); color(palette.textMuted); pt(6.px); px(6.px) }
            else -> {
                val loading = state == LinkState.Loading
                div {
                    id("preview-${message.id}")
                    role(Role.Button)
                    row(); itemsCenter(); gap(6.px); h(32.px); pl(10.px); pr(14.px); mt(6.px); roundedFull(); flexNone()
                    border(1.px, palette.border)
                    if (!loading) {
                        cursorPointer()
                        active { bg(palette.surfacePressed) }
                        onClick { model.links.load(link.address) }
                    }
                    icon(PREVIEW_ICON) { size(16.px); stroke(2f); color(palette.accent) }
                    // Whom the tap asks, since the link may say another name than its site has.
                    val says = when (state) {
                        LinkState.Loading -> "Loading…"
                        LinkState.Failed -> "Couldn't load · Try again"
                        else -> "Preview of ${siteOf(link.address)}"
                    }
                    text(says) { size(13.px); weight(FontWeight.Medium); color(palette.accent); ellipsis() }
                }
            }
        }
    }

    /** What a page says about itself; a tap opens the page. */
    private fun ParentElement.previewCard(message: Message, preview: LinkPreview) {
        val palette = theme.palette
        div {
            id("preview-card-${message.id}")
            role(Role.Button); label("Open ${preview.title}, ${preview.site}")
            col(); w(PREVIEW_WIDTH.px); maxW(Fraction(0.78f)); mt(4.px); rounded(18.px); overflowHidden(); cursorPointer(); flexNone()
            bg(palette.surface)
            active { bg(palette.surfacePressed) }
            onClick { model.links.open(TextTarget.Web(preview.address)) }
            preview.picture?.let { picture ->
                val height = (PREVIEW_WIDTH * picture.height / picture.width.coerceAtLeast(1)).coerceIn(90f, 200f)
                img(picture) { w(Fraction(1f)); h(height.px); fit(ObjectFit.Cover); flexNone() }
            }
            div {
                col(); gap(2.px); py(10.px); px(14.px)
                text(preview.title) { size(14.px); weight(FontWeight.Medium); maxLines(2) }
                if (preview.text.isNotEmpty()) text(preview.text) { size(13.px); color(palette.textMuted); maxLines(2) }
                text(preview.site) { size(12.px); color(palette.textMuted); ellipsis() }
            }
        }
    }

    /** The chip under a message with a one-time code; it says "Copied" for a moment after a tap. */
    private fun ParentElement.codeChip(message: Message, code: String) {
        val palette = theme.palette
        val copied = copiedCode == message.id
        div {
            id("copy-code-${message.id}")
            role(Role.Button); label(if (copied) "Code copied" else "Copy code $code")
            row(); itemsCenter(); gap(6.px); h(32.px); pl(10.px); pr(14.px); mt(6.px); roundedFull(); flexNone(); cursorPointer()
            border(1.px, palette.border)
            active { bg(palette.surfacePressed) }
            onClick { event ->
                event.window.clipboardText = code
                copiedCode = message.id
                launch {
                    kotlinx.coroutines.delay(COPIED_MILLIS)
                    if (copiedCode == message.id) copiedCode = null
                }
            }
            icon(if (copied) AppIcons.Check else AppIcons.Copy) { size(16.px); stroke(2f); color(palette.accent) }
            text(if (copied) "Copied" else "Copy code") { size(13.px); weight(FontWeight.Medium); color(palette.accent) }
        }
    }

    /**
     * An MMS the network announced: what it is and how big, and how fetching it goes. A tap
     * fetches one that failed or waited, while the network still keeps it.
     */
    private fun ParentElement.notFetched(message: Message, part: MessagePart.NotFetched, outgoing: Boolean) {
        val expired = part.expires > 0 && part.expires < model.dates.now()
        val canFetch = model.role.held == true && !expired && part.fetch != Fetch.Fetching
        div {
            id("fetch-${message.id}")
            row(); itemsCenter(); gap(10.px); p(8.px, 10.px)
            if (canFetch) {
                cursorPointer()
                onClick { model.fetch(message) }
            }
            icon(AppIcons.Photo) { size(22.px); stroke(2f); flexNone(); if (outgoing) color(theme.palette.onAccent) }
            div {
                col(); gap(2.px)
                val size = if (part.size > 0) " · ${(part.size + 1023) / 1024} KB" else ""
                text("Picture message$size") { size(15.px); if (outgoing) color(theme.palette.onAccent) }
                val state = when {
                    expired -> "Expired: the network no longer keeps it"
                    part.fetch == Fetch.Fetching -> "Downloading…"
                    model.role.held != true -> "Not fetched yet"
                    part.fetch == Fetch.Failed -> "Couldn't download · Tap to try again"
                    else -> "Tap to download"
                }
                text(state) { size(12.px); color(if (part.fetch == Fetch.Failed && !expired) theme.palette.danger else theme.palette.textMuted) }
            }
        }
    }

    /**
     * A voice message (S4): its play button, a bar that shows where it is and moves it there when
     * tapped or dragged, and its time; where it is while it plays, how long it runs before.
     */
    private fun ParentElement.voice(part: MessagePart.Audio, outgoing: Boolean) {
        val palette = theme.palette
        val voice = model.voice
        val loaded = voice.key == part.key
        val playing = loaded && voice.playing
        val failed = loaded && voice.failed
        val duration = if (loaded && voice.duration > 0) voice.duration else part.durationMillis
        val position = if (loaded) voice.position else 0L
        val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
        val ink = if (outgoing) palette.onAccent else palette.text
        div {
            id("voice-${part.key}")
            row(); itemsCenter(); gap(10.px); py(6.px); pl(6.px); pr(10.px); w(240.px)
            div {
                id("play-${part.key}")
                role(Role.Button); label(if (playing) "Pause" else "Play voice message")
                size(40.px); flexNone(); roundedFull(); flex(); itemsCenter(); justifyCenter(); cursorPointer()
                bg(if (outgoing) palette.onAccent.withAlpha(0.2f) else palette.accent)
                onClick { model.voice.toggle(part) }
                icon(if (playing) AppIcons.Pause else AppIcons.Play) { size(18.px); color(palette.onAccent) }
            }
            div {
                col(); flex1(); minW(0.px); gap(6.px)
                fun seekTo(event: MouseEvent) {
                    if (duration <= 0) return
                    val at = (event.localPosition.x / event.bounds.width).coerceIn(0f, 1f)
                    model.voice.seek(part, (at * duration).toLong())
                }
                div {
                    id("seek-${part.key}")
                    h(20.px); flex(); itemsCenter(); cursorPointer()
                    role(Role.Slider); label("Position"); valueText(clipTime(position))
                    onMouseDown { seekTo(it) }
                    onMouseMove { if (it.isDragging) seekTo(it) else it.propagate() }
                    div {
                        grow(); h(4.px); roundedFull(); overflowHidden()
                        bg(ink.withAlpha(0.25f))
                        div { hFull(); w(Fraction(fraction)); bg(if (outgoing) palette.onAccent else palette.accent) }
                    }
                }
                val time = when {
                    failed -> "Can't play this sound"
                    loaded && (playing || position > 0) -> "${clipTime(position)} / ${clipTime(duration)}"
                    duration > 0 -> "Voice message · ${clipTime(duration)}"
                    else -> "Voice message"
                }
                text(time) { size(12.px); color(if (failed) palette.danger else ink.withAlpha(0.7f)); tabularNums(); ellipsis() }
            }
        }
    }

    /** A picture of an MMS at the width a bubble gives it, or a placeholder of its size while it loads. */
    private fun ParentElement.picture(part: MessagePart.Picture) {
        val width = 240f
        val image = model.picture(part.key)
        val ratio = when {
            image != null -> image.height.toFloat() / image.width
            part.width > 0 && part.height > 0 -> part.height.toFloat() / part.width
            else -> 0.75f
        }
        val height = (width * ratio).coerceIn(80f, 360f)
        div {
            id("picture-${part.key}")
            w(width.px); h(height.px); rounded(14.px); flexNone(); cursorPointer()
            onClick { model.showPicture(part.key) }
            val moving = model.moving(part)
            if (image != null && moving != null) {
                img(moving) { w(width.px); h(height.px); rounded(14.px); bg(theme.palette.surfacePressed); play() }
            } else if (image != null) {
                img(image) { w(width.px); h(height.px); rounded(14.px); fit(ObjectFit.Cover) }
            } else {
                bg(theme.palette.surfacePressed)
            }
        }
    }

    /**
     * A video of an MMS (S4): a frame of it as the picture is, with its play button and its
     * length over it; a tap plays it in the viewer.
     */
    private fun ParentElement.video(part: MessagePart.Video, outgoing: Boolean) {
        val palette = theme.palette
        val width = 240f
        val image = model.picture(part.key)
        val height = 160f
        div {
            id("video-${part.key}")
            w(width.px); h(height.px); rounded(14.px); flexNone(); cursorPointer()
            onClick { model.showPicture(part.key) }
            if (image != null) {
                img(image) { w(width.px); h(height.px); rounded(14.px); fit(ObjectFit.Cover) }
            } else {
                bg(palette.surfacePressed); row(); center()
                icon(AppIcons.Play) { size(28.px); color(palette.textMuted) }
            }
            if (part.durationMillis > 0) {
                div {
                    absolute(); bottom(6.px); left(6.px); px(6.px); py(2.px); rounded(8.px)
                    bg(Color.Black.withAlpha(0.55f))
                    text(clipTime(part.durationMillis)) { size(11.px); color(Color.White) }
                }
            }
            if (image != null) {
                div {
                    absolute(); left(0.px); top(0.px); w(width.px); h(height.px); row(); center()
                    div {
                        size(44.px); roundedFull(); row(); center()
                        bg(Color.Black.withAlpha(0.45f))
                        icon(AppIcons.Play) { size(22.px); color(Color.White) }
                    }
                }
            }
        }
    }
}

/**
 * The part of [text] around the first [query], on one line: the start of the text when the
 * match ends within what a hit's line shows, otherwise from a few words before the match,
 * after an ellipsis.
 */
internal fun excerpt(text: String, query: String): String {
    val line = text.replace('\n', ' ')
    val at = if (query.isEmpty()) -1 else line.indexOf(query, ignoreCase = true)
    // Cutting a text whose match is in view anyway only hides its start.
    if (at < EXCERPT_LEAD || at + query.length <= EXCERPT_SHOWN) return line
    // Start at a word: the space after the lead's start, where there is one close by.
    val from = line.lastIndexOf(' ', at - EXCERPT_LEAD / 2).takeIf { it >= at - EXCERPT_LEAD } ?: (at - EXCERPT_LEAD / 2)
    return "…" + line.substring(from).trimStart()
}

/** How many characters before a match a search's excerpt keeps at most. */
private const val EXCERPT_LEAD = 24

/** About how many characters of a hit's text its line shows on a phone. */
private const val EXCERPT_SHOWN = 36
