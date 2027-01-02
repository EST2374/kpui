package dev.kpui.examples.apps.chat

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.asButton
import dev.kpui.examples.apps.CARD_EDGE
import dev.kpui.examples.apps.CARD_GAP
import dev.kpui.examples.apps.HEADER
import dev.kpui.examples.apps.awayWhileTyping
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.gallery.DOUBLE_TAP_ZOOM
import dev.kpui.examples.apps.gallery.PhotoZoom
import dev.kpui.examples.apps.gallery.fitted
import dev.kpui.examples.apps.titleHeight
import dev.kpui.examples.apps.topNotices
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/** One conversation: who it is with, what was written, and where the user writes. */
internal class ConversationView(private val model: ChatModel) : View() {
    private val compact: Boolean get() = windowSizeClass() == SizeClass.Compact

    /** The open conversation's messages, so that sending can scroll to the new message. */
    private val messages = ListHandle()
    private val composer = FocusHandle()

    private var moreOpen by state(false)
    private var emojiOpen by state(false)
    private var attachOpen by state(false)
    private var pollFor by state<String?>(null)

    // The poll that the user is asked about, whether they really want to end it.
    private var ends = ""
    private var ending by state(false)

    // What is asked before a message is gone that nothing brings back.
    private var asking by state<Confirmation?>(null)

    // The message whose menu is open and where its bubble was; whether the menu shows all emoji.
    private var menuOn by state<Pair<String, Rect>?>(null)
    private var allEmoji by state(false)

    // The picture shown large.
    private var viewing by state<Message?>(null)

    // The search in this conversation: the chat it is in, its words, and the hit it stands on.
    private var searching by state<String?>(null)
    private var words by state("")
    private var hit by state(0)

    // The message a finger pulls to the right to answer it, or pulled last, and how far.
    private var pulled by state<String?>(null)
    private var pulling by state(false)
    private var pull by state(0f)

    // Files are held over the conversation, to be let go.
    private var filesOver by state(false)

    // The message a jump led to, ringed for a moment.
    private var found by state<String?>(null)
    private var finding: Job? = null

    override fun render(): Element {
        val chat = (if (compact) model.selected else model.shown) ?: return div {}
        return div {
            col(); flex1(); minW(0.px); minH(0.px); relative()
            if (takesFiles(chat)) {
                onFileDrop { event ->
                    model.attachDropped(chat.id, event.paths)
                    composer.focus()
                }
                onFilesOver { filesOver = it }
            }
            val looking = searching == chat.id
            // The messages run on under the header and the status bar (docs/LOOK.md, "The top is the page's").
            underTop(
                height = (if (looking) HEADER else titleHeight()).px,
                bar = { if (looking) searchBar(chat) else header(chat) },
            ) { room ->
                timeline(chat, topNotices(room) { if (chat.knocking.isNotEmpty() && chat.rights?.add == true) knocking(chat) })
            }
            composerBar(chat)
            if (takesFiles(chat)) dropHint(chat)
            messageMenu(chat)
            pictureViewer(chat)
            pollDialog(chat)
            confirm(ending, "End this poll?", "Nobody can vote after that, and it can't be opened again.", "End poll", danger = false, onClose = { ending = false }) {
                model.endPoll(chat.id, ends)
            }
            confirmDialog(asking, onClose = { asking = null }) { w(340.px) }
        }
    }

    /** Somebody waits to be let in, and the user may say yes. */
    private fun Div.knocking(chat: Chat) = div {
        id("knocking"); row(); itemsCenter(); gap(14.px); mx(CARD_EDGE.px); mb(CARD_GAP.px); pl(18.px); pr(10.px); py(8.px); flexNone(); drop(18f); bg(theme.palette.surface)
        icon(ChatIcons.People) { size(20.px); stroke(1.8f); flexNone(); color(theme.palette.accent) }
        val first = chat.knocking.first()
        text(if (chat.knocking.size == 1) "${first.name} wants to join" else "${chat.knocking.size} people want to join") { size(15.px); flex1(); minW(0.px); ellipsis() }
        button("Answer") { id("answer-knocking"); px(14.px); flexNone(); onClick { model.open(ChatPage.Info) } }
    }

    /** Whether files dropped on the window go beside the draft of [chat]. */
    private fun takesFiles(chat: Chat): Boolean = chat.closed == null && !model.recording && model.editing == null

    /** What letting go does, while files are held over the conversation. */
    private fun Div.dropHint(chat: Chat) = div {
        val palette = theme.palette
        id("drop-hint"); absolute(); inset(8.px); center(); drop(palette.window.withAlpha(0.8f), 18f); border(2.px, palette.accent)
        animate(if (filesOver) 1f else 0f, if (filesOver) 150 else 100) { t -> opacity(t); if (t == 0f) hidden() }
        div {
            col(); itemsCenter(); gap(4.px); px(24.px); py(18.px); drop(18f); bg(palette.surface); raisedEdge()
            text(if (chat.group) "Drop for ${chat.name}" else "Drop for ${chat.firstName}") { size(17.px); weight(FontWeight.Medium) }
            text("Nothing is sent yet.") { size(13.px); color(palette.textMuted) }
        }
    }

    // -----------------------------------------------------------------------------------------
    // The header
    // -----------------------------------------------------------------------------------------

