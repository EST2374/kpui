package dev.kpui.examples.apps.chat

import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Kpui
import dev.kpui.Notification
import dev.kpui.NotificationAction
import dev.kpui.NotificationChannel
import dev.kpui.NotificationHost
import dev.kpui.NotificationImportance
import dev.kpui.NotificationMessage
import dev.kpui.NotificationResponse
import dev.kpui.NotificationStyle
import dev.kpui.SettingsStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The notifications of the chats: one for each chat with new messages, which can be answered and
 * marked as read without opening the app, and one for everybody who asks to write. A muted chat
 * has none, and nothing is said about a message that was there while the user had the app open.
 *
 * They follow [show], which gets what the [backend] holds. What the user does with one comes back
 * through [Kpui.notifications] for [channel], where the app hands it to [respond]. All of it on
 * the UI thread.
 *
 * [settings] are those of the [ChatModel]. They also hold what was told already, so that an app
 * that ended does not begin again with messages the user has put away.
 */
@OptIn(ExperimentalKpuiApi::class)
class ChatNotifier(
    private val backend: ChatBackend,
    private val notifications: NotificationHost,
    private val settings: SettingsStore,
) {
    /** Whether the user has the app before them: then they see for themselves. */
    var onScreen = false
        set(value) {
            field = value
            if (value) show()
        }

    /** Where a tap on a notification leads, while there is a screen: to a chat, or with `null` to the list. */
    var onOpen: ((String?) -> Unit)? = null

    /** What a notification says: the newest message of it, its lines, and whether the user's own answer ends it. */
    private class Shown(val lines: List<Pair<String, String>>, val answered: Boolean = false)

    // By the id of the notification. `null` is one known not to be there; what an earlier
    // process has shown is not in here at all.
    private val shown = HashMap<String, Shown?>()

    /** Up to which message each chat was told of: its time and its id. */
    private val told: MutableMap<String, Pair<Long, String>> = HashMap<String, Pair<Long, String>>().also { all ->
        for (line in settings.lines(TOLD)) {
            val (chat, at, message) = line.split(' ', limit = 3).takeIf { it.size == 3 } ?: continue
            all[chat] = (at.toLongOrNull() ?: continue) to message
        }
    }

    /** Brings the notifications in line with [state]. */
    fun show(state: ChatState = backend.state.value) {
        if (!state.ready) return
        if (!state.signedIn) {
            for (id in told.keys) clear(id)
            for (id in shown.keys.toList()) take(id)
            if (told.isNotEmpty()) {
                told.clear()
                keep()
            }
            return
        }
        // A list that is still on its way would look as if chats were gone.
        if (!state.chatsKnown) return
        val before = HashMap(told)
        for (chat in state.chats) show(chat)
        for (invite in state.invites) show(invite)
        val there = state.chats.mapTo(HashSet()) { it.id } + state.invites.map { it.id }
        for (id in told.keys - there) {
            clear(id)
            told -= id
        }
        if (told != before) keep()
    }

    private fun show(chat: Chat) {
        val new = if (chat.unread == 0) emptyList() else chat.messages.filter { !it.mine && !it.deleted }.takeLast(chat.unread)
        val last = new.lastOrNull()
        if (last == null || chat.muted) {
            // The user's own answer stays under what it answers, until they look into the app.
            if (chat.muted || onScreen || shown[idOf(chat.id)]?.answered != true) clear(chat.id)
            chat.last?.let { if (chat.muted || last == null) tell(chat.id, it) }
            return
        }
        if (onScreen) {
            tell(chat.id, last)
            return
        }
        val isNew = isNews(chat.id, last)
        val lines = new.takeLast(SHOWN).map { it.id to words(it) }
        val now = shown[idOf(chat.id)]
        // Put away by the user, or by the end of an earlier process; else what is there says something else now.
        if (!isNew && (now == null || now.answered || now.lines == lines)) return
        tell(chat.id, last)
        post(chat, new.takeLast(SHOWN), new.size, quiet = !isNew)
    }

    private fun show(invite: Invite) {
        val id = idOf(invite.id)
        if (onScreen) take(id)
        val isNew = invite.id !in told
        told.getOrPut(invite.id) { 0L to INVITE }
        if (onScreen || !isNew) return
        shown[id] = Shown(emptyList())
        notifications.post(
            Notification(
                id, channel, invite.from.name, invite.group?.let { "Asks you into $it" } ?: "Wants to write to you",
                target = LIST,
            ),
        )
    }

    private fun isNews(chat: String, message: Message): Boolean {
        val (at, id) = told[chat] ?: return true
        // The last one can also be an older one now: when a newer one was taken back.
        return message.id != id && message.at >= at
    }

    private fun tell(chat: String, message: Message) {
        if (isNews(chat, message)) told[chat] = message.at to message.id
    }

    private fun keep() = settings.setLines(TOLD, told.map { (chat, last) -> "$chat ${last.first} ${last.second}" })

    private fun clear(chat: String) = take(idOf(chat))

    private fun take(id: String) {
        if (id in shown && shown[id] == null) return
        shown[id] = null
        notifications.cancel(id)
    }

    private fun words(message: Message): String =
        if (message.unreadable || settings.boolean(ChatSettings.PREVIEWS) == false) "New message" else message.summary

    // Notifications say a message like the list does, but who wrote it stands beside it.
    private fun post(chat: Chat, messages: List<Message>, count: Int, quiet: Boolean, answer: String? = null, at: Long = 0) {
        val previews = settings.boolean(ChatSettings.PREVIEWS) != false
        val lines = if (previews) messages.map { NotificationMessage(words(it), it.at, it.sender?.name ?: chat.name) }
        else listOf(NotificationMessage(if (count > 1) "$count new messages" else "New message", messages.last().at, chat.name))
        val all = lines + listOfNotNull(answer?.let { NotificationMessage(it, at, null) })
        shown[idOf(chat.id)] = Shown(messages.map { it.id to words(it) }, answered = answer != null)
        notifications.post(
            Notification(
                idOf(chat.id), channel, chat.name, if (answer != null) "You: $answer" else all.last().text,
                target = CHAT + chat.id,
                actions = listOfNotNull(
                    if (chat.closed == null) NotificationAction(REPLY, "Reply", reply = "Message") else null,
                    NotificationAction(READ, "Mark as read"),
                ),
                style = NotificationStyle.Conversation(all, conversationTitle = chat.name.takeIf { chat.group }, key = chat.id),
                time = all.last().time,
                alertOnce = quiet,
            ),
        )
    }

    /**
     * Does what the user asked of a notification. A press can start the app's process, so it
     * waits for the chats; an answer that found none is given back in a notification of its own.
     */
    suspend fun respond(response: NotificationResponse) {
        val id = response.target?.takeIf { it.startsWith(CHAT) }?.removePrefix(CHAT)
        if (response.action == null) {
            onOpen?.invoke(id)
            return
        }
        val chat = id?.let { withTimeoutOrNull(WAIT) { backend.state.first { state -> state.chats.any { it.id == id } } } }?.chats?.first { it.id == id }
        val tellOthers = settings.boolean(ChatSettings.READ_TICKS) != false
        val answer = response.reply?.trim().orEmpty()
        when {
            response.action == READ -> {
                if (chat != null) backend.markRead(chat.id, tellOthers)
                take(response.id)
            }
            chat == null || chat.closed != null -> {
                take(response.id)
                notifications.post(Notification("$UNSENT${response.id}", channel, "Your answer was not sent", answer, target = response.target))
            }
            else -> {
                val answered = chat.messages.filter { !it.mine && !it.deleted }.takeLast(maxOf(chat.unread, 1))
                if (answer.isNotEmpty()) backend.send(chat.id, NewMessage(answer))
                backend.markRead(chat.id, tellOthers)
                // The phone shows it as busy until it is posted again.
                if (answer.isEmpty() || answered.isEmpty()) take(response.id)
                else post(chat, answered.takeLast(SHOWN - 1), answered.size, quiet = true, answer, backend.dates.now())
            }
        }
    }

    companion object {
        /** The channel of new messages. */
        val channel = NotificationChannel("chats", "Chats", NotificationImportance.High, description = "New messages, and people who want to write to you")

        const val READ = "read"
        const val REPLY = "reply"

        private const val TOLD = "told"
        private const val INVITE = "invite"
        private const val CHAT = "chat/"
        private const val LIST = "chats"
        private const val UNSENT = "unsent-"

        /** At most this many messages show in one notification, the latest. */
        private const val SHOWN = 6

        /** How long a start of the process may take until the chats are there: on a slow phone that is a while. */
        private const val WAIT = 45_000L

        /** The id of the notification of the chat, or the invite, [id]. */
        fun idOf(id: String): String = "chat-$id"
    }
}
