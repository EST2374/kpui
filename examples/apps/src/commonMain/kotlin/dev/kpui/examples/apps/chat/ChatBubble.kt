package dev.kpui.examples.apps.chat

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons

/** What a bubble does when it is touched; one without them is a picture of itself, as in the menu on it. */
internal class BubbleActions(
    /** A long press or a right click, with where the bubble is in the window. */
    val menu: (Message, Rect) -> Unit,
    /** A tap on a quote, which leads to the message it quotes. */
    val jump: (String, Window) -> Unit,
    /** A tap on a picture. */
    val view: (Message) -> Unit,
    /** A tap on a file. */
    val save: (Message, Window) -> Unit,
    /** A tap on what is on its way: it is not to be sent after all. */
    val stop: (Message) -> Unit,
    /** Whether there is no network, so nothing is under way. */
    val offline: Boolean = false,
    /** The words a search looks for, marked in the text. */
    val marks: String = "",
    /** The message a jump led to. */
    val found: String? = null,
)

/**
 * One message as a bubble, cut by [bubbleCorners]: the [first] of a run points at who wrote it.
 * The time stands at the end of the last line
 * where it fits, and below it where it does not.
 */
internal fun ParentElement.bubble(model: ChatModel, chat: Chat, message: Message, first: Boolean, actions: BubbleActions?): Div = div {
    val palette = theme.palette
    val colors = ChatColors.of(theme)
    val mine = message.mine
    val meta = if (mine) colors.mineMeta else palette.textMuted
    id(message.id)
    relative(); col(); minW(0.px)
    bubbleCorners(mine, first, BUBBLE_ROUND.toFloat())
    bg(if (mine) colors.mine else palette.surface)
    if (actions != null) {
        if (actions.found == message.id) shadow(palette.accent, blur = 0.px, spread = 2.px)
        if (!message.deleted && !message.unreadable) {
            onLongPress { actions.menu(message, it.bounds) }
            onContextMenu { actions.menu(message, it.bounds) }
        }
    }
    if (message.deleted || message.unreadable) {
        div {
            row(); itemsCenter(); gap(8.px); py(8.px); px(PAD.px)
            icon(if (message.deleted) AppIcons.Declined else AppIcons.Lock) { size(16.px); stroke(1.8f); flexNone(); color(meta) }
            text(message.summary) { size(15.px); color(meta); italic() }
            if (message.unreadable && model.locked != null) {
                cursorPointer(); role(Role.Button); focusable()
                onClick { model.showUnlocking() }
                text("Unlock") { size(15.px); weight(FontWeight.Medium); color(palette.accent); flexNone() }
            }
            text(model.dates.time(message.at)) { size(11.px); color(meta); flexNone() }
        }
        return@div
    }
    val head = chat.group && !mine && first && message.sender != null
    if (head || message.forwarded) {
        div {
            col(); px(PAD.px); pt(8.px)
            if (head) text(message.sender.firstName) { size(13.px); weight(FontWeight.Medium); color(colors.name(message.sender.hue)) }
            if (message.forwarded) {
                div {
                    row(); itemsCenter(); gap(5.px)
                    icon(ChatIcons.Forward) { size(13.px); stroke(1.8f); flexNone(); color(meta) }
                    text("Forwarded") { size(12.px); color(meta) }
                }
            }
        }
    }
    val quoted = message.replyTo?.let { id -> chat.messages.firstOrNull { it.id == id } }
    if (quoted != null) quote(chat, quoted, if (mine) colors.mineQuote else colors.theirsQuote, actions)
    val time = model.dates.time(message.at)
    val headed = head || message.forwarded || quoted != null
    when {
        message.picture != null -> pictureBody(message, time, PICTURE_WIDTH * 0.6f, message.picture.label, meta, headed, first, actions) {
            canvas({ absolute(); inset(0.px) }) { paint(message.picture) }
        }
        // Before the files: its sound is one.
        message.voice != null -> voiceBody(model, message, time, message.voice, meta, headed, colors, actions != null)
        message.file?.kind == ChatFile.Kind.Picture -> pictureBody(message, time, heightOf(message.file), "Picture", meta, headed, first, actions) {
            chatPicture(model, model.picture(chat.id, message, whole = false))
        }
        message.file?.still == true -> pictureBody(message, time, heightOf(message.file), "Video", meta, headed, first, actions, video = message.file, saves = model.saves) {
            val picture = model.picture(chat.id, message, whole = false)
            chatPicture(model, picture)
            // Not over the ring of one on its way, nor over the words that say the picture is not here.
            if (!message.uploads && !Kpui.images.hasFailed(picture.key)) div {
                absolute(); inset(0.px); center()
                div {
                    size(52.px); roundedFull(); row(); center(); bg(rgba(0, 0, 0, 0.55f))
                    icon(AppIcons.Play) { size(22.px); color(Color.White) }
                }
            }
        }
        message.file != null -> fileBody(model, message, message.file, time, meta, headed, actions)
        message.poll != null -> pollBody(model, chat, message, time, message.poll, meta, headed, actions != null)
        else -> div { textBody(message, time, meta, if (headed) 3f else 8f, actions?.marks.orEmpty()) }
    }
}

