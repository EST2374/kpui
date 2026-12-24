package dev.kpui.examples.apps.chat

import dev.kpui.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/**
 * The chats and everything that happens in them: selecting, drafts, sending, answering, voice
 * messages, polls, and the replies that come back; and around them the people, the settings
 * and the first start. Made-up data throughout: what is behind it one day is C1 to C7 of
 * docs/MESSENGER-ROADMAP.md.
 *
 * The other side takes its time: after a message is sent, a coroutine of the model waits with
 * `delay` before they read it, type and answer. That is real time in the app; tests and
 * screenshots run the model on a [dev.kpui.VirtualClock], which moves only when they say so.
 */
class ChatModel(signedIn: Boolean = true) : Entity() {
    var chats by state(sampleChats())
        private set

    /** The open conversation; `null` shows the list alone on a phone. */
    var selectedId by state<Int?>(null)
        private set

    var search by state("")

    /** Which chats the list shows, besides [search]. */
    var filter by state(ChatFilter.All)

    /** What is typed but not sent, per chat. */
    var drafts by state(emptyMap<Int, String>())
        private set

    // Not state: no view shows the clock, only the messages that took their time from it.
    private var minutes = 0
    private var minuteTicker: Job? = null
    private var nextId = 1000
    private val replyIndex = HashMap<Int, Int>()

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

    /**
     * The time new messages show. It starts at 9:41, the same in every screenshot, and goes on
     * a minute at a time once the first message is sent.
     */
    val clock: String
        get() {
            val total = 9 * 60 + 41 + minutes
            return "${total / 60 % 24}:${(total % 60).toString().padStart(2, '0')}"
        }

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
    var newSince by state<Pair<Int, Int>?>(null)
        private set

    /** Opens [tab], back at its start. */
    fun show(tab: ChatTab) {
        this.tab = tab
        page = null
    }

    /** Opens [page] above the tabs. */
    fun open(page: ChatPage) {
        this.page = page
    }

    /** One page back. */
    fun closePage() {
        page = null
    }

    fun select(id: Int) {
        val chat = chats.firstOrNull { it.id == id } ?: return
        page = null
        if (id != selectedId) {
            stopComposing()
            // What came while the chat was closed is marked in it, until it is left again.
            newSince = if (chat.unread in 1..chat.messages.size) chat.messages[chat.messages.size - chat.unread].id to chat.unread else null
        }
        selectedId = id
        update(id) { it.copy(unread = 0) }
    }

    /** Back to the list on a phone. */
    fun closeChat() {
        stopComposing()
        newSince = null
        selectedId = null
    }

    private fun stopComposing() {
        cancelEditing()
        replyingTo = null
        cancelRecording()
        playing = null
    }

    // -----------------------------------------------------------------------------------------
    // Writing
    // -----------------------------------------------------------------------------------------

    /** The message the next one answers. */
    var replyingTo by state<Int?>(null)
        private set

    /** The message being changed: the composer holds its text. */
    var editing by state<Int?>(null)
        private set

    // What stood in the composer before a message was edited in it.
    private var draftBeforeEditing: Pair<Int, String>? = null

    fun draft(chatId: Int): String = drafts[chatId].orEmpty()

    fun setDraft(chatId: Int, text: String) {
        drafts = drafts + (chatId to text)
    }

    /** The next message sent answers [messageId]. */
    fun replyTo(messageId: Int) {
        cancelEditing()
        replyingTo = messageId
    }

    fun cancelReply() {
        replyingTo = null
    }