    private fun Div.header(chat: Chat) = div {
        val palette = theme.palette
        row(); itemsCenter(); gap(6.px); h(HEADER.px); flexNone(); px(12.px); awayWhileTyping()
        topHeading(back = if (compact) ({ tool(AppIcons.Back, "Back", "back") { model.closeChat() } }) else null) {
            id("about-chat"); gap(if (compact) 6.px else 10.px); if (!compact) pl(4.px); pr(16.px); cursorPointer(); asButton(); keepFocus()
            onClick { model.open(ChatPage.Info) }
            face(model, chat, 36f)
            // In the sizes of a [topBar] with a subtitle, which leave both lines clear of the pill's edge.
            div {
                col(); minW(0.px)
                text(chat.name) { size(17.px); weight(FontWeight.Medium); ellipsis(); role(Role.Heading) }
                div {
                    row(); itemsCenter(); gap(4.px); textSize(12.px); fontWeight(FontWeight.Normal)
                    when {
                        chat.typing -> text("typing…") { color(palette.accent) }
                        chat.group -> text(chat.names) { color(palette.textMuted); ellipsis(); minW(0.px) }
                        // Nothing about "online": the server does not tell who is there (docs/MESSENGER-ROADMAP.md).
                        chat.private -> {
                            icon(AppIcons.Lock) { size(12.px); stroke(1.8f); flexNone(); color(palette.textMuted) }
                            text("Private") { color(palette.textMuted) }
                        }
                        else -> text("Not private") { color(palette.textMuted) }
                    }
                }
            }
        }
        topActions {
            tool(AppIcons.Search, "Search in this chat", "search-chat") {
                words = ""
                hit = 0
                searching = chat.id
            }
            val more = tool(AppIcons.MoreVertical, "More", "conversation-menu", filled = true) { moreOpen = !moreOpen }
            more.menu(moreOpen, onClose = { moreOpen = false }, placement = Placement.BelowEnd) {
                item(if (chat.group) "About this group" else "About ${chat.firstName}") { model.open(ChatPage.Info) }
                item(if (chat.muted) "Unmute" else "Mute") { model.setMuted(chat.id, !chat.muted) }
            }
        }
    }

    private fun Div.searchBar(chat: Chat) = div {
        // Render's window: a field's change comes without one.
        val window = Kpui.currentWindow()
        val hits = hits(chat, words)
        row(); itemsCenter(); gap(8.px); h(HEADER.px); flexNone(); px(12.px)
        onBack { searching = null }
        topActions { tool(AppIcons.Back, "Close the search", "close-search") { searching = null } }
        textField(words, placeholder = "Search this chat", style = {
            id("search-words"); autoFocus(); includeComposition(); flex1(); minW(0.px); h(44.px); px(16.px)
            onKeyDown { if (it.key == Keys.Escape) searching = null else it.propagate() }
            onSubmit { window?.let { step(chat, 1, it) } }
        }) {
            words = it
            hit = 0
            val first = hits(chat, it).firstOrNull()
            if (first != null && window != null) jump(first.id, window)
        }
        topActions {
            if (words.isNotBlank()) {
                text(if (hits.isEmpty()) "None" else "${hit + 1} of ${hits.size}") { size(13.px); color(theme.palette.textMuted); flexNone(); pl(14.px); pr(4.px) }
            }
            tool(ChatIcons.Up, "Older", "older") { step(chat, 1, it.window) }
            tool(ChatIcons.Down, "Newer", "newer") { step(chat, -1, it.window) }
        }
    }

    /** What the search found, newest first. */
    private fun hits(chat: Chat, words: String): List<Message> {
        val query = words.trim()
        return if (query.isEmpty()) emptyList() else chat.messages.filter { it.matches(query) }.asReversed()
    }

    private fun step(chat: Chat, by: Int, window: Window) {
        val hits = hits(chat, words)
        if (hits.isEmpty()) return
        hit = (hit + by).mod(hits.size)
        jump(hits[hit].id, window)
    }

    /** Scrolls to a message and rings it for a moment. */
    private fun jump(id: String, window: Window) {
        val list = window.find { (it.key as? String)?.startsWith("messages-") == true }.firstOrNull() ?: return
        val index = laidOut.indexOfFirst { it is Row.One && it.message.id == id }
        // It may be an older one that is not here yet.
        if (index < 0) return
        messages.scrollToItem(index, -list.bounds.height / 3f)
        found = id
        finding?.cancel()
        finding = launch {
            delay(FOUND_MILLIS)
            found = null
        }
    }

    // -----------------------------------------------------------------------------------------
    // The messages
    // -----------------------------------------------------------------------------------------

    /** What the list of messages is made of; [key] names a row while others come and go around it. */
    private sealed class Row(val key: String) {
        /** What stands above the first message: who can read the chat, or that there is more to come. */
        object Top : Row("top")
        class Day(val at: Long, before: String) : Row("day-$before")
        class Happened(val note: Note) : Row("note-${note.id}")
        class New(val count: Int) : Row("new")
        class One(val message: Message, val first: Boolean, val last: Boolean) : Row("row-${message.id}")
    }