/** The message this one answers, small and above it. */
private fun Div.quote(chat: Chat, quoted: Message, fill: Color, actions: BubbleActions?) = div {
    id("quote"); col(); gap(1.px); mx(5.px); mt(5.px); px(10.px); py(7.px); inside(BUBBLE_ROUND - 5f); bg(fill)
    if (actions != null) {
        role(Role.Button); cursorPointer(); keepFocus()
        onClick { actions.jump(quoted.id, it.window) }
    }
    text(chat.author(quoted)) { size(13.px); weight(FontWeight.Medium); ellipsis() }
    text(quoted.summary) { size(13.px); ellipsis() }
}

/** Who wrote [message], as a quote names them. */
internal fun Chat.author(message: Message): String = when {
    message.mine -> "You"
    message.sender != null -> message.sender.firstName
    else -> firstName
}

/** The words, with the time at the end of their last line. */
private fun Div.textBody(message: Message, time: String, meta: Color, top: Float, marks: String) {
    relative(); px(PAD.px); pt(top.px); pb(8.px)
    text(message.text) {
        size(15.px); lineHeight(1.36f)
        if (marks.isNotEmpty()) {
            val mark = theme.palette.accent.withAlpha(0.28f)
            var at = message.text.indexOf(marks, ignoreCase = true)
            while (at >= 0) {
                span(at, at + marks.length) { bg(mark) }
                at = message.text.indexOf(marks, at + marks.length, ignoreCase = true)
            }
        }
        // Room for the time after the last word: a space where the line may break, and then
        // spaces that stay together. If they don't fit, they make the line the time stands on.
        append(" " + NO_BREAK.repeat(metaWidth(message, time)))
    }
    div { absolute(); right(PAD.px); bottom(7.px); time(message, time, meta) }
}

/** How many no-break spaces of the text are as wide as the time, the ticks and a gap before them. */
private fun metaWidth(message: Message, time: String): Int {
    val pixels = 8f + time.length * 6.4f + (if (message.edited) 38f else 0f) + (if (message.mine) 19f else 0f)
    return (pixels / 4.1f).toInt() + 1
}

/** The time, "Edited", and the ticks on the user's own messages. */
private fun Div.time(message: Message, time: String, meta: Color) {
    row(); itemsCenter(); gap(3.px); flexNone()
    text(if (message.edited) "Edited $time" else time) { size(11.px); color(meta) }
    if (message.mine) ticks(message, sent = meta, read = meta)
}

/** How high a picture of [file]'s shape is in a bubble. A very long or flat one is cut; a tap shows it whole. */
private fun heightOf(file: ChatFile): Float =
    if (file.width <= 0 || file.height <= 0) PICTURE_WIDTH * 0.75f else (PICTURE_WIDTH.toFloat() * file.height / file.width).coerceIn(PICTURE_WIDTH * 0.4f, PICTURE_WIDTH * 1.35f)

/** A picture from a file over the whole element, and its place while there is none. */
internal fun Div.chatPicture(model: ChatModel, picture: ChatPicture, fit: ObjectFit = ObjectFit.Cover) {
    if (Kpui.images.hasFailed(picture.key)) {
        // Large, there may be the small one below, which is better than none.
        if (picture.key.whole && Kpui.images.cached(picture.key.copy(whole = false)) != null) return
        div {
            id("picture-again"); absolute(); inset(0.px); col(); center(); gap(6.px); bg(theme.palette.text.withAlpha(0.06f))
            role(Role.Button); cursorPointer(); keepFocus()
            onClick { model.picturesAgain() }
            icon(AppIcons.Photo) { size(26.px); stroke(1.6f); color(theme.palette.textMuted) }
            text("Not here. Tap to try again.") { size(13.px); color(theme.palette.textMuted) }
        }
        return
    }
    img(picture) { absolute(); inset(0.px); fit(fit); bg(theme.palette.text.withAlpha(0.06f)) }
}