    /** Puts the user's own message [messageId] into the composer to change it. */
    fun edit(chatId: Int, messageId: Int) {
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
     * Sends the draft of [chatId]. A second later the other side reads it, starts typing
     * shortly after, and answers three seconds after it was sent. While a message is edited,
     * the draft takes its place instead.
     */
    fun send(chatId: Int) {
        val text = draft(chatId).trim()
        if (text.isEmpty()) return
        val edited = editing
        if (edited != null) {
            updateMessage(chatId, edited) { if (it.text == text) it else it.copy(text = text, edited = true) }
            cancelEditing()
            return
        }
        val message = Message(nextId++, text, mine = true, time = clock, read = false, replyTo = replyingTo)
        replyingTo = null
        drafts = drafts - chatId
        post(chatId, message)
    }

    /** Sends [picture] with the draft as its caption. */
    fun sendPicture(chatId: Int, picture: SamplePicture) {
        val caption = if (editing == null) draft(chatId).trim() else ""
        if (editing == null) drafts = drafts - chatId
        post(chatId, Message(nextId++, caption, mine = true, time = clock, read = false, picture = picture, replyTo = replyingTo))
        replyingTo = null
    }

    /** Asks the chat [question]; empty [answers] are left out. `false` when that leaves nothing to pick from. */
    fun sendPoll(chatId: Int, question: String, answers: List<String>): Boolean {
        val options = answers.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (question.isBlank() || options.size < 2) return false
        post(chatId, Message(nextId++, "", mine = true, time = clock, read = false, poll = Poll(question.trim(), options.map { PollOption(it) })))
        return true
    }

    private fun post(chatId: Int, message: Message) {
        if (chats.none { it.id == chatId }) return
        newSince = null
        // A wide window shows the newest chat before one is picked; writing there picks it.
        if (selectedId == null) selectedId = chatId
        update(chatId) { it.copy(messages = it.messages + message) }
        moveToTop(chatId)
        startClock()
        launch {
            delay(1_000)
            updateMessage(chatId, message.id) { it.copy(read = true) }
            delay(400)
            update(chatId) { it.copy(typing = true) }
            delay(1_600)
            reply(chatId)
        }
    }

    private fun reply(chatId: Int) {
        val chat = chats.firstOrNull { it.id == chatId } ?: return
        // In a group the answers come from its people in turn.
        val sender = if (chat.group) chat.people.getOrNull((replyIndex[chatId] ?: 0) % maxOf(1, chat.people.size)) else null
        val reply = Message(nextId++, nextReply(chatId), mine = false, time = clock, sender = sender)
        update(chatId) {
            it.copy(messages = it.messages + reply, typing = false, unread = if (chatId == selectedId) 0 else it.unread + 1)
        }
        moveToTop(chatId)
    }

    // -----------------------------------------------------------------------------------------
    // What can be done with a message
    // -----------------------------------------------------------------------------------------

    /** The message [messageId] of [chatId], if both exist. */
    fun message(chatId: Int, messageId: Int): Message? =
        chats.firstOrNull { it.id == chatId }?.messages?.firstOrNull { it.id == messageId }

    /** Puts [emoji] under a message, instead of another one of the user's, or takes it away again. */
    fun react(chatId: Int, messageId: Int, emoji: String) = updateMessage(chatId, messageId) { message ->
        val had = message.reactions.firstOrNull { it.mine }?.emoji
        val without = message.reactions
            .map { if (it.mine) it.copy(count = it.count - 1, mine = false) else it }
            .filter { it.count > 0 }
        when {
            had == emoji -> message.copy(reactions = without)
            without.any { it.emoji == emoji } ->
                message.copy(reactions = without.map { if (it.emoji == emoji) it.copy(count = it.count + 1, mine = true) else it })
            else -> message.copy(reactions = without + Reaction(emoji, 1, mine = true))
        }
    }

    /** Takes back the user's own message, for everyone in the chat. */
    fun delete(chatId: Int, messageId: Int) {
        if (editing == messageId) cancelEditing()
        if (replyingTo == messageId) replyingTo = null
        if (playing == messageId) playing = null
        updateMessage(chatId, messageId) {
            if (!it.mine) it
            else it.copy(text = "", deleted = true, picture = null, voice = null, poll = null, reactions = emptyList(), replyTo = null)
        }
    }

    /** Picks an answer of a poll, or takes the pick back. */
    fun vote(chatId: Int, messageId: Int, option: Int) = updateMessage(chatId, messageId) { it.copy(poll = it.poll?.voted(option)) }

    /** The message on its way to another chat, while the list asks which. */
    var forwarding by state<Message?>(null)
        private set

    /** Asks the list for the chat [message] goes to. */
    fun forward(message: Message) {
        closeChat()
        show(ChatTab.Chats)
        search = ""
        filter = ChatFilter.All
        forwarding = message
    }

    fun cancelForwarding() {
        forwarding = null
    }

    /** Sends the message being forwarded to [chatId] and opens it. */
    fun forwardTo(chatId: Int) {
        val message = forwarding ?: return
        forwarding = null
        select(chatId)
        post(
            chatId,
            Message(
                nextId++, message.text, mine = true, time = clock, read = false, picture = message.picture, voice = message.voice,
                poll = message.poll?.let { poll -> poll.copy(options = poll.options.map { PollOption(it.text) }) }, forwarded = true,
            ),
        )
    }

    // -----------------------------------------------------------------------------------------
    // Voice messages
    // -----------------------------------------------------------------------------------------

    /** The voice message that plays. */
    var playing by state<Int?>(null)
        private set

    /** How far [playing] is, in milliseconds. */
    var playedMillis by state(0)
        private set

    /** Whether the microphone's bar stands where the composer was. */
    var recording by state(false)
        private set

    /** How long the recording is, in seconds. */
    var recordedSeconds by state(0)
        private set

    private var player: Job? = null
    private var recorder: Job? = null

    /** Plays the voice message, or stops it. */
    fun play(message: Message) {
        val seconds = message.voice ?: return
        player?.cancel()
        if (playing == message.id) {
            playing = null
            return
        }
        playing = message.id
        playedMillis = 0
        player = launch {
            while (playedMillis < seconds * 1_000 && playing == message.id) {
                delay(PLAY_STEP)
                playedMillis += PLAY_STEP.toInt()
            }
            if (playing == message.id) playing = null
        }
    }

    fun startRecording() {
        if (recording) return
        recording = true
        recordedSeconds = 0
        recorder = launch {
            while (true) {
                delay(1_000)
                recordedSeconds++
            }
        }
    }

    fun cancelRecording() {
        recorder?.cancel()
        recorder = null
        recording = false
    }

    /** Ends the recording and sends it. One shorter than a second was a slip and is dropped. */
    fun sendRecording(chatId: Int) {
        val seconds = recordedSeconds
        cancelRecording()
        if (seconds < 1) return
        post(chatId, Message(nextId++, "", mine = true, time = clock, read = false, voice = seconds, replyTo = replyingTo))
        replyingTo = null
    }

    // -----------------------------------------------------------------------------------------
    // Chats and people
    // -----------------------------------------------------------------------------------------

    /** People who want to write to the user and wait for a yes. */
    var invites by state(listOf(SamplePeople.nora))
        private set

    /** The contacts who got an invitation from here. */
    var invited by state(emptySet<String>())
        private set

    /** The people whose device the user compared emoji with. */
    var checked by state(setOf(SamplePeople.maya.address, SamplePeople.priya.address))
        private set

    /** Lets [person] in: their chat stands on top of the list. */
    fun accept(person: Person) {
        invites = invites - person
        val hello = Message(nextId++, "Hi, it's ${person.firstName} from the climbing gym. Same time next week?", mine = false, time = clock)
        chats = listOf(Chat(nextId++, person.name, person.hue, listOf(hello), unread = 1, people = listOf(person))) + chats
    }

    fun decline(person: Person) {
        invites = invites - person
        say("${person.name} can't write to you")
    }

    /** Everyone already here, by name, that [query] finds. */
    fun peopleHere(query: String): List<Person> = SamplePeople.here.filter { it.found(query) }

    /** The contacts who are not here yet, that [query] finds. */
    fun contacts(query: String): List<Person> = SamplePeople.contacts.filter { it.found(query) }

    private fun Person.found(query: String): Boolean =
        name.contains(query.trim(), ignoreCase = true) || address.contains(query.trim(), ignoreCase = true)

    /** Opens the chat with [person], a new one if there is none yet. */
    fun write(person: Person) {
        val chat = chats.firstOrNull { !it.group && it.people.firstOrNull() == person }
            ?: Chat(nextId++, person.name, person.hue, emptyList(), people = listOf(person)).also { chats = listOf(it) + chats }
        tab = ChatTab.Chats
        select(chat.id)
    }

    /** Makes a group of [people] and opens it. */
    fun newGroup(name: String, people: List<Person>) {
        if (people.isEmpty()) return
        val title = name.trim().ifEmpty { people.joinToString(", ") { it.firstName } }
        // A colour of its own, from the name: the same group looks the same wherever it is made.
        val hue = (title.fold(0) { sum, char -> (sum * 31 + char.code) and 0xFFFF } % 360).toFloat()
        val chat = Chat(nextId++, title, hue, emptyList(), group = true, people = people)
        chats = listOf(chat) + chats
        tab = ChatTab.Chats
        select(chat.id)
    }

    fun invite(person: Person) {
        invited = invited + person.name
        say("${person.firstName} gets your invitation")
    }

    /** The user compared the emoji with [person] and they were the same. */
    fun confirm(person: Person) {
        checked = checked + person.address
        say("${person.firstName} is checked")
    }

    fun setMuted(chatId: Int, muted: Boolean) = update(chatId) { it.copy(muted = muted) }

    fun markAllRead() {
        chats = chats.map { it.copy(unread = 0) }
    }

    /** Leaves a group or deletes a chat: it is gone from this device. */
    fun remove(chatId: Int) {
        val chat = chats.firstOrNull { it.id == chatId } ?: return
        if (chatId == selectedId) closeChat()
        page = null
        chats = chats - chat
        drafts = drafts - chatId
        say(if (chat.group) "You left ${chat.name}" else "Chat with ${chat.firstName} deleted")
    }

    // -----------------------------------------------------------------------------------------
    // The user
    // -----------------------------------------------------------------------------------------

    /** The user as others see them. */
    var me by state(Person("Alex Berger", 150f, "@alex"))
        private set

    /** Whether others see that the user has read their messages. */
    var readTicks by state(true)

    /** Whether others see that the user is writing. */
    var showsTyping by state(false)

    /** Whether a notification shows what was written, or only that something was. */
    var previews by state(true)

    /** The user's other devices; this one is not among them. */
    var devices by state(listOf("Computer" to "Last used yesterday"))
        private set

    fun rename(name: String) {
        if (name.isNotBlank()) me = me.copy(name = name.trim())
    }

    fun signOutDevice(name: String) {
        devices = devices.filter { it.first != name }
        say("$name is signed out")
    }

    /** Whether somebody is signed in; otherwise the app shows its welcome. */
    var signedIn by state(signedIn)
        private set

    /** Whether the new account's recovery key is shown and not yet put away. */
    var keepingKey by state(false)
        private set

    /** Signs in. The first thing after it is the recovery key: later nobody looks for it. */
    fun signIn() {
        signedIn = true
        keepingKey = true
    }

    fun keyIsSafe() {
        keepingKey = false
    }

    fun signOut() {
        closeChat()
        show(ChatTab.Chats)
        signedIn = false
    }

    /** The key that opens the old messages on a new device: twelve groups of four. */
    val recoveryKey: List<String> = listOf(
        "EsTb", "7cQd", "4mWx", "Kp2R", "9vHn", "uT6y", "Jf3L", "aZ8s", "Dq5G", "wN1e", "Xr7B", "tM4k",
    )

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

    private fun startClock() {
        if (minuteTicker != null) return
        minuteTicker = launch {
            while (true) {
                delay(60_000)
                minutes++
            }
        }
    }

    private fun nextReply(chatId: Int): String {
        val index = replyIndex[chatId] ?: 0
        replyIndex[chatId] = index + 1
        return replies[(chatId + index) % replies.size]
    }

    private inline fun update(id: Int, change: (Chat) -> Chat) {
        chats = chats.map { if (it.id == id) change(it) else it }
    }

    private inline fun updateMessage(chatId: Int, messageId: Int, change: (Message) -> Message) = update(chatId) { chat ->
        chat.copy(messages = chat.messages.map { if (it.id == messageId) change(it) else it })
    }

    private fun moveToTop(id: Int) {
        val chat = chats.firstOrNull { it.id == id } ?: return
        chats = listOf(chat) + chats.filter { it.id != id }
    }

    private companion object {
        /** How often a playing voice message says how far it is. */
        const val PLAY_STEP = 100L
        const val IMPORT_STEP = 40L
        const val SAID_MILLIS = 4_000L

        val replies = listOf(
            "Sounds good 👍",
            "Haha, true",
            "Give me five minutes, I'm on the train.",
            "Can you send me the details later?",
            "Perfect, see you then!",
            "Wait, really? Tell me more.",
            "I'll check and get back to you.",
        )
    }
}
