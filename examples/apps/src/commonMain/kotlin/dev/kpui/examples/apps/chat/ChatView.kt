package dev.kpui.examples.apps.chat

import dev.kpui.*
import dev.kpui.examples.apps.AppThemes
import dev.kpui.examples.apps.FeedbackButton
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.avatar
import dev.kpui.examples.apps.awayWhileTyping

/** The colours of the chat app, for light and dark. The rest comes from [theme]. */
private class ChatColors(
    val panel: Color,
    val bar: Color,
    val wallpaper: Color,
    val pattern: Color,
    val outgoing: Color,
    val incoming: Color,
    val selectedRow: Color,
    val hoverRow: Color,
    val read: Color,
    val day: Color,
    /** The time and the ticks on an outgoing bubble, readable on [outgoing] (4.5:1 or more). */
    val outgoingMeta: Color,
) {
    companion object {
        val Light = ChatColors(
            panel = rgb(0xFFFFFF), bar = rgb(0xF2F3F5), wallpaper = rgb(0xECE6DC), pattern = rgb(0xDDD5C8),
            outgoing = rgb(0xD6F5CF), incoming = rgb(0xFFFFFF), selectedRow = rgb(0xEBEDEF), hoverRow = rgb(0xF5F6F7),
            read = rgb(0x1869AA), day = rgb(0xFFFFFF), outgoingMeta = rgb(0x4A6352),
        )
        val Dark = ChatColors(
            panel = rgb(0x121A20), bar = rgb(0x1E2A31), wallpaper = rgb(0x0C1317), pattern = rgb(0x141D22),
            outgoing = rgb(0x0B5A4A), incoming = rgb(0x1E2A31), selectedRow = rgb(0x26343C), hoverRow = rgb(0x1A252B),
            read = rgb(0x7FD4FF), day = rgb(0x1E2A31), outgoingMeta = rgb(0x9FE0CE),
        )
    }
}

/**
 * The chat app's light and dark theme, with its calm green accent, starting in [mode]. The green
 * is darker on light pages and lighter on dark ones, with white or near-black on it, so that
 * both the accent as text and the text on it reach 4.5:1 (docs/DESIGN-STANDARDS.md).
 */
fun chatThemes(mode: ThemeMode = ThemeMode.System): Themes = AppThemes(
    light = Theme.light().withAccent(rgb(0x0C7D5E), onAccent = Color.White),
    dark = Theme.dark().withAccent(rgb(0x23C498), onAccent = rgb(0x06231B)),
    mode = mode,
)

/**
 * A messenger in the style of the well-known desktop and phone apps: a list of chats with
 * search and unread counts, and a conversation with bubbles, ticks and a composer.
 *
 * In a compact window (a phone held upright) it shows the list or the conversation, not both.
 */