/** A picture, or the picture of a [video], which a tap saves as it does other files. */
private fun Div.pictureBody(
    message: Message, time: String, height: Float, label: String, meta: Color, headed: Boolean, first: Boolean, actions: BubbleActions?,
    video: ChatFile? = null, saves: Boolean = false, draw: Div.() -> Unit,
) {
    div {
        id(if (video == null) "picture" else "video"); relative(); m(4.px); w(PICTURE_WIDTH.px); maxW(Fraction(1f)); h(height.px); overflowHidden()
        bubbleCorners(message.mine, first || headed, BUBBLE_ROUND.toFloat(), inset = 4f)
        if (video == null) {
            role(Role.Image); label(label)
            if (actions != null) {
                cursorPointer(); keepFocus()
                onClick { actions.view(message) }
            }
        } else if (actions != null && saves && message.isOut) {
            role(Role.Button); label("Save ${video.name}, ${video.details}"); cursorPointer(); focusable(); keepFocus()
            active { opacity(0.7f) }
            onClick { actions.save(message, it.window) }
        } else {
            role(Role.Image); label("${video.name}, ${video.details}")
        }
        draw()
        if (message.uploads) div { absolute(); inset(0.px); center(); onItsWay(message, actions, 52f) }
        if (video != null) div {
            id("video-length"); absolute(); left(6.px); bottom(6.px); px(7.px); py(2.px); roundedFull(); bg(rgba(0, 0, 0, 0.55f))
            text(if (video.millis > 0) clock((video.millis / 1_000).toInt()) else video.details) { size(11.px); color(Color.White) }
        }
        if (message.text.isEmpty()) {
            div {
                absolute(); right(6.px); bottom(6.px); px(7.px); py(2.px); roundedFull(); bg(rgba(0, 0, 0, 0.55f))
                time(message, time, Color.White)
            }
        }
    }
    if (message.text.isNotEmpty()) div { w(PICTURE_WIDTH.px); maxW(Fraction(1f)); textBody(message, time, meta, 2f, actions?.marks.orEmpty()) }
}

/** Whether its file is on the way to the server, or waits for one. */
private val Message.uploads: Boolean get() = state == MessageState.Sending && file != null

/** In place of a file that is on its way, or over it: how much of it is there, around a cross that stops it. */
private fun Div.onItsWay(message: Message, actions: BubbleActions?, side: Float) = div {
    val palette = theme.palette
    id("stop-sending"); relative(); size(side.px); roundedFull(); row(); center(); flexNone(); bg(palette.surface)
    role(Role.Button); label("Stop sending ${message.file?.name}")
    if (actions != null) {
        cursorPointer(); focusable(); keepFocus()
        active { bg(palette.surface.mix(palette.text, 0.10f)) }
        onClick { actions.stop(message) }
    }
    // It turns while it is under way and nobody can say how far. Without a network nothing happens.
    val turns = message.progress == 0f && actions?.offline == false
    progressCircle(if (turns) null else message.progress ?: 0f, (side - 6f).px, 3.px) { absolute(); left(3.px); top(3.px) }
    icon(AppIcons.Close) { size((side * 0.36f).px); stroke(2.2f); color(palette.text) }
}

/** A file that is no picture: what it is, and a tap that saves it. */
private fun Div.fileBody(model: ChatModel, message: Message, file: ChatFile, time: String, meta: Color, headed: Boolean, actions: BubbleActions?) {
    val palette = theme.palette
    val wide = message.text.isNotEmpty()
    div {
        id("file"); row(); itemsCenter(); gap(12.px); w(PICTURE_WIDTH.px); maxW(Fraction(1f)); minH(44.px); pl(8.px); pr(PAD.px); pt(if (headed) 4.px else 8.px); pb(if (wide) 2.px else 8.px)
        val saves = actions != null && model.saves && message.isOut
        if (saves) {
            role(Role.Button); label("Save ${file.name}, ${file.details}"); cursorPointer(); focusable(); keepFocus()
            active { opacity(0.7f) }
            onClick { actions.save(message, it.window) }
        }
        if (message.uploads) onItsWay(message, actions, 44f)
        else div {
            size(44.px); inside(12f); row(); center(); flexNone(); bg(palette.accent)
            val sign = if (file.kind == ChatFile.Kind.Video) AppIcons.Play else if (file.kind == ChatFile.Kind.Sound) AppIcons.Volume else ChatIcons.File
            icon(sign) { size(20.px); if (file.kind != ChatFile.Kind.Video) stroke(1.8f); color(palette.onAccent) }
        }
        div {
            col(); flex1(); minW(0.px); gap(2.px)
            text(file.name) { size(15.px); ellipsis() }
            div {
                row(); itemsCenter(); gap(8.px)
                text(if (message.id in model.saving) "Saving…" else file.details) { size(12.px); color(meta); flex1(); ellipsis() }
                if (!wide) div { time(message, time, meta) }
            }
        }
    }
    if (wide) div { w(PICTURE_WIDTH.px); maxW(Fraction(1f)); textBody(message, time, meta, 2f, actions?.marks.orEmpty()) }
}

