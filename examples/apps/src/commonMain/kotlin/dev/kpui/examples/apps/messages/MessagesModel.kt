package dev.kpui.examples.apps.messages

import dev.kpui.Entity
import dev.kpui.Image
import dev.kpui.Subscription
import dev.kpui.examples.apps.AccessModel
import dev.kpui.examples.apps.Dates
import dev.kpui.examples.apps.Need
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.SampleDates

/** The platform names of what the messages app asks for. */
object MessagePermissions {
    const val ReadSms = "android.permission.READ_SMS"
    const val ReadContacts = "android.permission.READ_CONTACTS"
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

    /** The conversation that is open, or `null` for the list. */
    var open: Conversation? by state(null)
        private set

    /** The open conversation's messages, oldest first; empty while they load. */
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
        open = conversation
        messages = emptyList()
        loadMessages(conversation.id)
    }

    /** Back to the list. */
    fun close() {
        open = null
        messages = emptyList()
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
                open?.let { loadMessages(it.id) }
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
            open?.let { current -> found.firstOrNull { it.id == current.id }?.let { open = it } }
        }
    }

    private fun loadMessages(id: Long) {
        launch {
            val found = store.messages(id)
            if (open?.id == id) messages = found
        }
    }

    private companion object {
        const val PICTURE_SIDE = 720
        const val PICTURES_KEPT = 40
    }
}
