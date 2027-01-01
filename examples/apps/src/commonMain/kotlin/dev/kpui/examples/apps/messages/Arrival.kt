package dev.kpui.examples.apps.messages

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
import dev.kpui.examples.apps.reasonOf
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException

/**
 * What the default SMS app does when a message arrives (APPS-ROADMAP.md, S2): store it first,
 * then tell the user. Android's receivers call it without any activity running. A message that
 * [store] cannot keep is in no other place, as the network does not send it again: the user gets
 * it in a notification that stays ([MessageNotifier.unkept]).
 */
class MessageArrival(
    private val store: MessageStore,
    private val notifier: MessageNotifier,
    private val now: () -> Long,
) {
    /**
     * Stores the messages that [parts] make up and updates their conversations' notifications.
     * What kept one from being stored is thrown at the end, for the log: the user has been told.
     */
    suspend fun sms(parts: List<SmsPart>) {
        val threads = LinkedHashSet<Long>()
        var failure: Exception? = null
        for (sms in joinParts(parts)) {
            try {
                threads += store.storeIncoming(sms, now())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notifier.unkept(sms.from, sms.body, now())
                failure = failure ?: e
            }
        }
        for (thread in threads) notifier.update(thread)
        failure?.let { throw it }
    }

    /**
     * Stores the announcement of an MMS from its PDU and tells the user; returns whether [pdu]
     * was one. Anything else that comes as a WAP push (delivery and read reports) is not kept.
     */
    suspend fun mms(pdu: ByteArray): Boolean {
        val notice = MmsNotice.parse(pdu) ?: return false
        val thread = try {
            store.storeMmsNotice(notice, now())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            notifier.unkept(notice.from, notice.subject?.let { "Picture message: $it" } ?: "Picture message", now())
            throw e
        }
        notifier.update(thread)
        return true
    }
}

/**
 * The notifications of the messages app: one per conversation with unread messages (K6's
 * conversation style), which a tap opens and "Mark as read" clears (S2). A conversation with
 * one person can be answered from its notification (S5): the reply goes as SMS without the
 * app, and the notification shows it until the next message comes. Each conversation is one
 * that Android knows by its thread ([NotificationStyle.Conversation.key]), with the contact's
 * photo, so the user can mute it alone in the system's settings. A conversation the user has
 * on screen gets none; its messages are marked read instead.
 *
 * They are posted through [notifications], a host of their own with the app's icon and
 * activity; what the user does with them comes back through [Kpui.notifications] for
 * [channel], where the app hands it to [respond].
 */
