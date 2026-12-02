package dev.kpui.examples.apps.chat

import dev.kpui.Color
import dev.kpui.Div
import dev.kpui.Element
import dev.kpui.FontWeight
import dev.kpui.Fraction
import dev.kpui.ParentElement
import dev.kpui.ScrollHandle
import dev.kpui.SizeClass
import dev.kpui.View
import dev.kpui.absolute
import dev.kpui.bg
import dev.kpui.borderB
import dev.kpui.borderColor
import dev.kpui.borderR
import dev.kpui.canvas
import dev.kpui.center
import dev.kpui.col
import dev.kpui.components.Theme
import dev.kpui.components.ThemeMode
import dev.kpui.components.Themes
import dev.kpui.components.caption
import dev.kpui.components.surface
import dev.kpui.components.textField
import dev.kpui.components.theme
import dev.kpui.cursorPointer
import dev.kpui.div
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.avatar
import dev.kpui.flex1
import dev.kpui.flexNone
import dev.kpui.gap
import dev.kpui.h
import dev.kpui.icon
import dev.kpui.inset
import dev.kpui.itemsCenter
import dev.kpui.itemsEnd
import dev.kpui.justifyBetween
import dev.kpui.justifyCenter
import dev.kpui.justifyEnd
import dev.kpui.maxW
import dev.kpui.minW
import dev.kpui.mt
import dev.kpui.overflowYScroll
import dev.kpui.p
import dev.kpui.px
import dev.kpui.py
import dev.kpui.relative
import dev.kpui.rgb
import dev.kpui.rounded
import dev.kpui.roundedFull
import dev.kpui.row
import dev.kpui.shadowSm
import dev.kpui.size
import dev.kpui.spacer
import dev.kpui.text
import dev.kpui.w
import dev.kpui.windowSizeClass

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
) {
    companion object {
        val Light = ChatColors(
            panel = rgb(0xFFFFFF), bar = rgb(0xF2F3F5), wallpaper = rgb(0xECE6DC), pattern = rgb(0xDDD5C8),
            outgoing = rgb(0xD6F5CF), incoming = rgb(0xFFFFFF), selectedRow = rgb(0xEBEDEF), hoverRow = rgb(0xF5F6F7),
            read = rgb(0x3B9AE1), day = rgb(0xFFFFFF),
        )
        val Dark = ChatColors(
            panel = rgb(0x121A20), bar = rgb(0x1E2A31), wallpaper = rgb(0x0C1317), pattern = rgb(0x141D22),
            outgoing = rgb(0x0B5A4A), incoming = rgb(0x1E2A31), selectedRow = rgb(0x26343C), hoverRow = rgb(0x1A252B),
            read = rgb(0x5AB8F0), day = rgb(0x1E2A31),
        )
    }
}

/** The accent of the chat app: a calm green. */
private val chatAccent = rgb(0x12A37C)

/** The chat app's light and dark theme, with its accent, starting in [mode]. */
fun chatThemes(mode: ThemeMode = ThemeMode.System): Themes = Themes(
    light = Theme.light().withAccent(chatAccent),
    dark = Theme.dark().withAccent(chatAccent, onAccent = Color.White),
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
            iconButton(AppIcons.Chat, stroke = true) {}
            iconButton(AppIcons.MoreVertical, stroke = false) {}
        }
        div {
            row(); itemsCenter(); h(SEARCH_HEIGHT.px); p(0.px, 12.px); flexNone()
            textField(model.search, placeholder = "Search or start a new chat", style = {
                flex1(); h(36.px); roundedFull(); bg(colors.bar); borderColor(Color.Transparent)
            }) { model.search = it }
        }
        div {
            col(); flex1(); overflowYScroll()
            val chats = model.visibleChats
            if (chats.isEmpty()) {
                div { p(24.px); justifyCenter(); row(); caption("No chats match “${model.search.trim()}”.") }
            }
            for (chat in chats) chatRow(colors, chat, chat.id == selected)
        }
    }

    private fun ParentElement.chatRow(colors: ChatColors, chat: Chat, selected: Boolean) = div {
        id("chat-${chat.id}")
        row(); itemsCenter(); gap(12.px); h(ROW_HEIGHT.px); p(0.px, 14.px); flexNone()
        cursorPointer()
        if (selected) bg(colors.selectedRow) else hover { bg(colors.hoverRow) }
        onClick { model.select(chat.id) }
        avatar(chat.name, chat.hue, 48.px)
        div {
            col(); flex1(); minW(0.px); gap(3.px); py(12.px); h(Fraction(1f))
            borderB(1.px); borderColor(theme.palette.border.withAlpha(0.5f))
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
            row(); itemsCenter(); gap(12.px); h(HEADER_HEIGHT.px); p(0.px, 16.px); flexNone()
            bg(colors.bar)
            if (compact) iconButton(AppIcons.Back, stroke = true, key = "back") { model.closeChat() }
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
            iconButton(AppIcons.Search, stroke = true) {}
            iconButton(AppIcons.MoreVertical, stroke = false) {}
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
        val dot = colors.pattern
        canvas({ absolute(); inset(0.px) }) {
            val step = 28f
            var row = 0
            var y = 10f
            while (y < height) {
                var x = if (row % 2 == 0) 10f else 10f + step / 2f
                while (x < width) {
                    quad(dev.kpui.Rect(x, y, 3f, 3f), dot, radius = 1.5f)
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
            caption(day.uppercase()) { size(11.px); weight(FontWeight.Medium) }
        }
    }

    private fun ParentElement.bubble(colors: ChatColors, message: Message, first: Boolean) = div {
        id(message.id)
        row(); flexNone()
        if (message.mine) justifyEnd()
        if (first) mt(6.px)
        div {
            col(); maxW(Fraction(if (compact) 0.82f else 0.65f)); p(6.px, 9.px); gap(2.px)
            rounded(8.px); shadowSm()
            bg(if (message.mine) colors.outgoing else colors.incoming)
            text(message.text) { size(14.5f.px) }
            div {
                row(); itemsCenter(); justifyEnd(); gap(3.px)
                caption(message.time) { size(11.px) }
                if (message.mine) ticks(message, colors)
            }
        }
    }

    /** One tick when sent, two coloured ones once read. */
    private fun ParentElement.ticks(message: Message, colors: ChatColors) {
        val muted = theme.palette.textMuted
        icon(if (message.read) AppIcons.DoubleCheck else AppIcons.Check) {
            size(16.px); stroke(2f); flexNone()
            color(if (message.read) colors.read else muted)
        }
    }

    private fun ParentElement.composer(colors: ChatColors, chat: Chat) = div {
        row(); itemsEnd(); gap(8.px); p(8.px, 12.px); flexNone()
        bg(colors.bar)
        val draft = model.draft(chat.id)
        if (!compact) iconButton(AppIcons.Smile, stroke = true) {}
        iconButton(AppIcons.Attach, stroke = true) {}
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
            hover { bg(theme.palette.accent.darken(0.1f)) }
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
    private fun ParentElement.iconButton(path: String, stroke: Boolean, key: String? = null, action: () -> Unit) = div {
        if (key != null) id(key)
        size(40.px); roundedFull(); row(); center(); flexNone(); cursorPointer()
        hover { bg(theme.palette.surfaceHover) }
        active { bg(theme.palette.surfacePressed) }
        onClick { action() }
        val muted = theme.palette.textMuted
        icon(path) { size(22.px); color(muted); if (stroke) stroke(1.8f) }
    }

    private companion object {
        const val HEADER_HEIGHT = 60
        const val SEARCH_HEIGHT = 52
        const val ROW_HEIGHT = 72
    }
}