private fun Div.voiceBody(model: ChatModel, message: Message, time: String, voice: Voice, meta: Color, headed: Boolean, colors: ChatColors, live: Boolean) = div {
    row(); itemsCenter(); gap(10.px); pl(8.px); pr(PAD.px); pt(if (headed) 4.px else 8.px); pb(8.px)
    val palette = theme.palette
    val accent = palette.accent
    val loaded = model.voice.key == message.id
    val plays = loaded && model.voice.playing
    val failed = loaded && model.voice.failed
    val length = if (loaded && model.voice.duration > 0) model.voice.duration else voice.millis
    // Once it has played to its end it looks as before.
    val position = if (loaded && (plays || model.voice.position < length)) model.voice.position else 0L
    div {
        id("play"); size(44.px); roundedFull(); row(); center(); flexNone(); bg(accent)
        role(Role.Button); label(if (plays) "Stop" else "Play voice message, ${clock(voice.seconds)}")
        if (live) {
            cursorPointer(); focusable(); keepFocus()
            active { bg(accent.mix(palette.text, 0.16f)) }
            onClick { model.play(message) }
        }
        icon(if (plays) AppIcons.Pause else AppIcons.Play) { size(20.px); color(palette.onAccent) }
    }
    div {
        col(); gap(3.px)
        val wave = if (message.mine) colors.mineWave else colors.theirsWave
        val seed = message.id.fold(0) { sum, char -> sum * 10 + (char - '0') }
        // A sample has no sound that could say it, and of a real one it is never made up.
        val loudness = voice.loudness(WAVE_BARS) ?: List(WAVE_BARS) { if (message.file == null) loudness(seed, it) else 0.2f }
        div {
            id("wave"); w(WAVE_WIDTH.px); h(26.px)
            if (live) {
                role(Role.Slider); label("Position"); valueText(clock((position / 1_000).toInt())); cursorPointer(); keepFocus()
                fun seek(event: MouseEvent) = model.playFrom(message, event.localPosition.x / event.bounds.width)
                onMouseDown { if (it.button == MouseButton.Left) seek(it) else it.propagate() }
                onMouseMove { if (it.isDragging) seek(it) else it.propagate() }
            }
            canvas({ sizeFull() }) { waves(loudness, if (length > 0) position.toFloat() / length else 0f, accent, wave) }
        }
        div {
            row(); itemsCenter(); gap(8.px)
            val said = if (failed) "Can't be played" else clock(if (position > 0) (position / 1_000).toInt() else voice.seconds)
            text(said) { size(11.px); color(meta) }
            spacer()
            div { time(message, time, meta) }
        }
    }
}

/** A bar for each of [loudness], up to [done] of them in [heard] and the others in [rest]. */
internal fun PaintScope.waves(loudness: List<Float>, done: Float, heard: Color, rest: Color) {
    val step = width / loudness.size
    for ((i, loud) in loudness.withIndex()) {
        val bar = 4f + loud * (height - 4f)
        val x = step * i + step / 2f
        line(x, (height - bar) / 2f + 1f, x, (height + bar) / 2f - 1f, if (i < done * loudness.size) heard else rest, 2.4f)
    }
}

/** How loud a sample is at its bar [index], 0 to 1: made up, but the same for a message every time. */
private fun loudness(seed: Int, index: Int): Float {
    val noise = ((seed * 7919 + index * 104729) * 31 xor (index * 2654435)) ushr 3 and 0xFF
    // Louder in words and quieter between them.
    val word = if ((index + seed) % 9 < 6) 1f else 0.35f
    return (0.25f + 0.75f * noise / 255f) * word
}