@OptIn(ExperimentalKpuiApi::class)
class MessageNotifier(
    private val store: MessageStore,
    private val notifications: NotificationHost,
) {
    /** The conversation the user has on screen, set by the app's model; `null` when none is. */
    @Volatile
    var visible: Long? = null

    /** Where a tap on a notification opens a conversation: the app's model, while it is there. */
    @Volatile
    var onOpen: ((Long) -> Unit)? = null

    /** Shows what conversation [thread] has unread, or takes its notification away when nothing. */
    suspend fun update(thread: Long) {
        if (visible == thread) {
            store.markRead(thread)
            notifications.cancel(idOf(thread))
            return
        }
        // Spam arrives without a sound: it waits in the spam folder (S6).
        if (thread in store.spam()) {
            notifications.cancel(idOf(thread))
            return
        }
        val conversation = store.conversation(thread)
        val unread = if (conversation == null || conversation.unread == 0) emptyList()
        else store.messages(thread).filter { !it.outgoing && !it.read }
        if (conversation == null || unread.isEmpty()) {
            notifications.cancel(idOf(thread))
            return
        }
        notifications.post(notificationOf(conversation, unread.takeLast(SHOWN)))
    }

    /** Takes away the notification of conversation [thread]: the user opened it. */
    fun clear(thread: Long) = notifications.cancel(idOf(thread))

    /**
     * Opens the system's notification settings of [conversation] alone, where the user mutes
     * it or gives it a sound of its own; answers whether a page opened.
     */
    fun openSettings(conversation: Conversation): Boolean =
        notifications.openSettings(channel, conversation.id.toString(), conversation.title)

    /**
     * Acts on what the user did with a notification: a tap opens the conversation ([onOpen]),
     * "Mark as read" marks it read. Register it for the channel where the process starts.
     */
    suspend fun respond(response: NotificationResponse) {
        if (response.action == DISMISS) {
            notifications.cancel(response.id)
            return
        }
        val thread = threadOf(response) ?: return
        when (response.action) {
            null -> onOpen?.invoke(thread)
            READ -> {
                store.markRead(thread)
                clear(thread)
            }
            REPLY -> reply(thread, response.reply.orEmpty())
        }
    }

    /**
     * Sends [text] to conversation [thread] from its notification, marks the conversation read
     * and shows the reply under what it answered, quietly. Android shows the notification as
     * busy until it is posted again, so it is posted again also when nothing was sent: beside it
     * another one says so then, with the text, which is the conversation's draft where there was none.
     */
    suspend fun reply(thread: Long, text: String) {
        val conversation = store.conversation(thread)
        val to = conversation?.people?.singleOrNull()
        val body = text.trim()
        if (conversation == null || to == null || body.isEmpty()) {
            update(thread)
            return
        }
        val answered = store.messages(thread).filter { !it.outgoing && !it.read }.takeLast(SHOWN - 1)
        // Sending clears the draft, which the user wrote in the app, not here: keep it.
        val draft = store.draft(thread)
        try {
            store.send(thread, to.number, body)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Nothing was sent, and the notification says what it said.
            val kept = draft.isEmpty() && try {
                store.saveDraft(thread, body)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            // An illegal state is a captured chat whose own notification went meanwhile, and no
            // number for an SMS (S8).
            val why = if (e is IllegalStateException) "The chat can no longer be answered from here." else reasonOf(e)
            unsent(conversation.title, body, why, answered.lastOrNull()?.at ?: conversation.at, thread, kept)
            update(thread)
            return
        }
        if (draft.isNotEmpty()) store.saveDraft(thread, draft)
        store.markRead(thread)
        if (visible == thread) {
            notifications.cancel(idOf(thread))
            return
        }
        val sent = store.messages(thread).lastOrNull { it.outgoing && it.text == body }
            ?: Message("reply", listOf(MessagePart.Text(body)), answered.lastOrNull()?.at ?: 0L, outgoing = true)
        notifications.post(notificationOf(conversation, answered + sent, quiet = true))
    }

    /**
     * Shows the message [text] from [from], which came at [at] and could not be stored. The
     * notification is the only place it is in, so it stays until the user takes it away.
     */
    fun unkept(from: String, text: String, at: Long) {
        val sender = from.ifEmpty { "Unknown" }
        val note = "This message could not be saved. Write down what you need of it before you close it."
        notifications.post(
            Notification(
                id = "unkept-$at-${(from + text).hashCode()}",
                channel = channel,
                title = sender,
                text = text,
                actions = listOf(NotificationAction(DISMISS, "Close")),
                // The style that shows a long text whole. Folded up, Android shows its last message.
                style = NotificationStyle.Conversation(listOf(NotificationMessage(note, at, "Not saved"), NotificationMessage(text, at, sender))),
                time = at,
                ongoing = true,
            ),
        )
    }

    /**
     * Says that [text], an answer to [to] given outside the app at about [at], was not sent, and
     * [why]. A tap opens conversation [thread], if given. The notification stays until the user
     * takes it away, unless the text is [kept] as the conversation's draft.
     */
    fun unsent(to: String, text: String, why: String, at: Long, thread: Long? = null, kept: Boolean = false) {
        val title = "Not sent to $to"
        notifications.post(
            Notification(
                // One for each text: a second one must not take the place of the first.
                id = "unsent-${thread ?: to}-${text.hashCode()}",
                channel = channel,
                title = title,
                text = text,
                target = thread?.let { TARGET + it },
                actions = listOf(NotificationAction(DISMISS, "Close")),
                // Folded up, Android shows the last message: that it was not sent, and why.
                style = NotificationStyle.Conversation(listOf(NotificationMessage(text, at, null), NotificationMessage(why, at, title))),
                ongoing = !kept,
            ),
        )
    }

    /** The conversation a notification or its [target][Notification.target] belongs to. */
    fun threadOf(response: NotificationResponse): Long? =
        response.target?.removePrefix(TARGET)?.toLongOrNull() ?: response.id.removePrefix(ID).toLongOrNull()

    /**
     * The notification for [conversation] with [messages], oldest first: the unread ones, and
     * after a reply from the notification the user's own. A [quiet] one updates what is shown
     * without a sound.
     */
    fun notificationOf(conversation: Conversation, messages: List<Message>, quiet: Boolean = false): Notification {
        val last = messages.last()
        val shown = messages.map { m ->
            if (m.outgoing) {
                NotificationMessage(textOf(m), m.at, sender = null)
            } else {
                val from = m.from ?: conversation.people.singleOrNull()
                // Only a conversation with one person has a photo: the store has no one else's.
                NotificationMessage(textOf(m), m.at, from?.shown ?: conversation.title, if (conversation.group) null else conversation.photo)
            }
        }
        // Replies go as SMS, so a group, which needs MMS (S4), is not answered from here.
        val actions = if (conversation.group) listOf(NotificationAction(READ, "Mark as read"))
        else listOf(NotificationAction(REPLY, "Reply", reply = "Message"), NotificationAction(READ, "Mark as read"))
        return Notification(
            id = idOf(conversation.id),
            channel = channel,
            title = conversation.title,
            text = if (last.outgoing) "You: " + textOf(last) else textOf(last),
            target = TARGET + conversation.id,
            actions = actions,
            style = NotificationStyle.Conversation(
                shown,
                conversationTitle = if (conversation.group) conversation.title else null,
                key = conversation.id.toString(),
                icon = conversation.photo,
            ),
            // No group: K6 posts no group summary, and Android 17 then makes one of its own
            // whose tap opens the package's first launcher activity (FEEDBACK.md).
            time = last.at,
            alertOnce = quiet,
        )
    }

    // Without the list's "You: ": the conversation style names the sender itself.
    private fun textOf(message: Message): String = snippetOf(if (message.outgoing) message.copy(outgoing = false) else message)

    companion object {
        /** The channel of new messages. */
        val channel = NotificationChannel(
            "messages", "Messages", NotificationImportance.High,
            description = "New text and picture messages",
        )

        /** The action that marks a conversation read. */
        const val READ = "read"

        /** The action that answers a conversation from its notification. */
        const val REPLY = "reply"

        /** The action that takes away a notification that stays otherwise ([unkept], [unsent]). */
        const val DISMISS = "dismiss"

        private const val ID = "conversation-"
        private const val TARGET = "conversation/"

        /** At most this many messages show in one notification, the latest. */
        const val SHOWN = 6

        /** The notification id of conversation [thread]. */
        fun idOf(thread: Long): String = ID + thread
    }
}