    private fun rows(chat: Chat): List<Row> = buildList {
        val new = model.newSince
        add(Row.Top)
        val notes = chat.notes.groupBy { it.after }
        var day: Long? = null
        fun begin(at: Long, id: String): Boolean {
            val on = model.dates.day(at)
            if (on == day) return false
            // Not over the first one while others are before it, of the same day perhaps.
            if (day != null || !chat.older) add(Row.Day(at, id))
            day = on
            return true
        }
        fun happened(after: String?) {
            for (note in notes[after].orEmpty()) {
                begin(note.at, note.id)
                add(Row.Happened(note))
            }
        }
        happened(null)
        for ((index, message) in chat.messages.withIndex()) {
            val before = chat.messages.getOrNull(index - 1)
            val after = chat.messages.getOrNull(index + 1)
            val newDay = begin(message.at, message.id)
            val marked = new?.first == message.id
            if (marked) add(Row.New(new.second))
            val first = newDay || marked || before == null || before.id in notes || !before.sameSideAs(message)
            val last = after == null || !after.sameDayAs(message) || after.id == new?.first || message.id in notes || !message.sameSideAs(after)
            add(Row.One(message, first, last))
            happened(message.id)
        }
    }

    // The rows as last laid out, for the way to a message.
    private var laidOut: List<Row> = emptyList()

    private fun Div.timeline(chat: Chat, top: Px) = div {
        flex1(); relative(); minH(0.px); minW(0.px)
        val actions = BubbleActions(
            menu = { message, bounds ->
                allEmoji = false
                menuOn = message.id to bounds
            },
            jump = ::jump, view = { zoom = PhotoZoom(); viewing = it }, save = { message, window -> model.save(chat.id, message, window) },
            stop = { model.delete(chat.id, it.id) }, offline = model.offline,
            marks = if (searching == chat.id) words.trim() else "", found = found,
        )
        val rows = rows(chat)
        laidOut = rows
        val side = if (compact) 12.px else 24.px
        // Its own scroll position per chat; a new one starts at the newest message, and the list
        // stays there as messages arrive or the soft keyboard opens. A short conversation sits
        // above the composer.
        list(count = rows.size, key = { rows[it].key }, estimatedHeight = 52.px, handle = messages, block = {
            id("messages-${chat.id}"); absolute(); inset(0.px); pt((top.value + 12f).px); pb(6.px); scrollPadding(top = top); fillFromBottom(); stickToBottom(); fadeFoot()
        }) { index ->
            // Before the first one is in sight, so that nobody waits for older ones.
            if (index < OLDER_AHEAD) model.loadOlder(chat.id)
            row(); justifyCenter()
            div {
                col(); flex1(); minW(0.px); maxW(COLUMN.px); px(side)
                when (val row = rows[index]) {
                    Row.Top -> top(chat)
                    is Row.Day -> dayLabel(model.dates.dayLabel(row.at))
                    is Row.New -> newMessages(row.count)
                    is Row.Happened -> happened(row.note)
                    is Row.One -> messageRow(chat, row.message, row.first, row.last, actions)
                }
            }
        }
    }

    private fun ParentElement.top(chat: Chat) = div {
        row(); center(); gap(6.px); py(8.px); flexNone()
        if (chat.older) {
            text(if (model.offline) "Older messages come once your server can be reached." else "Getting older messages…") {
                size(13.px); color(theme.palette.textMuted); textCenter()
            }
            return@div
        }
        icon(if (chat.private) AppIcons.Lock else ChatIcons.Server) { size(14.px); stroke(1.8f); flexNone(); color(theme.palette.textMuted) }
        text(chat.readers) { size(13.px); color(theme.palette.textMuted); textCenter() }
    }

    /** Whether this message and [other] come from the same person. */
    private fun Message.sameSideAs(other: Message): Boolean = mine == other.mine && sender == other.sender

    private fun Message.sameDayAs(other: Message): Boolean = model.dates.day(at) == model.dates.day(other.at)

    private fun ParentElement.dayLabel(day: String) = div {
        row(); center(); py(8.px); flexNone()
        text(day) { size(13.px); weight(FontWeight.Medium); color(theme.palette.textMuted) }
    }

    private fun ParentElement.happened(note: Note) = div {
        row(); center(); py(6.px); px(20.px); flexNone()
        text(note.text) { size(13.px); lineHeight(1.35f); color(theme.palette.textMuted); textCenter() }
    }

    private fun ParentElement.newMessages(count: Int) = div {
        row(); center(); pt(10.px); pb(4.px); flexNone()
        div {
            px(14.px); py(5.px); control(12f); bg(ChatColors.of(theme).quiet)
            text(if (count == 1) "1 new message" else "$count new messages") { size(13.px); weight(FontWeight.Medium) }
        }
    }

    private fun ParentElement.messageRow(chat: Chat, message: Message, first: Boolean, last: Boolean, actions: BubbleActions) = div {
        id("row-${message.id}")
        relative(); row(); itemsEnd(); gap(8.px); flexNone(); mt(if (first) 8.px else 3.px)
        if (message.mine) justifyEnd()
        if (canAnswer(chat, message)) onDrag(DragAxis.Horizontal) { pulled(message, it) }
        // It follows the finger, and glides back once that lifts.
        val moved = pulled == message.id
        val millis = if (pulling) 0 else PULL_MILLIS
        if (moved) animate(pull, millis) { x -> translate(x.px, 0.px) }
        if (moved && !message.mine) answerSign(millis)
        if (chat.group && !message.mine) {
            // Beside the last of a run stands whose it is; the others keep the room.
            val sender = message.sender
            div { w(28.px); h(28.px); flexNone(); if (last && sender != null) face(model, sender, 28f) }
        }
        div {
            relative(); col(); minW(0.px); maxW(Fraction(if (compact) 0.80f else 0.72f)); if (message.mine) itemsEnd() else itemsStart()
            if (moved && message.mine) answerSign(millis)
            bubble(model, chat, message, first, actions).maxW(Fraction(1f))
            if (message.reactions.isNotEmpty()) reactions(model, chat, message)
            if (message.state == MessageState.Failed) notSent(model, chat, message)
        }
    }

