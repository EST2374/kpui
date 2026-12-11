package dev.kpui.examples.apps.messages

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.accessGate
import dev.kpui.examples.apps.avatar
import dev.kpui.examples.apps.navHost

/** The accent of the messages app: a calm blue, as in the phone's own messages apps. */
private val messagesAccent = rgb(0x3367D6)

/** The messages app's light and dark theme, starting in [mode]. */
fun messagesThemes(mode: ThemeMode = ThemeMode.System): Themes = Themes(
    light = Theme.light().withAccent(messagesAccent),
    dark = Theme.dark().withAccent(rgb(0x8AB4F8), onAccent = rgb(0x0B1E3F)),
    mode = mode,
)

/** Messages of one sender this close together form a run: one time under the last of them. */
private const val RUN_MILLIS = 2 * 60_000L

/**
 * The messages app's screen: the conversations, and one of them open. Until it may read the
 * messages it explains why it needs them.
 */
class MessagesView(val model: MessagesModel, val themes: Themes = messagesThemes()) : View() {
    override fun render(): Element = surface(themes) {
        col(); bg(theme.palette.window)
        navHost(model.nav) { screen ->
            when (screen) {
                MessagesScreen.Conversations -> conversationsScreen()
                is MessagesScreen.Thread -> model.conversationOf(screen.id)?.let { conversationScreen(it) }
                MessagesScreen.BecomeDefault -> becomeDefaultScreen()
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // The conversations
    // -----------------------------------------------------------------------------------------

    private fun Div.conversationsScreen() {
        div {
            row(); itemsCenter(); h(56.px); px(20.px); flexNone()
            text("Messages") { size(22.px); weight(FontWeight.SemiBold) }
        }
        accessGate(
            model.access,
            title = "Your messages",
            why = "The app shows your SMS and MMS conversations, with the names from your contacts. " +
                "Nothing leaves the phone.",
            icon = AppIcons.Chat,
        ) {
            if (model.role.held == false) {
                div {
                    id("not-default")
                    row(); itemsCenter(); gap(12.px); mx(16.px); mb(8.px); pl(16.px); pr(6.px); py(6.px); rounded(14.px); bg(theme.palette.surface)
                    text("New messages go to another app.") { flex1(); size(13.px); color(theme.palette.textMuted) }
                    button("Change", ButtonVariant.Ghost) { id("become-default-banner"); onClick { model.showBecomeDefault() } }
                }
            }
            conversationList()
        }
    }

    private fun Div.conversationList() {
        val conversations = model.conversations
        if (model.loaded && conversations.isEmpty()) {
            div {
                col(); flex1(); center()
                text("No messages yet.") { color(theme.palette.textMuted) }
            }
            return
        }
        list(count = conversations.size, key = { conversations[it].id }, estimatedHeight = 76.px,
            block = { id("conversations"); flex1() }) { index ->
            conversationRow(conversations[index])
        }
    }

    private fun Div.conversationRow(conversation: Conversation) {
        val palette = theme.palette
        val unread = conversation.unread > 0
        id("conversation-${conversation.id}")
        row(); itemsCenter(); gap(14.px); h(76.px); px(16.px); cursorPointer()
        active { bg(palette.surfacePressed) }
        onClick { model.openConversation(conversation) }
        portrait(conversation, 48.px)
        div {
            col(); flex1(); minW(0.px); gap(3.px)
            text(conversation.title) {
                size(16.px); ellipsis()
                if (unread) weight(FontWeight.SemiBold)
            }
            text(conversation.snippet.ifEmpty { "Chat message" }) {
                size(14.px); ellipsis()
                if (unread) color(palette.text) else color(palette.textMuted)
            }
        }
        div {
            col(); itemsEnd(); gap(6.px); flexNone()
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
        div {
            row(); itemsCenter(); gap(10.px); h(60.px); px(8.px); flexNone()
            borderB(1.px); borderColor(palette.border)
            div {
                id("back"); w(44.px); h(44.px); row(); center(); roundedFull(); cursorPointer()
                active { bg(palette.surfacePressed) }
                onClick { model.close() }
                icon(AppIcons.Back) { size(22.px); stroke(2f) }
            }
            portrait(conversation, 36.px)
            div {
                col(); flex1(); minW(0.px)
                text(conversation.title) { size(17.px); weight(FontWeight.SemiBold); ellipsis() }
                if (!conversation.group && conversation.people.first().name != null) {
                    text(conversation.people.first().formatted) { size(12.px); color(palette.textMuted); ellipsis() }
                }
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
        list(count = rows.size, key = { rows[it].let { row -> if (row is Message) row.id else "day-$row" } },
            estimatedHeight = 56.px, block = { id("messages"); flex1(); py(8.px); stickToBottom() }) { index ->
            when (val row = rows[index]) {
                is Message -> {
                    val next = rows.getOrNull(index + 1) as? Message
                    val previous = rows.getOrNull(index - 1) as? Message
                    bubble(row, conversation, firstOfRun = !sameRun(previous, row), lastOfRun = !sameRun(row, next))
                }
                else -> div {
                    row(); justifyCenter(); pt(16.px); pb(8.px)
                    text(dayLabel(row as Long)) { size(12.px); weight(FontWeight.SemiBold); color(palette.textMuted) }
                }
            }
        }
        // The list says something came later, but it is not here: an RCS chat.
        val last = messages.lastOrNull()
        if (last != null && conversation.at > last.at + 60_000L) {
            div {
                id("rcs-note"); row(); gap(10.px); mx(16.px); mb(8.px); p(12.px); rounded(12.px); bg(palette.surface); flexNone()
                icon(AppIcons.Chat) { size(18.px); stroke(2f); color(palette.textMuted); flexNone() }
                text("Later messages here were chat messages (RCS). Only the phone's own messages app can show them.") {
                    flex1(); size(13.px); color(palette.textMuted)
                }
            }
        }
        replyBar()
    }

    // Writing comes with S3; until then the bar says where the app stands.
    private fun Div.replyBar() {
        val palette = theme.palette
        div {
            id("reply-bar")
            row(); itemsCenter(); gap(12.px); px(20.px); py(12.px); flexNone(); borderT(1.px); borderColor(palette.border)
            if (model.role.held == true) {
                text("Writing messages comes in the next version.") {
                    flex1(); size(13.px); color(palette.textMuted); textCenter()
                }
            } else {
                text("To reply, make kpui your messages app.") { flex1(); size(13.px); color(palette.textMuted) }
                button("Learn more", ButtonVariant.Ghost) { id("become-default-more"); onClick { model.showBecomeDefault() } }
            }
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
            text("Make kpui your messages app") { size(24.px); weight(FontWeight.SemiBold) }
            val held = model.role.held == true
            for ((title, body) in listOf(
                "New messages come here" to
                    "kpui receives your SMS and MMS and stores them on the phone, where every messages app finds them.",
                "Chat messages (RCS) stop" to
                    "Only the phone's own messages app can use chat. While kpui is the default, the phone sends and " +
                    "receives SMS and MMS, and people who wrote to you in chat get SMS from you.",
                "Not everything is there yet" to
                    "Picture messages are announced but not fetched yet, and writing comes in the next version.",
                "You can switch back" to
                    "In the phone's settings, under default apps, choose another SMS app. Your messages stay where they are.",
            )) {
                div {
                    col(); gap(4.px)
                    text(title) { size(16.px); weight(FontWeight.SemiBold) }
                    text(body) { size(14.px); color(palette.textMuted) }
                }
            }
            if (held) {
                div {
                    id("default-held"); row(); itemsCenter(); gap(10.px); mt(6.px)
                    icon(AppIcons.Check) { size(20.px); stroke(2f); color(palette.accent) }
                    text("kpui is your messages app.") { size(15.px) }
                }
            } else {
                button("Make default", ButtonVariant.Primary, enabled = !model.role.asking) {
                    id("become-default-button"); mt(6.px); selfStart(); onClick { model.becomeDefault() }
                }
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
        val from = message.from
        if (conversation.group && !message.outgoing && from != null && firstOfRun) {
            text(from.shown) { size(12.px); color(palette.textMuted); pl(12.px); pb(2.px) }
        }
        div {
            id(message.id)
            col(); gap(6.px); maxW(Fraction(0.78f)); rounded(18.px)
            val hasText = message.text.isNotBlank()
            if (hasText) p(10.px, 14.px) else p(4.px)
            if (message.outgoing) bg(palette.accent) else bg(palette.surface)
            for (part in message.parts) {
                when (part) {
                    is MessagePart.Text -> if (part.text.isNotBlank()) text(part.text) {
                        size(15.px)
                        if (message.outgoing) color(palette.onAccent)
                    }
                    is MessagePart.Picture -> picture(part)
                    is MessagePart.NotFetched -> notFetched(part, message.outgoing)
                    is MessagePart.File -> div {
                        row(); itemsCenter(); gap(8.px)
                        icon(AppIcons.Attach) { size(18.px); stroke(2f) }
                        text(part.name.ifEmpty { part.kind }) { size(14.px); ellipsis() }
                    }
                }
            }
        }
        if (lastOfRun || message.delivery == Delivery.Failed) {
            val status = when {
                message.delivery == Delivery.Failed -> "Not sent"
                message.delivery == Delivery.Sending -> "Sending…"
                message.mms -> "${model.dates.time(message.at)} · MMS"
                else -> model.dates.time(message.at)
            }
            text(status) {
                size(11.px); pt(3.px); px(6.px)
                color(if (message.delivery == Delivery.Failed) palette.danger else palette.textMuted)
            }
        }
    }

    /** An MMS the network announced: what it is and how big, until S4 fetches it. */
    private fun ParentElement.notFetched(part: MessagePart.NotFetched, outgoing: Boolean) {
        div {
            row(); itemsCenter(); gap(10.px); p(8.px, 10.px)
            icon(AppIcons.Photo) { size(22.px); stroke(2f); flexNone(); if (outgoing) color(theme.palette.onAccent) }
            div {
                col(); gap(2.px)
                val size = if (part.size > 0) " · ${(part.size + 1023) / 1024} KB" else ""
                text("Picture message$size") { size(15.px); if (outgoing) color(theme.palette.onAccent) }
                text("Not fetched yet") { size(12.px); color(theme.palette.textMuted) }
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
        if (image != null) {
            img(image) { w(width.px); h(height.px); rounded(14.px) }
        } else {
            div { w(width.px); h(height.px); rounded(14.px); bg(theme.palette.surfacePressed) }
        }
    }
}