class ChatView(
    val model: ChatModel = ChatModel(),
    /** The app's look, which it brings into whatever window shows it. */
    val themes: Themes = chatThemes(),
) : View() {
    // Wishes and bugs, as an issue of the project (Feedback.kt).
    private val feedback = FeedbackButton("Chat")

    /** A phone's layout; asked in `render`, so the view renders again when the window crosses a breakpoint. */
    private val compact: Boolean get() = windowSizeClass() == SizeClass.Compact

    /** The open conversation's messages, so that sending can scroll to the new message. */
    private val messages = ScrollHandle()

    override fun render(): Element = surface(themes) {
        val colors = if (theme.isDark) ChatColors.Dark else ChatColors.Light
        row()
        bg(colors.panel)
        val open = model.selected ?: if (compact) null else model.chats.firstOrNull()
        // On a phone back closes the conversation, and only then the app.
        if (compact && open != null) onBack { model.closeChat() }
        if (compact) {
            if (open == null) chatList(colors, null) { flex1() } else conversation(colors, open)
        } else {
            chatList(colors, open?.id) { w(Fraction(0.34f)); minW(300.px); maxW(420.px); borderR(1.px); borderColor(theme.palette.border) }
            if (open != null) conversation(colors, open) else div { flex1(); bg(colors.wallpaper) }
        }
    }

    // -----------------------------------------------------------------------------------------
    // The list
    // -----------------------------------------------------------------------------------------

    private fun ParentElement.chatList(colors: ChatColors, selected: Int?, sizing: Div.() -> Unit) = div {
        col(); flexNone()
        sizing()
        bg(colors.panel)
        div {
            row(); itemsCenter(); gap(12.px); h(HEADER_HEIGHT.px); p(0.px, 16.px); flexNone()
            bg(colors.bar)
            text("Chats") { size(20.px); weight(FontWeight.Bold) }
            spacer()
            child(feedback)
            iconButton(AppIcons.Chat, "New chat", stroke = true) {}
            iconButton(AppIcons.MoreVertical, "More", stroke = false) {}
        }
        div {
            row(); itemsCenter(); h(SEARCH_HEIGHT.px); p(0.px, 12.px); flexNone()
            // A pill with the field inside it: the icon says what it is, the cross empties it.
            div {
                row(); itemsCenter(); gap(8.px); flex1(); h(36.px); px(12.px); roundedFull(); bg(colors.bar)
                icon(AppIcons.Search) { size(18.px); stroke(2f); flexNone(); color(theme.palette.textMuted) }
                textField(model.search, placeholder = "Search or start a new chat", style = {
                    includeComposition(); flex1(); minW(0.px); h(36.px); px(0.px)
                    bg(Color.Transparent); borderColor(Color.Transparent)
                }) { model.search = it }
                if (model.search.isNotEmpty()) {
                    add(dev.kpui.iconButton(AppIcons.Close, "Clear search", filled = false) {
                        id("clear-search")
                        size(28.px); p(6.px); flexNone(); keepFocus(); textColor(theme.palette.textMuted)
                        onClick { model.search = "" }
                    })
                }
            }
        }
        div {
            col(); flex1(); overflowYScroll()
            val chats = model.visibleChats
            if (chats.isEmpty()) {
                div { p(24.px); justifyCenter(); row(); caption(if (model.search.isBlank()) "No chats yet." else "No chats match “${model.search.trim()}”.") }
            }
            for ((index, chat) in chats.withIndex()) {
                // No line under the last row, nor at either edge of the chosen one, whose own
                // colour already sets it apart.
                val next = chats.getOrNull(index + 1)
                val divider = next != null && chat.id != selected && next.id != selected
                chatRow(colors, chat, chat.id == selected, divider)
            }
        }
    }

    private fun ParentElement.chatRow(colors: ChatColors, chat: Chat, selected: Boolean, divider: Boolean) = div {
        id("chat-${chat.id}")
        row(); itemsCenter(); gap(12.px); h(ROW_HEIGHT.px); p(0.px, 14.px); flexNone()
        cursorPointer()
        if (selected) bg(colors.selectedRow) else hover { bg(colors.hoverRow) }
        onClick { model.select(chat.id) }
        avatar(chat.name, chat.hue, 48.px)
        div {
            col(); flex1(); minW(0.px); gap(3.px); py(12.px); h(Fraction(1f))
            if (divider) { borderB(1.px); borderColor(theme.palette.border.withAlpha(0.5f)) }
            div {
                row(); itemsCenter(); gap(8.px)
                text(chat.name) { flex1(); ellipsis(); weight(FontWeight.Medium); size(15.px) }
                val last = chat.last
                if (last != null) {
                    caption(last.time) { if (chat.unread > 0) color(theme.palette.accent) }
                }
            }
            div {
                row(); itemsCenter(); gap(6.px)
                val last = chat.last
                when {
                    chat.typing -> text("typing…") { flex1(); size(13.px); color(theme.palette.accent) }
                    last != null -> {
                        if (last.mine) ticks(last, colors)
                        caption(last.text) { flex1(); ellipsis(); size(13.px) }
                    }
                    else -> spacer()
                }
                if (chat.unread > 0) {
                    div {
                        row(); center(); h(20.px); minW(20.px); p(0.px, 6.px); roundedFull(); flexNone()
                        bg(if (chat.muted) theme.palette.textMuted else theme.palette.accent)
                        text("${chat.unread}") { size(11.px); weight(FontWeight.SemiBold); color(theme.palette.onAccent) }
                    }
                }
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // The conversation
    // -----------------------------------------------------------------------------------------

    private fun ParentElement.conversation(colors: ChatColors, chat: Chat) = div {
        col(); flex1(); minW(0.px)
        div {
            row(); itemsCenter(); gap(12.px); h(HEADER_HEIGHT.px); p(0.px, 16.px); flexNone(); awayWhileTyping()
            bg(colors.bar)
            if (compact) iconButton(AppIcons.Back, "Back", stroke = true, key = "back") { model.closeChat() }
            avatar(chat.name, chat.hue, 40.px)
            div {
                col(); flex1(); minW(0.px)
                text(chat.name) { weight(FontWeight.Medium); ellipsis() }
                val status = when {
                    chat.typing -> "typing…"
                    chat.group -> "tap here for group info"
                    else -> "online"
                }
                caption(status) { ellipsis(); if (chat.typing) color(theme.palette.accent) }
            }
            iconButton(AppIcons.Search, "Search", stroke = true) {}
            iconButton(AppIcons.MoreVertical, "More", stroke = false) {}
        }
        div {
            flex1(); relative(); minW(0.px)
            bg(colors.wallpaper)
            wallpaper(colors)
            div {
                // Its own scroll position per chat; a new one starts at the newest message, and
                // the list stays there as messages arrive or the soft keyboard opens.
                id("messages-${chat.id}")
                absolute(); inset(0.px); overflowYScroll(); stickToBottom(); trackScroll(messages)
                col(); gap(2.px); p(12.px, if (compact) 10.px else 48.px)
                // Pushes a short conversation to the bottom, where messages arrive.
                spacer()
                var day: String? = null
                var previousMine: Boolean? = null
                for (message in chat.messages) {
                    if (message.day != day) {
                        day = message.day
                        previousMine = null
                        daySeparator(colors, message.day)
                    }
                    bubble(colors, message, first = message.mine != previousMine)
                    previousMine = message.mine
                }
            }
        }
        composer(colors, chat)
    }

    /** A sparse pattern of dots, so the background reads as wallpaper rather than a flat panel. */
    private fun Div.wallpaper(colors: ChatColors) {
        // Small and faint: a texture, not a pattern that competes with the bubbles.
        val dot = colors.pattern.withAlpha(if (theme.isDark) 0.70f else 0.85f)
        canvas({ absolute(); inset(0.px) }) {
            val step = 28f
            var row = 0
            var y = 10f
            while (y < height) {
                var x = if (row % 2 == 0) 10f else 10f + step / 2f
                while (x < width) {
                    quad(dev.kpui.Rect(x, y, 2.4f, 2.4f), dot, radius = 1.2f)
                    x += step
                }
                y += step / 2f
                row++
            }
        }
    }

    private fun ParentElement.daySeparator(colors: ChatColors, day: String) = div {
        row(); justifyCenter(); py(8.px); flexNone()
        div {
            p(5.px, 12.px); rounded(8.px); bg(colors.day); shadowSm()
            // In the dark the shadow vanishes into the wallpaper; a faint edge keeps the label apart.
            if (theme.isDark) border(1.px, Color.White.withAlpha(0.06f))
            caption(day.uppercase()) { size(11.px); weight(FontWeight.Medium) }
        }
    }

    private fun ParentElement.bubble(colors: ChatColors, message: Message, first: Boolean) = div {
        id(message.id)
        row(); flexNone()
        if (message.mine) justifyEnd()
        if (first) mt(6.px)
        // A short single line keeps its time beside it instead of on a line of its own.
        val short = '\n' !in message.text && message.text.length <= 28
        div {
            if (short) { row(); itemsEnd(); gap(8.px) } else { col(); gap(2.px) }
            maxW(Fraction(if (compact) 0.82f else 0.65f)); p(6.px, 9.px)
            // The first bubble of a run points at its sender with a nearly square corner.
            when {
                first && message.mine -> rounded(10.px, 2.px, 10.px, 10.px)
                first -> rounded(2.px, 10.px, 10.px, 10.px)
                else -> rounded(10.px)
            }
            shadowSm()
            bg(if (message.mine) colors.outgoing else colors.incoming)
            text(message.text) { size(14.5f.px) }
            div {
                row(); itemsCenter(); justifyEnd(); gap(3.px); flexNone()
                caption(message.time) { size(11.px); if (message.mine) color(colors.outgoingMeta) }
                if (message.mine) ticks(message, colors, unread = colors.outgoingMeta)
            }
        }
    }

    /** One tick when sent, two coloured ones once read; [unread] is the colour of the first. */
    private fun ParentElement.ticks(message: Message, colors: ChatColors, unread: Color = theme.palette.textMuted) {
        icon(if (message.read) AppIcons.DoubleCheck else AppIcons.Check) {
            size(16.px); stroke(2f); flexNone()
            color(if (message.read) colors.read else unread)
        }
    }

    private fun ParentElement.composer(colors: ChatColors, chat: Chat) = div {
        row(); itemsEnd(); gap(8.px); p(8.px, 12.px); flexNone()
        bg(colors.bar)
        val draft = model.draft(chat.id)
        if (!compact) iconButton(AppIcons.Smile, "Emoji", stroke = true) {}
        iconButton(AppIcons.Attach, "Attach", stroke = true) {}
        textField(draft, placeholder = "Type a message", style = {
            id("composer-${chat.id}")
            flex1(); h(40.px); rounded(20.px); px(14.px)
            bg(if (theme.isDark) colors.incoming.lighten(0.04f) else Color.White)
            borderColor(Color.Transparent)
            onSubmit { send(chat.id) }
        }) { model.setDraft(chat.id, it) }
        div {
            id("send")
            size(40.px); roundedFull(); row(); center(); flexNone(); cursorPointer()
            bg(theme.palette.accent)
            // Towards more contrast with the page: darker on a light one, lighter on a dark one.
            hover { bg(if (theme.isDark) theme.palette.accent.lighten(0.1f) else theme.palette.accent.darken(0.1f)) }
            onClick { send(chat.id) }
            icon(AppIcons.Send) { size(20.px); color(theme.palette.onAccent) }
        }
    }

    /** Sends the draft and shows it, even when the conversation was scrolled up. */
    private fun send(chatId: Int) {
        model.send(chatId)
        messages.scrollToBottom()
    }

    // -----------------------------------------------------------------------------------------

    /** A round button with an icon; [key] names it for tests, as it has no label to find it by. */
    // The components' icon button, 40 pixels with a 22 pixel icon in the muted colour.
    private fun ParentElement.iconButton(path: String, label: String, stroke: Boolean, key: String? = null, action: () -> Unit): Div =
        add(dev.kpui.iconButton(path, label, filled = !stroke) {
            if (key != null) id(key)
            size(40.px); p(9.px); keepFocus(); textColor(theme.palette.textMuted)
            onClick { action() }
        })

    private companion object {
        const val HEADER_HEIGHT = 60
        const val SEARCH_HEIGHT = 52
        const val ROW_HEIGHT = 72
    }
}
