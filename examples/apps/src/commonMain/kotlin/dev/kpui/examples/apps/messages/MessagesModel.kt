package dev.kpui.examples.apps.messages

import dev.kpui.Entity
import dev.kpui.Image
import dev.kpui.Subscription
import dev.kpui.examples.apps.AccessModel
import dev.kpui.examples.apps.Dates
import dev.kpui.examples.apps.Nav
import dev.kpui.examples.apps.Need
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.SampleDates

/** The platform names of what the messages app asks for. */
object MessagePermissions {
    const val ReadSms = "android.permission.READ_SMS"
    const val ReadContacts = "android.permission.READ_CONTACTS"
}

/** The screens of the messages app (U4): the conversations, and one of them open. */
sealed interface MessagesScreen {
    /** The list of conversations, the first screen. */
    data object Conversations : MessagesScreen

    /** The conversation [id], over the list. */
    data class Thread(val id: Long) : MessagesScreen
}

/**
 * The messages app of APPS-ROADMAP.md (track S). S1 reads: the conversations, and the messages
 * of the one that is open. Writing needs the default SMS app's role (S2, S3).
 */
class MessagesModel(
    asker: PlatformAsker,
    private val store: MessageStore = SampleMessages(),
    val dates: Dates = SampleDates(),
) : Entity() {
    /** The messages, and the contacts for the names. */
    val access = AccessModel(Need(listOf(MessagePermissions.ReadSms, MessagePermissions.ReadContacts)), asker)

    var conversations: List<Conversation> by state(emptyList())
        private set

    /** Whether the first load has come back, to tell "none" from "not yet". */
    var loaded: Boolean by state(false)
        private set

    /** Which screen shows: the list, or a conversation over it. */
    val nav = Nav<MessagesScreen>(MessagesScreen.Conversations)

    // The conversation last opened, for its title until the list is read (a deep link comes
    // before it); kept while its screen slides out.
    private var opened: Conversation? by state(null)

    /** The conversation that is open, or `null` for the list. */
    val open: Conversation?
        get() = (nav.top as? MessagesScreen.Thread)?.let { conversationOf(it.id) }

    /** The conversation [id] as last read, or `null` before the list has it. */
    fun conversationOf(id: Long): Conversation? =
        opened?.takeIf { it.id == id } ?: conversations.firstOrNull { it.id == id }

    // Whose messages [messages] are.
    private var messagesOf = Long.MIN_VALUE

    /**
     * The messages of the conversation opened last, oldest first; empty while they load. They
     * stay while its screen slides out.
     */
    var messages: List<Message> by state(emptyList())
        private set

    /** The pictures loaded so far, by key; a picture that is not here yet shows a placeholder. */
    var pictures: Map<String, Image> by state(emptyMap())
        private set

    // Asked for already, so that each picture is loaded once, while it is on its way too.
    private val asked = HashSet<String>()
    private var watching: Subscription? = null

    init {
        observe(access) { if (it.allowed) start() }
    }

    /** Looks at what is allowed: when the app starts and each time it comes to the front. */
    fun resume() = access.check()

    /** Opens conversation [conversation] and loads its messages. */
    fun openConversation(conversation: Conversation) {
        opened = conversation
        show(conversation.id)
        nav.push(MessagesScreen.Thread(conversation.id))
    }

    /**
     * Opens conversation [id] over the list, whatever showed before: where a notification or
     * another app lands (S5).
     */
    fun openConversation(id: Long) {
        if (opened?.id != id) opened = null
        show(id)
        nav.reset(listOf(MessagesScreen.Conversations, MessagesScreen.Thread(id)))
    }

    /** Back to the list. */
    fun close() {
        nav.popTo { it == MessagesScreen.Conversations }
    }

    private fun show(id: Long) {
        if (messagesOf != id) {
            messagesOf = id
            messages = emptyList()
        }
        loadMessages(id)
    }

    /**
     * The picture [key], or `null` while it loads: asking starts loading it, and its arrival
     * draws the message again. A list asks only for the rows it shows, so only those load.
     */
    fun picture(key: String): Image? {
        pictures[key]?.let { return it }
        if (asked.add(key)) {
            launch {
                val image = store.picture(key, PICTURE_SIDE) ?: return@launch
                // The oldest go first: the cache holds the pictures of a screen or two, and one
                // that went is loaded again when it comes back into view.
                val next = LinkedHashMap(pictures)
                next[key] = image
                while (next.size > PICTURES_KEPT) asked.remove(next.keys.first().also { next.remove(it) })
                pictures = next
            }
        }
        return null
    }

    /** What the list calls the time of [millis]: the time today, the weekday this week, else the date. */
    fun timeOf(millis: Long): String {
        val today = dates.day(dates.now())
        val day = dates.day(millis)
        return when {
            day == today -> dates.time(millis)
            today - day in 1..6 -> dates.weekday(day)
            else -> dates.shortDate(day)
        }
    }

    private fun start() {
        if (watching == null) {
            watching = own(store.observe {
                load()
                if (messagesOf != Long.MIN_VALUE) loadMessages(messagesOf)
            })
        }
        load()
    }

    private fun load() {
        launch {
            val found = store.conversations()
            conversations = found
            loaded = true
            // The open one gets its new title and photo, if they changed.
            opened?.let { current -> found.firstOrNull { it.id == current.id }?.let { opened = it } }
        }
    }

    private fun loadMessages(id: Long) {
        launch {
            val found = store.messages(id)
            if (messagesOf == id) messages = found
        }
    }

    private companion object {
        const val PICTURE_SIDE = 720
        const val PICTURES_KEPT = 40
    }
}
