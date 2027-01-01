package dev.kpui.examples.apps.chat

import dev.kpui.*
import dev.kpui.backend.SavePlace
import dev.kpui.examples.apps.Dates
import dev.kpui.examples.apps.messages.MessageAudio
import dev.kpui.examples.apps.messages.MessagePart
import dev.kpui.examples.apps.messages.VoiceListener
import dev.kpui.examples.apps.messages.VoiceModel
import dev.kpui.examples.apps.messages.VoicePlayer
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * What the messenger's screens show and do. The chats, the people and the account are the
 * [backend]'s; kept here is what belongs to the screen: which chat is open, what is typed and
 * not sent, the search, the voice message that plays. What the user prefers is in [settings].
 */
class ChatModel(
    val backend: ChatBackend = FakeChatBackend(),
    private val settings: SettingsStore = SettingsStore.inMemory(),
    private val alerting: ChatAlerts? = null,
    /** Where a file with all chats can go; `null` where the user can't keep files. */
    private val place: SavePlace? = null,
    /** What voice messages are recorded and played with; `null` where that can't be done. */
    private val sound: ChatSound? = null,
) : Entity() {
    /** What [backend] held last. */
    private var held by state(backend.state.value)

    /** The clock and the calendar the messages' times are shown in. */
    val dates: Dates get() = backend.dates

    val chats: List<Chat> get() = held.chats

    private var following: Job? = null

    /**
     * Shows from now on what comes in by itself. The view calls it when it is made: by then the
     * window has set the clock its coroutines run on.
     */
    fun follow() {
        if (following != null) return
        following = launch { backend.state.collect { take() } }
        if (alerting != null) launch { alerting.state.collect { alerts = it } }
    }

    private fun take() {
        val wasOffline = held.offline
        held = backend.state.value
        if (wasOffline && !held.offline) picturesAgain()
        openWanted()
        opened?.let(::markNew)
        // What comes into the open chat is read there, if somebody looks.
        if (!watched) return
        val open = selected ?: return
        if (open.unread > 0) {
            backend.markRead(open.id, tellOthers = readTicks)
            held = backend.state.value
        }
    }

    /**
     * Whether the user has the chats before them. While they don't, in an app in the background or
     * a window behind another one, what comes into the open chat stays unread: nobody is told that
     * it was read, and a notification says it. Coming back reads it, with a line above the first.
     */
    var watched = true
        set(value) {
            if (field == value) return
            field = value
            if (!value) return
            selected?.let(::missed)
            take()
        }

    // What came into [chat] unseen is marked in it, until it is left again.
    private fun missed(chat: Chat) {
        if (chat.unread == 0) return
        newSince = null
        opened = chat.last?.let { Opened(chat.id, it.id, chat.unread) }
    }

    // Of the commands. It is not the entity's scope, because they start in the caller's place.
    private var commands: CoroutineScope? = null

    /**
     * Has the backend do something, and says so if it could not. It begins at once and not in
     * the next turn of the event loop, so what the backend changes right away is in the same frame.
     */
    private fun ask(command: suspend () -> Unit): Job =
        commandScope().launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                command()
            } catch (problem: ChatProblem) {
                say(problem.message)
            }
            take()
        }

    private fun commandScope(): CoroutineScope =
        commands ?: CoroutineScope(SupervisorJob() + Kpui.uiDispatcher).also { commands = it }

    override fun release() {
        cancelRecording()
        voice.release()
        super.release()
        commands?.cancel()
        backend.close()
    }

    /** The open conversation; `null` shows the list alone on a phone. */
    var selectedId by state<String?>(null)
        private set

    var search by state("")

    /** Which chats the list shows, besides [search]. */
    var filter by state(ChatFilter.All)

    /** What is typed but not sent, per chat. */
    var drafts by state(emptyMap<String, String>())
        private set

    /** The chats that match [search] and [filter], most recent first. */
    val visibleChats: List<Chat>
        get() {
            val query = search.trim()
            val filter = filter
            return chats.filter { chat ->
                when (filter) {
                    ChatFilter.All -> true
                    // The open one stays in the list, though opening it has read it.
                    ChatFilter.Unread -> chat.unread > 0 || chat.id == selectedId
                    ChatFilter.Groups -> chat.group
                } && (query.isEmpty() || chat.name.contains(query, ignoreCase = true) || chat.messages.any { it.matches(query) })
            }
        }

    val selected: Chat? get() = chats.firstOrNull { it.id == selectedId }

    /** The conversation a window shows that always shows one: [selected], else the newest. */
    val shown: Chat? get() = selected ?: chats.firstOrNull()

    // -----------------------------------------------------------------------------------------
    // Where the user is
    // -----------------------------------------------------------------------------------------

    /** The chosen tab. */
    var tab by state(ChatTab.Chats)
        private set

    /** The page above the tabs, if one is open. */
    var page by state<ChatPage?>(null)
        private set

    /** The first message the open chat had not shown before, and how many came with it. */
    var newSince by state<Pair<String, Int>?>(null)
        private set

    /** Opens [tab], back at its start. */
    fun show(tab: ChatTab) {
        this.tab = tab
        page = null
    }

    /** Opens [page] above the tabs. */
    fun open(page: ChatPage) {
        this.page = page
        // Without an answer the page shows whom it knows.
        val about = shown?.takeIf { page == ChatPage.Info && it.group }
        if (about != null) commandScope().launch {
            try {
                backend.loadPeople(about.id)
            } catch (_: ChatProblem) {
            }
        }
    }

    /** One page back. */
    fun closePage() {
        page = null
    }

    fun select(id: String) {
        val chat = chats.firstOrNull { it.id == id } ?: return
        wanted = null
        page = null
        if (id != selectedId) {
            stopComposing()
            newSince = null
            opened = null
            missed(chat)
        }
        selectedId = id
        take()
    }

    /** The chat that was opened with [unread] new messages, the last of them [last]. */
    private class Opened(val chatId: String, val last: String, val unread: Int)

    // Until the first new message is found: of many, it may still have to come from the server.
    private var opened: Opened? = null

    private fun markNew(it: Opened) {
        val messages = chats.firstOrNull { chat -> chat.id == it.chatId }?.messages ?: return
        val first = messages.indexOfFirst { message -> message.id == it.last } - it.unread + 1
        if (first < 0) return
        newSince = messages[first].id to it.unread
        opened = null
    }

    /** Opens the chat that a notification is about, or with `null` the list. After a start it opens once it is there. */
    fun showFromOutside(id: String?) {
        wanted = null
        if (id == null) {
            closeChat()
            show(ChatTab.Chats)
        } else {
            wanted = id
            openWanted()
        }
    }

    private var wanted: String? = null

    private fun openWanted() {
        val id = wanted ?: return
        if (chats.none { it.id == id }) return
        wanted = null
        select(id)
    }

    /** Back to the list on a phone. */
    fun closeChat() {
        stopComposing()
        opened = null
        newSince = null
        // What still waits for the server is not needed any more.
        selectedId?.let { loadingOlder.remove(it) }?.cancel()
        selectedId = null
    }

    // The chats whose older messages are on their way.
    private val loadingOlder = HashMap<String, Job>()

    /** Gets the messages before the first one that is here, if there are any. The view asks ahead of the user. */
    fun loadOlder(chatId: String) {
        if (chatId in loadingOlder || chats.firstOrNull { it.id == chatId }?.older != true) return
        // Not at once: the view asks while it is laid out.
        val job = commandScope().launch(start = CoroutineStart.LAZY) {
            var wait = OLDER_AGAIN
            while (true) {
                try {
                    backend.loadOlder(chatId)
                    break
                } catch (_: ChatProblem) {
                    // The top of the chat says that they are missing; that is enough.
                    delay(wait)
                    wait = minOf(wait * 2, OLDER_AGAIN_AT_MOST)
                }
                if (chatId != shown?.id) break
            }
            loadingOlder -= chatId
            take()
        }
        loadingOlder[chatId] = job
        job.start()
    }

    private fun stopComposing() {
        tellTyping(null)
        cancelEditing()
        replyingTo = null
        cancelRecording()
        voice.stop()
    }

    // -----------------------------------------------------------------------------------------
    // Writing
    // -----------------------------------------------------------------------------------------

    /** The message the next one answers. */
    var replyingTo by state<String?>(null)
        private set

    /** The message being changed: the composer holds its text. */
    var editing by state<String?>(null)
        private set

    // What stood in the composer before a message was edited in it.
    private var draftBeforeEditing: Pair<String, String>? = null

    fun draft(chatId: String): String = drafts[chatId].orEmpty()

    fun setDraft(chatId: String, text: String) {
        drafts = drafts + (chatId to text)
        tellTyping(if (text.isEmpty()) null else chatId)
        // Whoever stops in the middle of a sentence is not writing any more.
        pause?.cancel()
        pause = if (typingIn == null) null else launch {
            delay(PAUSE_MILLIS)
            tellTyping(null)
        }
    }

    private var pause: Job? = null

    // The chat whose people were told that the user is writing.
    private var typingIn: String? = null

    private fun tellTyping(chatId: String?) {
        val now = if (showsTyping) chatId else null
        if (now == typingIn) return
        typingIn?.let { backend.setTyping(it, false) }
        now?.let { backend.setTyping(it, true) }
        typingIn = now
    }

    /** The next message sent answers [messageId]. */
    fun replyTo(messageId: String) {
        cancelEditing()
        replyingTo = messageId
    }

    fun cancelReply() {
        replyingTo = null
    }

    /** Puts the user's own message [messageId] into the composer to change it. */
    fun edit(chatId: String, messageId: String) {
        val message = message(chatId, messageId) ?: return
        if (!message.mine || message.deleted || editing == messageId) return
        cancelEditing()
        replyingTo = null
        draftBeforeEditing = chatId to draft(chatId)
        editing = messageId
        setDraft(chatId, message.text)
    }

    /** Leaves the message as it was, and the composer with what was in it before. */
    fun cancelEditing() {
        if (editing == null) return
        editing = null
        draftBeforeEditing?.let { (chatId, text) -> setDraft(chatId, text) }
        draftBeforeEditing = null
    }

    /**
     * Sends the draft of [chatId]. While a message is edited, the draft takes its place instead.
     */
    fun send(chatId: String) {
        val text = draft(chatId).trim()
        if (editing == null && attached(chatId).isNotEmpty()) return sendAttached(chatId, text)
        if (text.isEmpty()) return
        val edited = editing
        if (edited != null) {
            if (message(chatId, edited)?.text != text) ask { backend.edit(chatId, edited, text) }
            cancelEditing()
            return
        }
        val message = NewMessage(text, replyTo = replyingTo)
        replyingTo = null
        drafts = drafts - chatId
        post(chatId, message)
    }

    /** Sends [picture] with the draft as its caption. */
    fun sendPicture(chatId: String, picture: SamplePicture) {
        val caption = if (editing == null) draft(chatId).trim() else ""
        if (editing == null) drafts = drafts - chatId
        post(chatId, NewMessage(caption, replyTo = replyingTo, picture = picture))
        replyingTo = null
    }

    /** A file that is picked and not sent yet. It is [ready] once it was read. */
    data class Attached(val id: Int, val chatId: String, val name: String, val ready: ReadyFile? = null)

    private var attached by state(emptyList<Attached>())
    private var attachedIds = 0

    /** What goes into [chatId] with the next message. */
    fun attached(chatId: String): List<Attached> = attached.filter { it.chatId == chatId }

    /** Has the user pick files over [window], pictures and videos or, as [originals], any file. */
    fun attach(chatId: String, window: Window, originals: Boolean) {
        ask { attach(chatId, window.pickFiles(if (originals) emptyList() else listOf("image/*", "video/*"), multiple = true), originals) }
    }

    /** Puts [files] beside the draft of [chatId]; as [originals] nothing is changed or left out of them. */
    fun attach(chatId: String, files: List<PickedFile>, originals: Boolean) {
        val room = MOST_ATTACHED - attached(chatId).size
        if (files.size > room) say("Up to $MOST_ATTACHED files go at once")
        val new = files.take(room).map { it to Attached(attachedIds++, chatId, it.name) }
        attached = attached + new.map { it.second }
        ask {
            // One after the other: a photo of a phone takes a hundred megabytes while it is made smaller.
            for ((file, one) in new) {
                if (attached.none { it.id == one.id }) continue
                try {
                    val ready = backend.prepare(file, originals)
                    attached = attached.map { if (it.id == one.id) it.copy(ready = ready) else it }
                } catch (problem: ChatProblem) {
                    detach(one.id)
                    say(problem.message)
                }
            }
        }
    }

    /** Puts the files at [paths], dropped on the chat, beside its draft; pictures without the place they were taken, like those that are picked. */
    fun attachDropped(chatId: String, paths: List<String>) = ask {
        val files = withContext(Dispatchers.Default) {
            paths.map(::File).filter { it.isFile }.map { file ->
                PickedFile(file.name, file.length(), ChatFile.typeOf(file.name)) { withContext(Dispatchers.Default) { file.readBytes() } }
            }
        }
        if (files.size < paths.size) say("Folders can't be sent")
        if (files.isNotEmpty()) attach(chatId, files, originals = false)
    }

    fun detach(id: Int) {
        attached = attached.filter { it.id != id }
    }

    /** Whether something is still read that the next message to [chatId] takes along. */
    fun attaching(chatId: String): Boolean = attached(chatId).any { it.ready == null }

    // The words are those of a single picture. Several come first, and then what is said about them.
    private fun sendAttached(chatId: String, text: String) {
        val files = attached(chatId).map { it.ready ?: return }
        val reply = replyingTo
        attached = attached.filter { it.chatId != chatId }
        replyingTo = null
        drafts = drafts - chatId
        if (files.size == 1) return post(chatId, NewMessage(text, replyTo = reply, file = files[0]))
        for (file in files) post(chatId, NewMessage("", file = file))
        if (text.isNotEmpty()) post(chatId, NewMessage(text, replyTo = reply))
    }

    /** Asks the chat [question]; empty [answers] are left out. `false` when that leaves nothing to pick from. */
    fun sendPoll(chatId: String, question: String, answers: List<String>): Boolean {
        val options = answers.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (question.isBlank() || options.size < 2) return false
        post(chatId, NewMessage("", poll = Poll(question.trim(), options.map { PollOption(it) })))
        return true
    }

    private fun post(chatId: String, message: NewMessage) {
        if (chats.none { it.id == chatId }) return
        opened = null
        newSince = null
        tellTyping(null)
        // A wide window shows the newest chat before one is picked; writing there picks it.
        if (selectedId == null) selectedId = chatId
        backend.send(chatId, message)
        take()
    }

    /** Sends a message again that did not get through. */
    fun retry(chatId: String, messageId: String) {
        backend.retry(chatId, messageId)
        take()
    }

    // -----------------------------------------------------------------------------------------
    // What can be done with a message
    // -----------------------------------------------------------------------------------------

    /** The message [messageId] of [chatId], if both exist. */
    fun message(chatId: String, messageId: String): Message? =
        chats.firstOrNull { it.id == chatId }?.messages?.firstOrNull { it.id == messageId }

    /** Puts [emoji] under a message, instead of another one of the user's, or takes it away again. */
    fun react(chatId: String, messageId: String, emoji: String) = ask { backend.react(chatId, messageId, emoji) }

    /** Takes back the user's own message, for everyone in the chat. */
    fun delete(chatId: String, messageId: String) {
        if (editing == messageId) cancelEditing()
        if (replyingTo == messageId) replyingTo = null
        if (voice.key == messageId) voice.stop()
        if (message(chatId, messageId)?.mine == true) ask { backend.delete(chatId, messageId) }
    }

    /** Picks an answer of a poll, or takes the pick back. */
    fun vote(chatId: String, messageId: String, option: Int) {
        val message = message(chatId, messageId) ?: return
        val poll = message.poll ?: return
        // What the others don't have yet can't be answered.
        if (!message.isOut || poll.ended) return
        if (poll.voted(option) == poll) return say("You can pick up to ${poll.most} answers.")
        ask { backend.vote(chatId, messageId, option) }
    }

    /** Ends the user's own poll: nobody can vote any more. */
    fun endPoll(chatId: String, messageId: String) = ask { backend.endPoll(chatId, messageId) }

    /** The picture of [message], small as in its bubble or [whole]. */
    internal fun picture(chatId: String, message: Message, whole: Boolean) = ChatPicture(backend, chatId, message.id, whole) {
        missing += it
        notify()
    }

    // The pictures that could not be had. The loader of the pictures asks for each only once.
    private val missing = HashSet<Any>()

    /** The [picture] of a person or a group, or `null` when it could not be had. */
    internal fun face(picture: String): ImageRequest? = if (FacePicture.Key(picture) in missing) null else FacePicture(backend, picture) {
        missing += it
        notify()
    }

    /** Tries the pictures again that could not be had. */
    internal fun picturesAgain() {
        if (missing.isEmpty()) return
        missing.forEach(Kpui.images::forget)
        missing.clear()
        notify()
    }

    /** Whether [save] can keep a file here. */
    val saves: Boolean get() = place != null

    /** The messages whose file is on its way to a place of the user's. */
    var saving by state(emptySet<String>())
        private set

    /** Keeps the file of [message] where the user says over [window]. */
    fun save(chatId: String, message: Message, window: Window) {
        val place = place ?: return
        val file = message.file ?: return
        if (message.id in saving) return
        ask {
            try {
                val written = place.save(window, file.name) { out ->
                    saving = saving + message.id
                    val bytes = backend.file(chatId, message.id)
                    withContext(Dispatchers.Default) { out.write(bytes) }
                }
                if (written) say("Saved")
            } catch (_: IOException) {
                say("The file could not be written. Is there enough room for it?")
            } finally {
                saving = saving - message.id
            }
        }
    }

    /** Files from another app, while the list asks which chat they go to. */
    var sharing by state<List<PickedFile>>(emptyList())
        private set

    /** Asks the list for the chat [files] go to. */
    fun share(files: List<PickedFile>) {
        if (files.isEmpty()) return
        askForChat()
        forwarding = null
        sharing = files
    }

    /** Whether the list asks for a chat that something goes to. */
    val asksForChat: Boolean get() = forwarding != null || sharing.isNotEmpty()

    /** What goes to the chat that the list asks for, in one line. */
    val goesOn: String get() = forwarding?.summary ?: sharing.singleOrNull()?.name ?: "${sharing.size} files"

    /** The message on its way to another chat, while the list asks which. */
    var forwarding by state<Message?>(null)
        private set

    private var forwardingFrom: String? = null

    /** Asks the list for the chat [message] goes to. */
    fun forward(message: Message) {
        forwardingFrom = chats.firstOrNull { chat -> chat.messages.any { it.id == message.id } }?.id
        askForChat()
        sharing = emptyList()
        forwarding = message
    }

    private fun askForChat() {
        closeChat()
        show(ChatTab.Chats)
        search = ""
        filter = ChatFilter.All
    }

    fun cancelForwarding() {
        forwarding = null
        sharing = emptyList()
    }

    /** Sends the message being forwarded to [chatId] and opens it. Files from another app wait there for the user's words. */
    fun forwardTo(chatId: String) {
        val files = sharing
        sharing = emptyList()
        if (files.isNotEmpty()) {
            select(chatId)
            return attach(chatId, files, originals = false)
        }
        val message = forwarding ?: return
        forwarding = null
        val from = forwardingFrom
        select(chatId)
        if (message.file != null) {
            ask {
                val file = backend.again(from ?: return@ask, message.id)
                post(chatId, NewMessage(message.text, file = file, voice = message.voice, forwarded = true))
            }
            return
        }
        post(
            chatId,
            NewMessage(
                message.text, picture = message.picture, voice = message.voice,
                poll = message.poll?.again(), forwarded = true,
            ),
        )
    }

    // -----------------------------------------------------------------------------------------
    // Voice messages
    // -----------------------------------------------------------------------------------------

    /** The voice message that plays or was stopped, by the id of its message, and how far it is. */
    val voice = VoiceModel(object : MessageAudio {
        override fun player(key: String, listener: VoiceListener): VoicePlayer? {
            val chat = selected ?: return null
            val message = chat.messages.firstOrNull { it.id == key } ?: return null
            if (message.file == null) return SilentPlayer(message.voice?.millis ?: 0, listener)
            return FetchedPlayer(sound ?: return null, chat.id, message, listener)
        }
    }, onEnded = ::playWhatFollows)

    /**
     * After the voice message [key] the one right behind it plays, as somebody who says a lot says
     * it in several. Anything else in between ends that: it may be what the next one is about.
     */
    private fun playWhatFollows(key: String) {
        // Not from inside the player that has just ended: starting the next one frees it.
        launch {
            if (voice.key != key || voice.playing) return@launch
            val messages = selected?.messages ?: return@launch
            val at = messages.indexOfFirst { it.id == key }
            if (at >= 0) messages.getOrNull(at + 1)?.sound()?.let(voice::play)
        }
    }

    /** Plays the voice message of the open chat, or stops it where it is. */
    fun play(message: Message) {
        // It may only have been the network.
        if (voice.key == message.id && voice.failed) voice.stop()
        voice.toggle(message.sound() ?: return)
    }

    /** Goes to [part] of the voice message, 0 its start and 1 its end. */
    fun playFrom(message: Message, part: Float) {
        val sound = message.sound() ?: return
        val length = if (voice.key == message.id && voice.duration > 0) voice.duration else sound.durationMillis
        voice.seek(sound, (part.coerceIn(0f, 1f) * length).toLong())
    }

    private fun Message.sound(): MessagePart.Audio? = voice?.let { MessagePart.Audio(id, durationMillis = it.millis) }

    /** A sample has no sound: it only takes its time. */
    private inner class SilentPlayer(private val millis: Long, private val listener: VoiceListener) : VoicePlayer {
        override var position = 0L
            private set
        private var playing: Job? = null

        override fun play() {
            playing?.cancel()
            playing = launch {
                while (position < millis) {
                    delay(SOUND_STEP)
                    position = minOf(position + SOUND_STEP, millis)
                }
                listener.ended()
            }
        }

        override fun pause() {
            playing?.cancel()
        }

        override fun seekTo(millis: Long) {
            position = millis
        }

        override fun release() = pause()
    }

    /** Gets the sound of [message] first, and then does what it was asked for meanwhile. */
    private inner class FetchedPlayer(sound: ChatSound, chatId: String, message: Message, private val listener: VoiceListener) : VoicePlayer {
        private var player: VoicePlayer? = null
        private var wanted = false
        private var from = 0L

        private val fetching = launch {
            val bytes = try {
                backend.file(chatId, message.id)
            } catch (problem: ChatProblem) {
                listener.failed()
                say(problem.message)
                return@launch
            }
            player = sound.player(bytes, message.file?.type, listener).also {
                if (from > 0) it.seekTo(from)
                if (wanted) it.play()
            }
        }

        override val position: Long get() = player?.position ?: from

        override fun play() {
            wanted = true
            player?.play()
        }

        override fun pause() {
            wanted = false
            player?.pause()
        }

        override fun seekTo(millis: Long) {
            from = millis
            player?.seekTo(millis)
        }

        override fun release() {
            fetching.cancel()
            player?.release()
        }
    }

    /** Whether voice messages can be recorded. */
    val records: Boolean get() = sound != null || sendsMore

    /** Whether the microphone's bar stands where the composer was. */
    var recording by state(false)
        private set

    /** How long the recording is. */
    var recordedMillis by state(0L)
        private set

    /** How loud it was lately, oldest first, each 0 to 1; empty for a sample, which nobody hears. */
    var recordedWave by state(emptyList<Float>())
        private set

    private var recorder: Job? = null
    private var heard: ChatSound.Recording? = null

    fun startRecording() {
        if (recorder != null) return
        // It would be heard in the recording.
        voice.pause()
        recorder = launch {
            try {
                heard = sound?.record()
            } catch (problem: ChatProblem) {
                recorder = null
                say(problem.message)
                return@launch
            }
            recordedMillis = 0
            recordedWave = emptyList()
            recording = true
            while (true) {
                delay(SOUND_STEP)
                val heard = heard
                if (heard == null) recordedMillis += SOUND_STEP
                else if (heard.millis != recordedMillis) {
                    recordedMillis = heard.millis
                    recordedWave = (recordedWave + heard.loudness).takeLast(RECENT)
                }
            }
        }
    }

    /** Listens no longer, but keeps the recording: the app is out of sight, where the system lets nobody listen. */
    fun holdRecording() {
        heard?.hold()
        // The user may be asked for the microphone still.
        if (!recording) stopRecording()
    }

    fun cancelRecording() {
        heard?.cancel()
        stopRecording()
    }

    private fun stopRecording() {
        recorder?.cancel()
        recorder = null
        heard = null
        recording = false
    }

    /** Ends the recording and sends it. One shorter than a second was a slip and is dropped. */
    fun sendRecording(chatId: String) {
        val millis = recordedMillis
        val said = heard
        if (!recording || millis < 1_000) return cancelRecording()
        val replyTo = replyingTo
        stopRecording()
        replyingTo = null
        if (said == null) return post(chatId, NewMessage("", replyTo = replyTo, voice = Voice(millis)))
        ask {
            val recorded = said.end()
            post(chatId, NewMessage("", replyTo = replyTo, voice = recorded.voice, file = recorded.file))
        }
    }

    // -----------------------------------------------------------------------------------------
    // Chats and people
    // -----------------------------------------------------------------------------------------

    /** Who wants to write to the user, or have them in a group, and waits for a yes. */
    val invites: List<Invite> get() = held.invites

    /** Whether [chats] is what the server has, or still on its way. */
    val chatsKnown: Boolean get() = held.chatsKnown

    /** Whether the server can't be reached at the moment. */
    val offline: Boolean get() = held.offline

    /** What the user has to do before the chats can be here. */
    val waitsFor: String? get() = held.waitsFor

    /** Whether a server only ever sees messages that it can't read. */
    val encrypts: Boolean get() = backend.encrypts

    /** Whether these are the samples, which have pictures of their own to send. */
    val sendsMore: Boolean get() = held.sendsMore

    /** The contacts who got an invitation from here. */
    var invited by state(emptySet<String>())
        private set

    /** The people whose device the user compared emoji with. */
    val checked: Set<String> get() = held.checked

    /** Says yes: the chat stands on top of the list. */
    fun accept(invite: Invite) = ask { backend.accept(invite) }

    fun decline(invite: Invite) = ask {
        backend.decline(invite)
        say(if (invite.group == null) "${invite.from.name} can't write to you" else "You are not in ${invite.group}")
    }

    /** Everyone already here, by name, that [query] finds. */
    fun peopleHere(query: String): List<Person> = held.people.filter { it.found(query) }

    /** Who else on the server [lookFor] found. */
    var found by state(emptyList<Person>())
        private set
    private var looking: Job? = null

    /** Asks the server for people called [query], once the user stops typing. */
    fun lookFor(query: String) {
        looking?.cancel()
        found = emptyList()
        // A link is nobody's name, and no server has to see it before the user follows it.
        if (query.trim().length < LEAST_TO_LOOK_FOR || isGroupLink(query)) return
        looking = launch {
            delay(LOOK_MILLIS)
            val people = try {
                backend.findPeople(query.trim())
            } catch (_: ChatProblem) {
                // Those who are known already are there all the same.
                return@launch
            }
            found = people.filter { one -> one.address != me.address && held.people.none { it.address == one.address } }
        }
    }

    /** The contacts who are not here yet, that [query] finds. */
    fun contacts(query: String): List<Person> = held.contacts.filter { it.found(query) }

    private fun Person.found(query: String): Boolean =
        name.contains(query.trim(), ignoreCase = true) || address.contains(query.trim(), ignoreCase = true)

    /** Opens the chat with [person], a new one if there is none yet. */
    fun write(person: Person) = ask { showChat(backend.chatWith(person)) }

    /** The picture of the group that is about to be made. */
    var groupPicture by state<ReadyFile?>(null)
        private set

    /** Whether [groupPicture] is being read. */
    val readingGroupPicture: Boolean get() = readingGroup != null

    private var readingGroup by state<Job?>(null)

    /** Has the user pick a picture over [window] for the group that is about to be made. */
    fun pickGroupPicture(window: Window) = ask {
        val file = window.pickFiles(listOf("image/*"), multiple = false).firstOrNull() ?: return@ask
        dropGroupPicture()
        readingGroup = currentCoroutineContext().job
        try {
            groupPicture = backend.prepare(file, original = false).takeIf { it.small != null } ?: throw ChatProblem("${file.name} can't be shown here. Choose another picture.")
        } finally {
            if (readingGroup == currentCoroutineContext().job) readingGroup = null
        }
    }

    fun dropGroupPicture() {
        readingGroup?.cancel()
        readingGroup = null
        groupPicture = null
    }

    /** Makes a group of [people], with the picture that was picked for it, and opens it. */
    fun newGroup(name: String, people: List<Person>) {
        if (people.isEmpty()) return
        val picture = groupPicture?.run { PickedFile(about.name, about.size, about.type) { bytes } }
        dropGroupPicture()
        ask { showChat(backend.newGroup(name.trim().ifEmpty { people.joinToString(", ") { it.firstName } }, people, picture)) }
    }

    fun renameGroup(chatId: String, name: String) {
        if (name.isNotBlank() && name.trim() != chats.firstOrNull { it.id == chatId }?.name) ask { backend.renameGroup(chatId, name.trim()) }
    }

    fun addPeople(chatId: String, people: List<Person>) {
        if (people.isNotEmpty()) ask { backend.addPeople(chatId, people) }
    }

    fun removePerson(chatId: String, person: Person) = ask { backend.removePerson(chatId, person) }

    fun setAdmin(chatId: String, person: Person, admin: Boolean) = ask { backend.setAdmin(chatId, person, admin) }

    fun setModerator(chatId: String, person: Person, moderator: Boolean) = ask { backend.setModerator(chatId, person, moderator) }

    fun keepOut(chatId: String, person: Person) = ask { backend.keepOut(chatId, person) }

    fun letIn(chatId: String, person: Person) = ask { backend.letIn(chatId, person) }

    fun setOpen(chatId: String, open: Boolean, asksFirst: Boolean = false) = ask { backend.setOpen(chatId, open, asksFirst) }

    /** Whether [text] is a link to a group, which [joinGroup] follows. */
    fun isGroupLink(text: String): Boolean = backend.isGroupLink(text.trim())

    /** Comes into the group that [link] leads to, and shows it; or shows that the user waits to be let in. */
    fun joinGroup(link: String) = ask {
        val chatId = backend.join(link.trim())
        if (chatId != null) return@ask showChat(chatId)
        take()
        tab = ChatTab.Chats
        say("You asked to join. You are in once somebody there says yes.")
    }

    /** The groups the user asked to be let into. */
    val requests: List<JoinRequest> get() = held.requests

    fun takeBack(request: JoinRequest) = ask { backend.takeBack(request) }

    /** Whether a new picture of the user or of a group is on its way to the server. */
    var changingPicture by state(false)
        private set

    /** Has the user pick a picture over [window], for the group [chatId] or with `null` for themselves. */
    fun pickFace(chatId: String?, window: Window) = ask {
        window.pickFiles(listOf("image/*"), multiple = false).firstOrNull()?.let { setFace(chatId, it) }
    }

    /** Takes the picture in [file] for the group [chatId] or for the user, or none. */
    suspend fun setFace(chatId: String?, file: PickedFile?) {
        if (changingPicture) return
        changingPicture = true
        try {
            if (chatId == null) backend.setPicture(file) else backend.setGroupPicture(chatId, file)
        } finally {
            changingPicture = false
        }
    }

    fun dropFace(chatId: String?) = ask { setFace(chatId, null) }

    /** Opens a chat the backend has just made or found. */
    private fun showChat(chatId: String) {
        take()
        tab = ChatTab.Chats
        select(chatId)
    }

    fun invite(person: Person) = ask {
        backend.invite(person)
        invited = invited + person.name
        say("${person.firstName} gets your invitation")
    }

    /** The comparing of emoji that is under way, whoever began it. */
    val comparing: Comparing? get() = held.comparing

    /** Asks [person] to compare emoji, or with `null` the user's other devices. */
    fun compare(person: Person?) = ask { backend.compare(person) }

    /** Says yes to whoever asks to compare. */
    fun acceptComparing() = ask { backend.acceptComparing() }

    /** What the user says about the emoji on both screens. */
    fun emojiMatch(same: Boolean) = ask {
        val with = comparing?.with
        if (!same) backend.emojiDiffer()
        else if (backend.emojiMatch()) say(if (with == null) "Your devices know each other now" else "${with.firstName} is checked")
    }

    fun stopComparing() = ask { backend.stopComparing() }

    fun setMuted(chatId: String, muted: Boolean) = ask { backend.setMuted(chatId, muted) }

    fun markAllRead() {
        for (chat in chats) if (chat.unread > 0) backend.markRead(chat.id, tellOthers = readTicks)
        take()
    }

    /** Leaves a group or deletes a chat: it is gone from this device. */
    fun remove(chatId: String) {
        val chat = chats.firstOrNull { it.id == chatId } ?: return
        ask {
            backend.leave(chatId)
            if (chatId == selectedId) closeChat()
            page = null
            drafts = drafts - chatId
            say(if (chat.group) "You left ${chat.name}" else "Chat with ${chat.firstName} deleted")
        }
    }

    // -----------------------------------------------------------------------------------------
    // The user
    // -----------------------------------------------------------------------------------------

    /** The user as others see them. */
    val me: Person get() = held.me

    /** Whether others see that the user has read their messages. */
    var readTicks: Boolean
        get() = kept.getValue(ChatSettings.READ_TICKS)
        set(value) = keep(ChatSettings.READ_TICKS, value)

    /** Whether others see that the user is writing. */
    var showsTyping: Boolean
        get() = kept.getValue(ChatSettings.TYPING)
        set(value) = keep(ChatSettings.TYPING, value)

    /** Whether a notification shows what was written, or only that something was. */
    var previews: Boolean
        get() = kept.getValue(ChatSettings.PREVIEWS)
        set(value) = keep(ChatSettings.PREVIEWS, value)

    private var kept by state(mapOf(ChatSettings.READ_TICKS to true, ChatSettings.TYPING to false, ChatSettings.PREVIEWS to true).mapValues { (key, usual) -> settings.boolean(key) ?: usual })

    private fun keep(key: String, value: Boolean) {
        kept = kept + (key to value)
        settings[key] = value
    }

    /** How messages reach the user while the app is closed; `null` where that is no choice. */
    var alerts by state(alerting?.state?.value)
        private set

    /** Whether to ask the user how messages should reach them: they have chats, and never said. */
    val asksForAlerts: Boolean get() = alerts?.let { it.way == null && it.ways.isNotEmpty() } == true && chats.isNotEmpty() && locked == null

    fun alertBy(way: AlertWay) = ask {
        alerting?.choose(way)
    }

    /** The user's other devices; this one is not among them. */
    val devices: List<ChatDevice> get() = held.devices

    /** What the user's server is called. */
    val server: String get() = held.server

    fun rename(name: String) {
        if (name.isNotBlank()) ask { backend.rename(name.trim()) }
    }

    fun signOutDevice(device: ChatDevice) = prove("Sign out ${device.name}?", "Sign out") { password ->
        backend.signOutDevice(device, password)
        say("${device.name} is signed out")
    }

    fun lookAtDevices() = ask { backend.loadDevices() }

    /** Deletes the account on the server. The view has asked whether the user means it. */
    fun deleteAccount() = prove("Delete your account?", "Delete") { password ->
        backend.deleteAccount(password)
        forgetScreen()
    }

    /** Somebody has to give the password of the account before [title] is done. */
    class PasswordQuestion internal constructor(
        val title: String,
        /** What the button says that does it. */
        val yes: String,
        /** What was wrong with the last one. */
        val problem: String? = null,
        internal val command: suspend (password: String?) -> Unit,
    )

    /** What the server wants the user's password for, until they give it or give up. */
    var asksPassword by state<PasswordQuestion?>(null)
        private set

    /** Whether the server wants to know in the browser that it is the user. */
    val asksInBrowser: Boolean get() = held.asksInBrowser

    /** Whether the server is being asked for what needs [prove]. */
    var proving by state(false)
        private set
    private var proof: Job? = null

    private fun prove(title: String, yes: String, command: suspend (password: String?) -> Unit) = prove(PasswordQuestion(title, yes, command = command), null)

    /** Answers [asksPassword]. */
    fun prove(password: String) {
        asksPassword?.let { prove(it, password) }
    }

    private fun prove(question: PasswordQuestion, password: String?) {
        if (proving) return
        proving = true
        proof = ask {
            try {
                question.command(password)
                asksPassword = null
            } catch (_: NeedsPassword) {
                asksPassword = question
            } catch (problem: ChatProblem) {
                if (password == null) throw problem
                asksPassword = PasswordQuestion(question.title, question.yes, problem.message, question.command)
            } finally {
                proving = false
            }
        }
    }

    /** The user wants it no more. */
    fun stopProving() {
        proof?.cancel()
        asksPassword = null
    }

    /** What the server says of whoever runs it, once [lookAtServer] has asked. */
    var aboutServer by state<AboutServer?>(null)
        private set

    fun lookAtServer() = ask { aboutServer = backend.aboutServer() }

    /** Everybody this device talks to for the chats. */
    val contacted: List<Contacted> get() = held.contacted

    /** How many messages wait here because the server could not be reached. */
    val waiting: Int get() = chats.sumOf { chat -> chat.messages.count { it.state == MessageState.Sending } }

    // -----------------------------------------------------------------------------------------
    // A file with everything
    // -----------------------------------------------------------------------------------------

    /** Whether [export] can keep a file here. */
    val exports: Boolean get() = place != null

    /** How far [export] is, in words, while it runs. */
    var exported by state<String?>(null)
        private set
    private var exporting: Job? = null

    /** Writes all chats into a file; over [window] the user says where it goes. */
    fun export(window: Window) {
        val place = place ?: return
        if (exporting?.isActive == true) return
        exporting = ask {
            try {
                val written = place.save(window, ChatExport.archiveName(dates)) { out ->
                    ChatExport(me, dates).write(backend, out) { done, of -> exported = "Chat ${done + 1} of $of" }
                }
                if (written) say("Your chats are in the file")
            } catch (_: IOException) {
                say("The file could not be written. Is there enough room for it?")
            } finally {
                exported = null
            }
        }
    }

    fun cancelExport() {
        exporting?.cancel()
    }

    /** Whether it is known yet who is signed in; until then no page is the right one. */
    val ready: Boolean get() = held.ready

    /** Whether somebody is signed in; otherwise the app shows its welcome. */
    val signedIn: Boolean get() = held.signedIn

    /** The link that lets somebody new in, or empty. */
    val inviteLink: String get() = held.inviteLink

    /** Whether chats from another messenger can be brought along. */
    val bringsChats: Boolean get() = held.bringsChats

    /** Why the welcome shows although the user did not sign out. */
    val signedOutBecause: String? get() = held.signedOutBecause

    /** Whether a new recovery key is shown and not yet put away. */
    val keepingKey: Boolean get() = held.keyToKeep && recoveryKey.isNotEmpty()

    /** Whether, and by what, this device could be let in to the user's messages. */
    val locked: Locked? get() = held.locked

    // The user is asked right after signing in; once they put it off, a line above the chats does.
    private var asksToUnlock by state(false)

    /** Whether the page that opens the messages on a new device shows. */
    val unlocking: Boolean get() = asksToUnlock && locked != null

    fun showUnlocking() {
        entryProblem = null
        asksToUnlock = true
    }

    fun unlockLater() {
        cancelEntry()
        asksToUnlock = false
    }

    /** Opens the user's messages here with the key they wrote down. */
    fun unlock(recoveryKey: String) = enter { backend.unlock(recoveryKey) }

    /** Whether the server wants the password of the account before it takes a new key. */
    var newKeyNeedsPassword by state(false)
        private set

    /** Begins anew with a new key; see [ChatBackend.newKey]. */
    fun newKey(password: String?) = enter {
        try {
            backend.newKey(password)
            newKeyNeedsPassword = false
        } catch (problem: NeedsPassword) {
            newKeyNeedsPassword = true
            // The first time the field that appears says it.
            if (password != null) throw problem
        }
    }

    /** Whether a sign-in, or the search for a server, is under way. */
    var entering by state(false)
        private set
    private var entry: Job? = null

    /** Why the last try to sign in did not work. */
    var entryProblem by state<String?>(null)
        private set

    /** The server the user named, once it is found; the form asks for what it wants. */
    var entryServer by state<ChatServer?>(null)
        private set

    /** The page of the kpui account, while the user needs one to sign in. */
    var accountPage by state<View?>(null)
        private set

    /** Whether the chats are a page in a browser ([ChatBackend.inPage]). */
    val inPage: Boolean get() = backend.inPage

    /** Signs in with this device's kpui account, or first asks for one. */
    fun signIn() = enter { backend.signIn() }

    /** Shows where the user signs in to a kpui account, or makes one with an invite; `false` where there is no such page. */
    fun openAccount(): Boolean {
        accountPage = backend.accountView(onBack = { closeAccount() }, onSignedIn = { closeAccount(); signIn() })
        return accountPage != null
    }

    fun closeAccount() {
        // Its view may be the one that is calling, so it is let go and not released.
        accountPage = null
    }

    fun findServer(name: String) = enter { entryServer = backend.findServer(name.trim()) }

    fun signIn(server: ChatServer, username: String, password: String) = enter { backend.signIn(server, username.trim(), password) }

    fun signInWithBrowser(server: ChatServer) = enter { backend.signInWithBrowser(server) }

    /** Gives up on what [entering] says, and on the server that was found. */
    fun cancelEntry() {
        entry?.cancel()
        entry = null
        entering = false
        entryProblem = null
        entryServer = null
        newKeyNeedsPassword = false
    }

    private fun enter(step: suspend () -> Unit) {
        if (entering) return
        entering = true
        entryProblem = null
        val wasSignedIn = signedIn
        entry = commandScope().launch(start = CoroutineStart.UNDISPATCHED) {
            var problem: ChatProblem? = null
            try {
                step()
            } catch (e: ChatProblem) {
                problem = e
            }
            // A server may still answer after the user gave up, and then another try may be under way.
            ensureActive()
            if (problem is NoAccount) openAccount() else entryProblem = problem?.message
            entering = false
            take()
            if (signedIn) {
                entryServer = null
                // The first thing after signing in: later nobody looks for it.
                if (!wasSignedIn) asksToUnlock = true
            }
        }
    }

    fun keyIsSafe() = ask { backend.keyKept() }

    fun signOut() = ask {
        cancelExport()
        backend.signOut()
        forgetScreen()
    }

    // What the next user must not find.
    private fun forgetScreen() {
        closeChat()
        show(ChatTab.Chats)
        drafts = emptyMap()
        attached = emptyList()
        sharing = emptyList()
        forwarding = null
        // They would lie in memory for whoever comes next.
        Kpui.images.clear()
        search = ""
        aboutServer = null
    }

    /** The key that opens the old messages on a new device: twelve groups of four. Empty while there is none. */
    val recoveryKey: List<String> get() = held.recoveryKey

    /** The chats that come along from WhatsApp; empty until the user picked their exports. */
    var imported by state(emptyList<ImportedChat>())
        private set

    /** Whether every chat of [imported] is read. */
    val importDone: Boolean get() = imported.isNotEmpty() && imported.all { it.percent >= 100 }

    /** Reads the exported chats, one after the other. */
    fun startImport() {
        if (imported.isNotEmpty()) return
        imported = with(SamplePeople) {
            listOf(
                ImportedChat(maya.name, maya.hue, "4,218 messages, 312 pictures"),
                ImportedChat("Weekend Crew", 30f, "1,036 messages, 48 pictures"),
                ImportedChat(mum.name, mum.hue, "2,907 messages, 1,140 pictures"),
            )
        }
        launch {
            for (index in imported.indices) {
                while (imported[index].percent < 100) {
                    delay(IMPORT_STEP)
                    imported = imported.mapIndexed { i, chat -> if (i == index) chat.copy(percent = minOf(100, chat.percent + 2)) else chat }
                }
            }
        }
    }

    // -----------------------------------------------------------------------------------------

    /** What the app has just done, for a few seconds. */
    var said by state<String?>(null)
        private set
    private var saying: Job? = null

    /** Shows [text] for [SAID_MILLIS]. */
    fun say(text: String) {
        saying?.cancel()
        said = text
        saying = launch {
            delay(SAID_MILLIS)
            said = null
        }
    }

    private companion object {
        /** How many files are sent at once. */
        const val MOST_ATTACHED = 10

        /** How often a recording says how long and how loud it is, and a sample how far it has played. */
        const val SOUND_STEP = 100L

        /** So many of them stand in [recordedWave]. */
        const val RECENT = 60
        const val IMPORT_STEP = 40L
        const val SAID_MILLIS = 4_000L

        /** How long the others see that the user is writing after the last key. */
        const val PAUSE_MILLIS = 6_000L

        /** How long typing rests before the server is asked who that is, and how much there has to be. */
        const val LOOK_MILLIS = 300L
        const val LEAST_TO_LOOK_FOR = 2

        /** How long to wait after older messages did not come. */
        const val OLDER_AGAIN = 2_000L
        const val OLDER_AGAIN_AT_MOST = 30_000L
    }
}

/** What the chat keeps in its [SettingsStore] of the user's preferences, by name. */
internal object ChatSettings {
    const val READ_TICKS = "read-ticks"
    const val TYPING = "typing"
    const val PREVIEWS = "previews"
}