private fun Div.pollBody(model: ChatModel, chat: Chat, message: Message, time: String, poll: Poll, meta: Color, headed: Boolean, live: Boolean) = div {
    val palette = theme.palette
    col(); w(PICTURE_WIDTH.px); maxW(Fraction(1f)); px(PAD.px); pt(if (headed) 6.px else 10.px); pb(8.px)
    text(poll.question) { size(15.px); weight(FontWeight.Medium) }
    val all = poll.options.sumOf { it.votes }
    val winners = if (poll.ended) poll.winners else emptyList()
    val open = live && !poll.ended && message.isOut
    for ((index, option) in poll.options.withIndex()) {
        div {
            id("option-$index"); col(); justifyCenter(); gap(5.px); minH(44.px)
            role(if (poll.most > 1) Role.Checkbox else Role.RadioButton); checked(option.mine)
            label(if (poll.showsVotes) "${option.text}, ${votes(option.votes)}" else option.text)
            if (open) {
                cursorPointer(); focusable(); keepFocus()
                onClick { model.vote(chat.id, message.id, index) }
            }
            div {
                row(); itemsCenter(); gap(6.px)
                text(option.text) { size(15.px); flex1(); if (option in winners) weight(FontWeight.Medium) }
                if (option.mine) icon(AppIcons.Check) { size(16.px); stroke(2f); flexNone(); color(palette.accent) }
                if (poll.showsVotes) text("${option.votes}") { size(13.px); color(meta); flexNone() }
            }
            div {
                h(5.px); roundedFull(); overflowHidden(); bg(palette.text.withAlpha(0.10f))
                // While the votes are secret, only the user's own answers are filled.
                val part = if (poll.showsVotes) option.votes.toFloat() / maxOf(1, all) else if (option.mine) 1f else 0f
                div { hFull(); roundedFull(); bg(palette.accent); animate(part, 220) { w(Fraction(it)) } }
            }
        }
    }
    div {
        row(); itemsCenter(); gap(8.px)
        val about = when {
            poll.ended -> "Ended, ${votes(all)}"
            poll.secret -> "Votes show when it ends"
            poll.most > 1 -> "Pick up to ${poll.most}"
            else -> votes(all)
        }
        text(about) { size(12.px); flex1(); color(meta) }
        div { flexNone(); time(message, time, meta) }
    }
    // Else the count looks whole, and somebody is told that their vote is missing.
    if (poll.unread > 0) text(if (poll.unread == 1) "1 more vote can't be read on this device" else "${poll.unread} more votes can't be read on this device") { size(12.px); color(meta) }
}

private fun votes(count: Int) = if (count == 1) "1 vote" else if (count == 0) "no votes" else "$count votes"

/** The reactions under a bubble; the user's own is ringed. */
internal fun ParentElement.reactions(model: ChatModel, chat: Chat, message: Message) = div {
    // Over the bubble's lower edge, so that they belong to it.
    row(); gap(4.px); mt((-5).px); px(10.px); flexNone(); relative()
    for (reaction in message.reactions) {
        div {
            id("reaction-${reaction.emoji}"); row(); itemsCenter(); gap(4.px); h(26.px); px(8.px); roundedFull()
            bg(theme.palette.surface); border(2.px, theme.palette.window)
            role(Role.Button); label("${reaction.emoji} ${reaction.count}"); cursorPointer(); keepFocus()
            onClick { model.react(chat.id, message.id, reaction.emoji) }
            text(reaction.emoji) { size(13.px) }
            text("${reaction.count}") { size(12.px); color(if (reaction.mine) theme.palette.accent else theme.palette.textMuted); weight(FontWeight.Medium) }
        }
    }
}

/** Under a message that did not get through: what happened, and a tap that tries again. */
internal fun ParentElement.notSent(model: ChatModel, chat: Chat, message: Message) = div {
    id("retry-${message.id}"); row(); itemsCenter(); gap(5.px); h(44.px); px(10.px); flexNone(); inside(12f)
    role(Role.Button); cursorPointer(); focusable(); keepFocus()
    hover { bg(theme.palette.text.withAlpha(0.05f)) }
    active { bg(theme.palette.text.withAlpha(0.10f)) }
    onClick { model.retry(chat.id, message.id) }
    text("Not sent.") { size(13.px); color(theme.palette.danger) }
    text("Try again") { size(13.px); weight(FontWeight.Medium); color(theme.palette.danger) }
}

internal const val BUBBLE_ROUND = 18
private const val PAD = 13
private const val PICTURE_WIDTH = 268
private const val WAVE_BARS = 32
private const val WAVE_WIDTH = 150
private const val NO_BREAK = "\u00A0"