    /** Whether the user can answer [message]: not in a chat that is closed to them, nor what the others don't have yet. */
    private fun canAnswer(chat: Chat, message: Message): Boolean =
        message.isOut && !message.deleted && !message.unreadable && chat.closed == null && !model.recording

    private fun answer(message: Message) {
        model.replyTo(message.id)
        composer.focus()
    }

    /** A finger pulls [message] to the right; far enough, and it is answered when the finger lifts. */
    private fun pulled(message: Message, drag: DragEvent) {
        // A mouse has the menu, and a finger that rested first has it open already.
        if (drag.pointer == PointerKind.Mouse || drag.phase == GesturePhase.Start && menuOn != null) return drag.propagate()
        val far = drag.movedX.coerceAtLeast(0f)
        pulled = message.id
        pulling = drag.phase != GesturePhase.End
        // Past the point where it counts it gives way less and less.
        pull = if (!pulling) 0f else if (far <= PULL_FAR) far else PULL_FAR + (far - PULL_FAR) / 4f
        if (!pulling && !drag.cancelled && far >= PULL_FAR) answer(message)
    }

    /** What comes out from under a message that is pulled aside; it takes on colour once lifting the finger answers. */
    private fun ParentElement.answerSign(millis: Int) = div {
        val palette = theme.palette
        val counts = pull >= PULL_FAR
        id("answer-sign"); absolute(); left((-SIGN_WIDTH - 10).px); top(0.px); bottom(0.px); w(SIGN_WIDTH.px); row(); center()
        animate(pull, millis) { x -> opacity((x / PULL_FAR).coerceIn(0f, 1f)) }
        div {
            size(SIGN_WIDTH.px); center(); control(SIGN_WIDTH / 2f); bg(if (counts) palette.accent else ChatColors.of(theme).quiet)
            icon(ChatIcons.Reply) { size(18.px); stroke(1.9f); color(if (counts) palette.onAccent else palette.text) }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Writing
    // -----------------------------------------------------------------------------------------

    private fun Div.composerBar(chat: Chat) = div {
        val palette = theme.palette
        id("composer-bar")
        // A snackbar floats above it.
        keepClear()
        col(); flexNone(); wFull(); maxW(COLUMN.px); mxAuto(); px(if (compact) 10.px else 22.px); pt(4.px); pb(10.px); gap(6.px)
        onKeyDown { event ->
            when {
                event.key != Keys.Escape -> event.propagate()
                model.editing != null -> model.cancelEditing()
                model.replyingTo != null -> model.cancelReply()
                else -> event.propagate()
            }
        }
        if (model.recording) {
            recordingBar(chat)
            return@div
        }
        val closed = chat.closed
        if (closed != null) {
            div {
                id("closed"); row(); center(); minH(CONTROL_HEIGHT.px); px(16.px); py(8.px)
                text(closed) { size(14.px); color(palette.textMuted); textCenter() }
            }
            return@div
        }
        val editing = model.editing?.let { model.message(chat.id, it) }
        val answered = model.replyingTo?.let { model.message(chat.id, it) }
        if (editing != null) aboutBar("Edit message", editing.text, "Stop editing") { model.cancelEditing() }
        else if (answered != null) aboutBar(if (answered.mine) "Reply to yourself" else "Reply to ${chat.author(answered)}", answered.summary, "Stop replying") { model.cancelReply() }
        val attached = if (editing == null) model.attached(chat.id) else emptyList()
        if (attached.isNotEmpty()) attached(attached)
        val draft = model.draft(chat.id)
        val empty = draft.isBlank() && attached.isEmpty()
        val waits = editing == null && model.attaching(chat.id)
        val atDesk = !compact
        div {
            row(); itemsEnd(); gap(8.px)
            div {
                id("composer-field")
                row(); itemsEnd(); flex1(); minW(0.px); minH(CONTROL_HEIGHT.px); px(2.px); control(18f); bg(palette.surface)
                val attaches = editing == null
                if (attaches) {
                    val attach = tool(AppIcons.Plus, "Send something else", "attach", quiet = true) { attachOpen = !attachOpen }.my(3.px)
                    attach.popover(attachOpen, onClose = { attachOpen = false }, placement = Placement.AboveStart, gap = 10f) { attachments(chat) }
                }
                textArea(draft, placeholder = "Message", minLines = 1, style = {
                    id("composer-${chat.id}")
                    trackFocus(composer); includeComposition()
                    flex1(); minW(0.px); maxH(140.px); px(if (attaches) 6.px else 14.px); py(15.px); textSize(15.px)
                    // The field around it is the look: the text area itself shows nothing.
                    bg(Color.Transparent); border(0.px, Color.Transparent)
                    hover { borderColor(Color.Transparent) }
                    focus { borderColor(Color.Transparent); shadowNone() }
                    onSubmit { send(chat.id) }
                    // At a keyboard Enter sends and Shift+Enter breaks the line; on a phone the
                    // key breaks the line, as sending has its button.
                    onKeyDown { event ->
                        if (event.key == Keys.Enter && !event.modifiers.shift && atDesk) send(chat.id) else event.propagate()
                    }
                }) { model.setDraft(chat.id, it) }
                val smile = tool(AppIcons.Smile, "Emoji", "emoji", quiet = true) { emojiOpen = !emojiOpen }.my(3.px)
                smile.popover(emojiOpen, onClose = { emojiOpen = false }, placement = Placement.AboveEnd, gap = 10f) {
                    drop(18f); p(8.px); bg(palette.surface); raisedEdge()
                    emojiGrid { model.setDraft(chat.id, model.draft(chat.id) + it) }
                }
            }
            val records = empty && editing == null && model.records
            div {
                id(if (records) "record" else "send")
                asButton(if (records) "Record a voice message" else if (editing != null) "Save the change" else "Send")
                size(CONTROL_HEIGHT.px); row(); center(); flexNone(); cursorPointer(); control(18f); bg(palette.accent)
                if (waits) opacity(0.5f)
                // The field keeps the focus, and with it the keyboard and the word being typed.
                keepFocus()
                hover { bg(palette.accent.mix(palette.text, 0.08f)) }
                active { bg(palette.accent.mix(palette.text, 0.18f)) }
                onClick { if (records) model.startRecording() else send(chat.id) }
                when {
                    records -> icon(AppIcons.Mic) { size(22.px); stroke(1.8f); color(palette.onAccent) }
                    editing != null -> icon(AppIcons.Check) { size(22.px); stroke(2f); color(palette.onAccent) }
                    else -> icon(AppIcons.Send) { size(20.px); color(palette.onAccent) }
                }
            }
        }
    }

    /** The files that go with the next message, each with a cross that takes it out again. */
    private fun Div.attached(files: List<ChatModel.Attached>) = div {
        val palette = theme.palette
        id("attached"); row(); gap(8.px); py(4.px); flexNone(); overflowXScroll()
        for (one in files) div {
            val image = one.ready?.small?.image
            id("attached-${one.id}"); relative(); h(72.px); w(if (one.ready == null || image != null) 72.px else 160.px); flexNone(); overflowHidden(); drop(14f); bg(palette.surface)
            role(Role.Image); label(one.name)
            when {
                image != null -> img(image) { absolute(); inset(0.px); fit(ObjectFit.Cover) }
                one.ready == null -> div { absolute(); inset(0.px); row(); center(); icon(AppIcons.Clock) { size(20.px); stroke(1.8f); color(palette.textMuted) } }
                else -> div {
                    absolute(); inset(0.px); col(); justifyCenter(); gap(2.px); pl(12.px); pr(34.px)
                    text(one.name) { size(13.px); ellipsis() }
                    text(one.ready.about.details) { size(12.px); color(palette.textMuted); ellipsis() }
                }
            }
            div {
                id("detach-${one.id}"); absolute(); top(4.px); right(4.px); size(26.px); roundedFull(); row(); center(); cursorPointer(); keepFocus(); focusable()
                role(Role.Button); label("Leave out ${one.name}"); bg(Color.Black.withAlpha(0.55f))
                onClick { model.detach(one.id) }
                icon(AppIcons.Close) { size(14.px); stroke(2.4f); color(Color.White) }
            }
        }
    }

    /** What the next message is about: the one it answers or changes, with a cross to stop that. */
    private fun Div.aboutBar(title: String, line: String, stop: String, onStop: () -> Unit) = div {
        id("about-bar"); row(); itemsCenter(); gap(8.px); pl(16.px); pr(4.px); py(6.px); drop(16f); bg(ChatColors.of(theme).quiet)
        div {
            col(); flex1(); minW(0.px); gap(1.px)
            text(title) { size(13.px); weight(FontWeight.Medium) }
            text(line.replace('\n', ' ')) { size(13.px); color(theme.palette.textMuted); ellipsis() }
        }
        tool(AppIcons.Close, stop, "about-stop", quiet = true) { onStop() }
    }

    private fun Div.recordingBar(chat: Chat) = div {
        val palette = theme.palette
        id("recording"); row(); itemsCenter(); gap(8.px)
        div {
            row(); itemsCenter(); gap(10.px); flex1(); minW(0.px); h(CONTROL_HEIGHT.px); pl(4.px); pr(16.px); control(18f); bg(palette.surface)
            tool(ChatIcons.Trash, "Throw the recording away", "cancel-recording", quiet = true) { model.cancelRecording() }
            div { size(10.px); roundedFull(); flexNone(); bg(palette.danger) }
            text(clock((model.recordedMillis / 1_000).toInt())) { size(15.px); weight(FontWeight.Medium); flexNone() }
            val wave = model.recordedWave
            // That it moves shows that the microphone hears something.
            if (wave.isEmpty()) text("Recording") { size(14.px); color(palette.textMuted); flex1(); ellipsis() }
            else div {
                flex1(); minW(0.px); h(26.px); role(Role.Image); label("Recording")
                canvas({ sizeFull() }) {
                    val fit = (width / WAVE_STEP).toInt().coerceAtLeast(1)
                    waves(List(maxOf(0, fit - wave.size)) { 0f } + wave.takeLast(fit), 0f, palette.accent, palette.accent)
                }
            }
        }
        div {
            id("send-recording"); asButton("Send the recording")
            size(CONTROL_HEIGHT.px); row(); center(); flexNone(); cursorPointer(); control(18f); bg(palette.accent)
            active { bg(palette.accent.mix(palette.text, 0.18f)) }
            onClick {
                model.sendRecording(chat.id)
                messages.scrollToEnd()
            }
            icon(AppIcons.Send) { size(20.px); color(palette.onAccent) }
        }
    }

    /** What goes into a chat besides words. */
    private fun Div.attachments(chat: Chat) {
        id("attachments"); col(); gap(4.px); w(300.px); p(10.px); drop(18f); bg(theme.palette.surface); raisedEdge()
        attachment("attach-pictures", AppIcons.Photo, "Pictures and videos") {
            attachOpen = false
            model.attach(chat.id, it.window, originals = false)
        }
        attachment("attach-files", ChatIcons.File, "Files, as they are") {
            attachOpen = false
            model.attach(chat.id, it.window, originals = true)
        }
        attachment("new-poll", ChatIcons.Poll, "Ask a question") {
            attachOpen = false
            question = ""
            answers = listOf("", "")
            pollFor = chat.id
        }
        if (!model.sendsMore) return
        div {
            row(); wrap(); gap(6.px); py(4.px)
            for (picture in SamplePicture.entries) {
                div {
                    id("picture-${picture.name}"); w(88.px); h(60.px); relative(); overflowHidden(); drop(12f); cursorPointer(); focusable()
                    role(Role.Button); label("Send ${picture.label}")
                    active { opacity(0.7f) }
                    onClick {
                        attachOpen = false
                        model.sendPicture(chat.id, picture)
                        messages.scrollToEnd()
                    }
                    canvas({ absolute(); inset(0.px) }) { paint(picture) }
                }
            }
        }
    }

    private fun Div.attachment(key: String, sign: String, words: String, pick: (MouseEvent) -> Unit) = div {
        id(key); row(); itemsCenter(); gap(12.px); h(CONTROL.px); px(8.px); flexNone(); inside(12f); cursorPointer(); focusable(); role(Role.Button)
        hover { bg(theme.palette.text.withAlpha(0.05f)) }
        active { bg(theme.palette.text.withAlpha(0.10f)) }
        onClick { pick(it) }
        icon(sign) { size(20.px); stroke(1.8f); flexNone(); color(theme.palette.accent) }
        text(words) { size(15.px); color(theme.palette.text) }
    }

    private var question by state("")
    private var answers by state(listOf("", ""))

    private fun Div.pollDialog(chat: Chat) = dialog(pollFor == chat.id, onClose = { pollFor = null }, title = "Ask ${if (chat.group) "the group" else chat.firstName}", style = { w(360.px) }) {
        id("poll-form")
        val page = theme.palette.window
        textField(question, placeholder = "Question", style = { id("poll-question"); autoFocus(); px(16.px); bg(page) }) { question = it }
        for ((index, answer) in answers.withIndex()) {
            textField(answer, placeholder = "Answer ${index + 1}", style = { id("poll-answer-$index"); px(16.px); bg(page) }) { text ->
                answers = answers.mapIndexed { i, old -> if (i == index) text else old }
            }
        }
        if (answers.size < MOST_ANSWERS) {
            button("Another answer", ButtonVariant.Ghost) { id("more-answers"); selfStart(); onClick { answers = answers + "" } }
        }
        div {
            row(); justifyEnd(); gap(8.px); pt(4.px)
            button("Cancel") { id("poll-cancel"); onClick { pollFor = null } }
            val ready = question.isNotBlank() && answers.count { it.isNotBlank() } >= 2
            button("Ask", ButtonVariant.Primary, enabled = ready) {
                id("poll-send")
                onClick {
                    if (model.sendPoll(chat.id, question, answers)) {
                        pollFor = null
                        messages.scrollToEnd()
                    }
                }
            }
        }
    }

    /** Sends the draft and shows it, even when the conversation was scrolled up. */
    private fun send(chatId: String) {
        val changes = model.editing != null
        if (!changes && model.attaching(chatId)) return
        model.send(chatId)
        if (!changes) messages.scrollToEnd()
    }

    // -----------------------------------------------------------------------------------------
    // The menu on a message
    // -----------------------------------------------------------------------------------------

    /**
     * What can be done with a message: the page dims, the bubble stays where it was, with the
     * emoji above it and the menu below it. All three move together where that would leave the
     * window.
     */
    private fun Div.messageMenu(chat: Chat) {
        val (id, bounds) = menuOn ?: (null to Rect.Zero)
        val message = id?.let { model.message(chat.id, it) }
        val room = contentSize()
        val safe = SystemAppearance.safeArea
        val scrim = Color.Black.withAlpha(if (theme.isDark) 0.62f else 0.42f)
        popover(message != null, onClose = { menuOn = null }, placement = Placement.Center, modal = true, scrimColor = scrim) {
            if (message == null) return@popover
            val palette = theme.palette
            // The popover keeps this far from the window's edges, so its corner is here.
            val left = safe.left + EDGE
            val top = safe.top + EDGE
            val height = room.height - 2 * EDGE
            val width = room.width - 2 * EDGE
            val entries = entries(chat, message)
            val below = if (allEmoji) EMOJI_HEIGHT else entries.size * CONTROL + 16f
            val shown = minOf(bounds.height, height - EMOJI_BAR - below - 2 * GAP)
            val y = (bounds.y - top - EMOJI_BAR - GAP).coerceIn(0f, maxOf(0f, height - EMOJI_BAR - shown - below - 2 * GAP))
            id("message-menu"); relative(); w(width.px); h(height.px)
            onClick { menuOn = null }
            div {
                absolute(); top(y.px); col(); gap(GAP.px)
                if (message.mine) { right((left + width - bounds.right).px); itemsEnd() } else { left((bounds.x - left).px); itemsStart() }
                if (!message.isOut) div { h(EMOJI_BAR.px); flexNone() } else div {
                    row(); itemsCenter(); h(EMOJI_BAR.px); px(6.px); flexNone(); control(18f); bg(palette.surface)
                    onClick { }
                    val mine = message.reactions.firstOrNull { it.mine }?.emoji
                    for (emoji in QUICK_EMOJI) emojiButton(emoji, chosen = emoji == mine) { react(chat, message, emoji) }
                    tool(AppIcons.Plus, "More emoji", "all-emoji") { allEmoji = !allEmoji }
                }
                div {
                    w(bounds.width.px); h(shown.px); flexNone(); overflowHidden(); bubbleCorners(message.mine, first = true, BUBBLE_ROUND.toFloat())
                    bubble(model, chat, message, first = true, actions = null).minH(bounds.height.px)
                }
                div {
                    flexNone(); drop(18f); bg(palette.surface); p(8.px)
                    onClick { }
                    if (allEmoji) emojiGrid { react(chat, message, it) }
                    else for (entry in entries) menuEntry(entry)
                }
            }
        }.motion(theme.motion.dialog)
    }

    private class Entry(val key: String, val label: String, val icon: String, val danger: Boolean = false, val run: (Window) -> Unit)

    private fun entries(chat: Chat, message: Message): List<Entry> = buildList {
        // What the others don't have yet, nobody can answer or change; it can be sent again or dropped.
        val failed = message.state == MessageState.Failed
        if (failed) add(Entry("again", "Try again", AppIcons.Send) { model.retry(chat.id, message.id) })
        if (canAnswer(chat, message)) add(Entry("reply", "Reply", ChatIcons.Reply) { answer(message) })
        if (message.text.isNotEmpty()) add(Entry("copy", "Copy", AppIcons.Copy) { it.clipboardText = message.text; model.say("Copied") })
        if (message.file != null && message.isOut && model.saves) add(Entry("save", "Save", ChatIcons.Save) { model.save(chat.id, message, it) })
        if (message.file == null || message.isOut) add(Entry("forward", "Forward", ChatIcons.Forward) { model.forward(message) })
        if (message.poll?.ended == false && message.mine && message.isOut) {
            add(Entry("end-poll", "End poll", ChatIcons.Poll) {
                ends = message.id
                ending = true
            })
        }
        if (failed) add(Entry("delete", "Delete", ChatIcons.Trash, danger = true) {
            asking = Confirmation("Delete this message?", "It was not sent, and what you wrote is lost.", "Delete") { model.delete(chat.id, message.id) }
        })
        // Without a question: the message would be on its way while one reads it.
        else if (message.state == MessageState.Sending && message.mine) add(Entry("stop", "Don't send", AppIcons.Close, danger = true) { model.delete(chat.id, message.id) })
        else if (message.mine && message.isOut) {
            if (message.text.isNotEmpty() && message.picture == null && message.file == null) add(Entry("edit", "Edit", AppIcons.Edit) { model.edit(chat.id, message.id); composer.focus() })
            add(Entry("delete", "Delete for everyone", ChatIcons.Trash, danger = true) {
                val who = if (chat.group) "Nobody in the group" else "Neither you nor ${chat.firstName}"
                asking = Confirmation("Delete this message for everyone?", "$who can read it any more, and it cannot be brought back.", "Delete") {
                    model.delete(chat.id, message.id)
                }
            })
        }
    }

    private fun Div.menuEntry(entry: Entry) = div {
        val palette = theme.palette
        val color = if (entry.danger) palette.danger else palette.text
        id(entry.key); row(); itemsCenter(); gap(14.px); h(CONTROL.px); minW(200.px); px(12.px); inside(12f)
        role(Role.MenuItem); cursorPointer(); focusable()
        hover { bg(palette.text.withAlpha(0.05f)) }
        focusVisible { bg(palette.text.withAlpha(0.05f)) }
        active { bg(palette.text.withAlpha(0.10f)) }
        onClick {
            menuOn = null
            entry.run(it.window)
        }
        icon(entry.icon) { size(20.px); stroke(1.8f); flexNone(); color(color) }
        text(entry.label) { size(15.px); color(color); pr(8.px) }
    }

    private fun react(chat: Chat, message: Message, emoji: String) {
        menuOn = null
        model.react(chat.id, message.id, emoji)
    }

    private fun Div.emojiButton(emoji: String, chosen: Boolean = false, pick: () -> Unit) = div {
        id("emoji-$emoji"); size(44.px); row(); center(); flexNone(); inside(14f); role(Role.Button); label(emoji); cursorPointer(); focusable(); keepFocus()
        if (chosen) bg(ChatColors.of(theme).mine)
        hover { bg(theme.palette.text.withAlpha(0.06f)) }
        active { bg(theme.palette.text.withAlpha(0.12f)) }
        onClick { pick() }
        text(emoji) { size(24.px) }
    }

    private fun Div.emojiGrid(pick: (String) -> Unit) {
        for (line in ALL_EMOJI.chunked(7)) div { row(); flexNone(); for (emoji in line) emojiButton(emoji) { pick(emoji) } }
    }

    /** What lies above bubbles of the same colour needs an edge: a hairline, as the look has no soft shadows. */
    private fun Div.raisedEdge() = border(1.px, theme.palette.text.withAlpha(0.12f))

    // -----------------------------------------------------------------------------------------

    // How the picture shown large lies on the screen, and how large it is there.
    private var zoom by state(PhotoZoom())

    /** A picture as large as the window has room for. Two taps, two fingers or the wheel bring it closer. */
    private fun Div.pictureViewer(chat: Chat) {
        val message = viewing
        val room = contentSize()
        popover(message != null, onClose = { viewing = null }, placement = Placement.Center, modal = true, scrimColor = Color.Black.withAlpha(0.94f)) {
            if (message == null) return@popover
            val stage = Size(room.width - 2 * EDGE, room.height - 2 * EDGE - VIEWER_FOOT - (if (message.text.isEmpty()) 0f else VIEWER_WORDS))
            val sample = message.picture
            val fit = if (sample != null) fitted(5, 3, stage) else fitted(message.file?.width ?: 0, message.file?.height ?: 0, stage)
            // Where a pointer is, from the middle of the stage.
            fun Point.from(bounds: Rect) = Point(x - bounds.left - stage.width / 2, y - bounds.top - stage.height / 2)
            id("viewer"); col(); itemsCenter()
            div {
                id("large"); relative(); w(stage.width.px); h(stage.height.px); flexNone(); overflowHidden(); role(Role.Image); label(sample?.label ?: "Picture")
                onDrag { zoom = zoom.panned(it.deltaX, it.deltaY, fit, stage).first }
                onPinch { event ->
                    if (event.phase != GesturePhase.Move) return@onPinch
                    val at = event.position.from(event.bounds)
                    zoom = zoom.about(at.x, at.y, zoom.scale * event.scale, fit, stage).panned(event.panX, event.panY, fit, stage).first
                }
                onScrollWheel(fingers = false) { event ->
                    val at = event.position.from(event.bounds)
                    zoom = zoom.about(at.x, at.y, zoom.scale * if (event.deltaY < 0) WHEEL_STEP else 1 / WHEEL_STEP, fit, stage)
                }
                onClick { event ->
                    val at = event.position.from(event.bounds)
                    if (event.clickCount == 2) zoom = if (zoom.zoomed) PhotoZoom() else zoom.about(at.x, at.y, DOUBLE_TAP_ZOOM, fit, stage)
                }
                div {
                    val width = fit.width * zoom.scale
                    val height = fit.height * zoom.scale
                    absolute(); left(((stage.width - width) / 2 + zoom.x).px); top(((stage.height - height) / 2 + zoom.y).px); w(width.px); h(height.px)
                    if (sample != null) canvas({ absolute(); inset(0.px) }) { paint(sample) } else {
                        // The small one until the whole one is here.
                        Kpui.images.cached(model.picture(chat.id, message, whole = false).key)?.let { img(it) { absolute(); inset(0.px); fit(ObjectFit.Contain) } }
                        chatPicture(model, model.picture(chat.id, message, whole = true), ObjectFit.Contain)
                    }
                }
            }
            if (message.text.isNotEmpty()) {
                div { h(VIEWER_WORDS.px); row(); center(); flexNone(); text(message.text) { size(15.px); color(Color.White); textCenter(); maxLines(2) } }
            }
            div {
                row(); itemsCenter(); gap(8.px); h(VIEWER_FOOT.px); flexNone()
                if (message.file != null && message.isOut && model.saves) viewerButton("save-picture", if (message.id in model.saving) "Saving…" else "Save") { model.save(chat.id, message, it.window) }
                viewerButton("close-viewer", "Close") { viewing = null }
            }
        }.motion(theme.motion.dialog)
    }

    private fun Div.viewerButton(key: String, words: String, press: (MouseEvent) -> Unit) = button(words) {
        id(key); bg(Color.White.withAlpha(0.16f)); textColor(Color.White); hover { bg(Color.White.withAlpha(0.24f)) }
        onClick { press(it) }
    }

    private companion object {
        /** The composer's field and the button beside it. */
        const val CONTROL_HEIGHT = 50

        /** As wide as a conversation gets: lines across a whole monitor are hard to follow. */
        const val COLUMN = 860

        /** How long the message a jump led to stays ringed. */
        const val FOUND_MILLIS = 1_600L
        const val MOST_ANSWERS = 6

        /** How far a message is pulled aside before lifting the finger answers it, and how long it takes back. */
        const val PULL_FAR = 56f
        const val PULL_MILLIS = 180
        const val SIGN_WIDTH = 34f

        /** From one bar of a recording's loudness to the next. */
        const val WAVE_STEP = 6f

        /** How many rows before the first one its older messages are asked for: more than a screen. */
        const val OLDER_AHEAD = 30

        /** How far a popover stays from the window's edges. */
        const val EDGE = 8f

        /** The room under a picture shown large, for its words and for the buttons. */
        const val VIEWER_WORDS = 52f
        const val VIEWER_FOOT = 60f
        const val WHEEL_STEP = 1.15f
        const val GAP = 8f
        const val EMOJI_BAR = 56f
        const val EMOJI_HEIGHT = 5 * 44f + 16f

        val QUICK_EMOJI = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")
        val ALL_EMOJI = listOf(
            "😀", "😂", "🙂", "😉", "😊", "😍", "😘", "🤗", "🤔", "😅", "😎", "🥳", "😴", "😮",
            "😢", "😭", "😡", "🙈", "👍", "👎", "👏", "🙏", "💪", "👋", "❤️", "💚", "🔥", "✨",
            "🎉", "🎶", "☀️", "🌙", "🌧️", "☕", "🍕",
        )
    }
}
