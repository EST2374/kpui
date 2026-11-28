package dev.kpui.examples.apps.chat

import dev.kpui.Entity
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/** One message. [day] groups messages under a date separator. */
data class Message(
    val id: Int,
    val text: String,
    val mine: Boolean,
    val time: String,
    val day: String = "Today",
    val read: Boolean = true,
)

/** A conversation with one person or a group. */
data class Chat(
    val id: Int,
    val name: String,
    val hue: Float,
    val messages: List<Message>,
    val unread: Int = 0,
    val typing: Boolean = false,
    val muted: Boolean = false,
    val group: Boolean = false,
) {
    val last: Message? get() = messages.lastOrNull()
}

/**
 * The chats and everything that happens in them: selecting, drafts, sending, and the replies
 * that come back.
 *
 * Time is the model's own: [advance] moves it, and the replies come when it has moved far
 * enough. With [realTime] a coroutine advances it while something waits; tests and screenshots
 * pass `false` and call [advance] themselves, so they never depend on the wall clock.
 */
class ChatModel(private val realTime: Boolean = true) : Entity() {
    var chats by state(sampleChats())
        private set

    /** The open conversation; `null` shows the list alone on a phone. */
    var selectedId by state<Int?>(null)
        private set

    var search by state("")

    /** What is typed but not sent, per chat. */
    var drafts by state(emptyMap<Int, String>())
        private set

    private var elapsedMillis = 0L
    private var nextId = 1000
    private val pending = ArrayList<Pending>()
    private var ticker: Job? = null
    private val replyIndex = HashMap<Int, Int>()

    private class Pending(val dueAt: Long, val chatId: Int, val kind: Kind, val messageId: Int = 0)
    private enum class Kind { Read, Typing, Reply }

    /** The chats that match [search], most recent first. */
    val visibleChats: List<Chat>
        get() {
            val query = search.trim()
            if (query.isEmpty()) return chats
            return chats.filter { chat ->
                chat.name.contains(query, ignoreCase = true) ||
                    chat.messages.any { it.text.contains(query, ignoreCase = true) }
            }
        }

    val selected: Chat? get() = chats.firstOrNull { it.id == selectedId }

    /** The clock the messages show, starting at 9:41. */
    val clock: String
        get() {
            val minutes = 9 * 60 + 41 + (elapsedMillis / 60_000L).toInt()
            return "${minutes / 60 % 24}:${(minutes % 60).toString().padStart(2, '0')}"
        }

    fun select(id: Int) {
        selectedId = id
        update(id) { it.copy(unread = 0) }
    }

    /** Back to the list on a phone. */
    fun closeChat() {
        selectedId = null
    }

    fun draft(chatId: Int): String = drafts[chatId].orEmpty()

    fun setDraft(chatId: Int, text: String) {
        drafts = drafts + (chatId to text)
    }

    /** Sends the draft of [chatId]; the other side reads it, types, and answers a little later. */
    fun send(chatId: Int) {
        val text = draft(chatId).trim()
        if (text.isEmpty()) return
        val message = Message(nextId++, text, mine = true, time = clock, read = false)
        update(chatId) { it.copy(messages = it.messages + message) }
        drafts = drafts - chatId
        moveToTop(chatId)
        pending += Pending(elapsedMillis + 1_000L, chatId, Kind.Read, message.id)
        pending += Pending(elapsedMillis + 1_400L, chatId, Kind.Typing)
        pending += Pending(elapsedMillis + 3_000L, chatId, Kind.Reply)
        startTicker()
    }

    /** Moves the model's clock forward and delivers what has become due. */
    fun advance(millis: Long) {
        elapsedMillis += millis
        while (true) {
            val due = pending.filter { it.dueAt <= elapsedMillis }.minByOrNull { it.dueAt } ?: break
            pending.remove(due)
            when (due.kind) {
                Kind.Read -> update(due.chatId) { chat ->
                    chat.copy(messages = chat.messages.map { if (it.id == due.messageId) it.copy(read = true) else it })
                }
                Kind.Typing -> update(due.chatId) { it.copy(typing = true) }
                Kind.Reply -> {
                    val reply = Message(nextId++, nextReply(due.chatId), mine = false, time = clock)
                    update(due.chatId) { chat ->
                        chat.copy(
                            messages = chat.messages + reply,
                            typing = false,
                            unread = if (due.chatId == selectedId) 0 else chat.unread + 1,
                        )
                    }
                    moveToTop(due.chatId)
                }
            }
        }
    }

    private fun startTicker() {
        if (!realTime || ticker?.isActive == true) return
        ticker = launch {
            while (pending.isNotEmpty()) {
                delay(TICK_MILLIS)
                advance(TICK_MILLIS)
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

    private fun moveToTop(id: Int) {
        val chat = chats.firstOrNull { it.id == id } ?: return
        chats = listOf(chat) + chats.filter { it.id != id }
    }

    private companion object {
        const val TICK_MILLIS = 100L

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

private fun sampleChats(): List<Chat> {
    var id = 1
    fun msg(text: String, mine: Boolean, time: String, day: String = "Today") =
        Message(id++, text, mine, time, day)

    return listOf(
        Chat(
            1, "Maya Lindqvist", 200f,
            listOf(
                msg("Are we still on for Saturday?", false, "18:02", "Yesterday"),
                msg("Yes! Hiking at ten, I'll bring snacks.", true, "18:05", "Yesterday"),
                msg("Great. Weather looks perfect", false, "18:06", "Yesterday"),
                msg("Good morning ☀️", false, "8:57"),
                msg("Did you see the trail is closed after the bridge?", false, "8:58"),
                msg("Oh no. We could take the lake loop instead, it's about the same length.", true, "9:12"),
                msg("Lake loop it is. Meet at the parking lot?", false, "9:30", ),
            ),
            unread = 0,
        ),
        Chat(
            2, "Weekend Crew", 30f,
            listOf(
                msg("Who has the projector?", false, "8:10"),
                msg("Tom does, I think", false, "8:44"),
            ),
            unread = 3, group = true,
        ),
        Chat(
            3, "Jonas Weber", 120f,
            listOf(
                msg("Thanks for the review yesterday", false, "Yesterday", "Yesterday"),
                msg("Anytime! The layout code looks much cleaner now.", true, "Yesterday", "Yesterday"),
            ),
        ),
        Chat(
            4, "Priya Shah", 330f,
            listOf(msg("The photos from the concert are up 🎶", false, "Mon", "Monday")),
            unread = 1,
        ),
        Chat(
            5, "Mum", 270f,
            listOf(msg("Call me when you have a minute", false, "Sun", "Sunday"), msg("Will do ❤️", true, "Sun", "Sunday")),
        ),
        Chat(
            6, "Book Club", 160f,
            listOf(msg("Next pick: something short please 😅", false, "Sat", "Saturday")),
            muted = true, group = true,
        ),
        Chat(
            7, "Leo Martins", 60f,
            listOf(msg("Do you still have my charger?", false, "Fri", "Friday")),
        ),
        Chat(
            8, "Aiko Tanaka", 300f,
            listOf(msg("ありがとう! See you in Kyoto", false, "Thu", "Thursday")),
        ),
    )
}
