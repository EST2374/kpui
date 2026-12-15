package dev.kpui.examples.apps.messages

import dev.kpui.Entity
import dev.kpui.Image
import dev.kpui.Kpui
import dev.kpui.PermissionRequest
import dev.kpui.PermissionState
import dev.kpui.Subscription
import dev.kpui.examples.apps.AccessModel
import dev.kpui.examples.apps.Dates
import dev.kpui.examples.apps.Nav
import dev.kpui.examples.apps.Need
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.RoleModel
import dev.kpui.examples.apps.SampleDates
import kotlinx.coroutines.delay

/** The platform names of what the messages app asks for. */
object MessagePermissions {
    const val ReadSms = "android.permission.READ_SMS"
    const val ReadContacts = "android.permission.READ_CONTACTS"

    /** The role of the default SMS app (S2). */
    const val SmsRole = "android.app.role.SMS"

    /** The microphone, for recording a voice message (S4). */
    const val RecordAudio = "android.permission.RECORD_AUDIO"
}

/** What the sheet of a long-pressed message shows. */
enum class ChosenView { Actions, Details, ConfirmDelete }

/** The screens of the messages app (U4): the conversations, and one of them open. */
sealed interface MessagesScreen {
    /** The list of conversations, the first screen. */
    data object Conversations : MessagesScreen

    /** The conversation [id], over the list. */
    data class Thread(val id: Long) : MessagesScreen

    /** What changes when kpui becomes the default SMS app, with the button that asks (S2). */
    data object BecomeDefault : MessagesScreen
}

/**
 * The messages app of APPS-ROADMAP.md (track S). S1 reads: the conversations, and the messages
 * of the one that is open. As the default SMS app (S2) it marks what the user opened read;
 * messages arrive through [MessageArrival] and show in [notifier]'s notifications, which tell
 * the model where the user wants to go.
 */
class MessagesModel(
    private val asker: PlatformAsker,
    private val store: MessageStore = SampleMessages(),
    val dates: Dates = SampleDates(),
    private val notifier: MessageNotifier? = null,
    private val photos: MessagePictures = NoPictures,
    audio: MessageAudio = NoAudio,
    /** Where voice messages are recorded, or `null` where there is no microphone. */
    private val recorder: MessageRecorder? = null,
) : Entity() {
    /** The messages, and the contacts for the names. */
    val access = AccessModel(Need(listOf(MessagePermissions.ReadSms, MessagePermissions.ReadContacts)), asker)

    /** The voice message that plays in the open conversation (S4). */
    val voice = VoiceModel(audio)

    /** Whether voice messages can be recorded here: the platform has a recorder (S4). */
    val canRecord: Boolean get() = recorder != null

    /** Whether kpui is the default SMS app, which alone may store and mark messages. */
    val role = RoleModel(MessagePermissions.SmsRole, asker)

    // Whether the app is on screen: only then is the open conversation one the user sees.
    private var resumed = false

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

    /** Whether a conversation's menu offers its notification settings: only where notifications are posted. */
    val hasNotificationSettings: Boolean get() = notifier != null

    /** Opens the system's notification settings of conversation [conversation] alone (S5). */
    fun openNotificationSettings(conversation: Conversation) {
        notifier?.openSettings(conversation)
    }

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

    /**
     * What is typed into the open conversation's composer (S3). It is kept in the store as the
     * conversation's draft when the user leaves the conversation or the app, not on each key.
     */
    var draft: String by state("")
        private set

    // Whose draft [draft] is, and whether it changed since it was read or kept.
    private var draftOf = Long.MIN_VALUE
    private var draftChanged = false

    /** The composer's text changed. */
    fun editDraft(text: String) {
        draft = text
        draftChanged = true
    }

    /**
     * The pictures picked to go with the draft (S4). They belong to the open conversation and
     * are not kept when the user leaves it.
     */
    var attachments: List<Attachment> by state(emptyList())
        private set

    /** Whether the user can write in [conversation]: only the default SMS app sends. */
    fun canWrite(conversation: Conversation): Boolean = role.held == true && conversation.people.isNotEmpty()

    /**
     * Whether what the composer holds goes as MMS: it carries pictures, or the conversation is
     * a group, whose messages reach everyone only as MMS.
     */
    fun sendsMms(conversation: Conversation): Boolean = attachments.isNotEmpty() || conversation.group

    /** Whether the composer holds something to send. */
    val canSend: Boolean get() = draft.isNotBlank() || attachments.isNotEmpty()

    /** Sends the draft and the pictures to the open conversation and empties the composer. */
    fun send() {
        val conversation = (nav.top as? MessagesScreen.Thread)?.id?.let(::conversationOf) ?: return
        val text = draft.trim()
        if (!canSend || !canWrite(conversation)) return
        val pictures = attachments
        val mms = sendsMms(conversation)
        draft = ""
        draftChanged = false
        attachments = emptyList()
        launch {
            if (mms) {
                store.sendMms(conversation.id, conversation.people.map { it.number }, text, pictures)
            } else {
                store.send(conversation.id, conversation.people.first().number, text)
            }
        }
    }

    /** Lets the user pick pictures for the open conversation's next message. */
    fun attach() {
        val thread = (nav.top as? MessagesScreen.Thread)?.id ?: return
        val room = MAX_ATTACHMENTS - attachments.size
        if (room <= 0) return
        launch {
            val picked = photos.pick(room)
            // The user may have left the conversation while the picker showed.
            if (picked.isNotEmpty() && draftOf == thread) {
                attachments = (attachments + picked.filter { p -> attachments.none { it.key == p.key } }).take(MAX_ATTACHMENTS)
            }
        }
    }

    /** Lets the user pick a file of any kind for the open conversation's next message. */
    fun attachFile() {
        val thread = (nav.top as? MessagesScreen.Thread)?.id ?: return
        val room = MAX_ATTACHMENTS - attachments.size
        if (room <= 0) return
        launch {
            val picked = photos.pickFiles(room)
            if (picked.isNotEmpty() && draftOf == thread) {
                attachments = (attachments + picked.filter { p -> attachments.none { it.key == p.key } }).take(MAX_ATTACHMENTS)
            }
        }
    }

    /** Takes [attachment] out of the next message. */
    fun detach(attachment: Attachment) {
        attachments = attachments - attachment
    }

    // -----------------------------------------------------------------------------------------
    // Recording a voice message (S4)
    // -----------------------------------------------------------------------------------------

    /** Whether a voice message is being recorded for the open conversation. */
    var recording: Boolean by state(false)
        private set

    /** How long the recording has run, in milliseconds, for the bar that shows it. */
    var recordedMillis: Long by state(0L)
        private set

    // The recording counts its quarters of a second itself, so that a test that moves a
    // VirtualClock sees the time grow without a real clock.
    private var recordTicks = 0

    /**
     * Starts recording a voice message: it asks for the microphone where it must, and stops
     * by itself at [MAX_RECORD_MILLIS], as networks do not take longer messages.
     */
    fun startRecording() {
        val rec = recorder ?: return
        if (recording || attachments.size >= MAX_ATTACHMENTS) return
        launch {
            val answer = asker.ask(PermissionRequest(listOf(MessagePermissions.RecordAudio)))
            if (answer[MessagePermissions.RecordAudio] != PermissionState.Granted) return@launch
            if (!rec.start()) return@launch
            recordTicks = 0
            recordedMillis = 0L
            recording = true
            while (recording) {
                delay(RECORD_TICK_MILLIS)
                if (!recording) break
                recordTicks++
                recordedMillis = recordTicks * RECORD_TICK_MILLIS
                if (recordedMillis >= MAX_RECORD_MILLIS) {
                    stopRecording()
                    break
                }
            }
        }
    }

    /** Stops the recording and puts it among the composer's attachments; nothing when it failed. */
    fun stopRecording() {
        if (!recording) return
        recording = false
        val rec = recorder ?: return
        launch {
            val made = rec.stop()
            // The user may have left the conversation while it recorded.
            if (made != null && draftOf != Long.MIN_VALUE && made.type.startsWith("audio/")) {
                attachments = (attachments + made).take(MAX_ATTACHMENTS)
            }
        }
    }

    /** Throws the recording away and frees the microphone. */
    fun cancelRecording() {
        if (!recording) return
        recording = false
        recorder?.cancel()
    }

    /** Fetches the announced MMS [message] again, after it failed or waited (S4). */
    fun fetch(message: Message) {
        val notice = message.parts.firstOrNull { it is MessagePart.NotFetched } as? MessagePart.NotFetched ?: return
        if (notice.fetch == Fetch.Fetching || role.held != true) return
        if (notice.expires > 0 && notice.expires < dates.now()) return
        messages = messages.map { m ->
            if (m.id != message.id) m else m.copy(parts = m.parts.map { if (it is MessagePart.NotFetched) it.copy(fetch = Fetch.Fetching) else it })
        }
        launch { store.fetch(message.id) }
    }

    /** Shows picture [key] of a message on the whole screen. */
    fun showPicture(key: String) = photos.show(key)

    /** Sends the failed [message] again. */
    fun retry(message: Message) {
        if (!message.outgoing || message.delivery != Delivery.Failed || role.held != true) return
        launch { store.retry(message.id) }
    }

    /** The message a long press chose (I4): the sheet with what can be done with it shows. */
    var chosen: Message? by state(null)
        private set

    /** What the sheet of [chosen] shows: its actions, its details, or the question before deleting. */
    var chosenView: ChosenView by state(ChosenView.Actions)
        private set

    /** The text being forwarded: the list asks which conversation it goes to. */
    var forwarding: String? by state(null)
        private set

    /** A long press on [message]. */
    fun choose(message: Message) {
        chosen = message
        chosenView = ChosenView.Actions
    }

    /** Shows [view] in the chosen message's sheet. */
    fun showChosen(view: ChosenView) {
        if (view == ChosenView.ConfirmDelete && role.held != true) return
        chosenView = view
    }

    /** Closes the chosen message's sheet. */
    fun dismissChosen() {
        chosen = null
    }

    /** Deletes the chosen message, which the user confirmed. Only the default app deletes. */
    fun deleteChosen() {
        val message = chosen ?: return
        chosen = null
        if (role.held != true) return
        messages = messages.filter { it.id != message.id }
        launch { store.delete(message.id) }
    }

    /** Takes the chosen message's text to the list, where the user picks a conversation for it. */
    fun forwardChosen() {
        val text = chosen?.text?.takeIf { it.isNotBlank() } ?: return
        chosen = null
        forwarding = text
        close()
    }

    /** Leaves forwarding without sending anything. */
    fun cancelForwarding() {
        forwarding = null
    }

    /**
     * Whether a conversation was picked for the text being forwarded: then it opens with the text
     * in its composer, to be read and sent.
     */
    private fun takeForwarded(id: Long) {
        val text = forwarding ?: return
        forwarding = null
        draft = text
        draftChanged = true
        draftOf = id
    }

    // Keeps the draft of the conversation the user left; loads the one of [id] when it opens.
    private fun switchDraft(id: Long) {
        if (draftOf == id) return
        keepDraft()
        draftOf = id
        draft = ""
        draftChanged = false
        attachments = emptyList()
        launch {
            val found = store.draft(id)
            if (draftOf == id && !draftChanged) draft = found
        }
    }

    private fun keepDraft() {
        if (!draftChanged || draftOf == Long.MIN_VALUE) return
        draftChanged = false
        val thread = draftOf
        val text = draft
        // Only the default app may write drafts into the phone's messages.
        if (role.held == true) launch { store.saveDraft(thread, text.trimEnd()) }
    }

    /** The pictures loaded so far, by key; a picture that is not here yet shows a placeholder. */
    var pictures: Map<String, Image> by state(emptyMap())
        private set

    // Asked for already, so that each picture is loaded once, while it is on its way too.
    private val asked = HashSet<String>()
    private var watching: Subscription? = null

    init {
        observe(access) { if (it.allowed) start() }
        observe(nav) {
            // A voice message stops when its conversation is left.
            if ((nav.top as? MessagesScreen.Thread)?.id != messagesOf) voice.stop()
            seen()
        }
        observe(role) { seen() }
        val opener: (Long) -> Unit = { openConversation(it) }
        notifier?.onOpen = opener
        // A model released after the next one took over (an activity made again) leaves it be.
        own(Subscription {
            voice.release()
            if (recording) recorder?.cancel()
            if (notifier?.onOpen === opener) {
                notifier.onOpen = null
                notifier.visible = null
            }
        })
    }

    /** Looks at what is allowed: when the app starts and each time it comes to the front. */
    fun resume() {
        resumed = true
        access.check()
        role.check()
        seen()
    }

    /** The app went to the background: new messages notify again. */
    fun pause() {
        resumed = false
        voice.pause()
        // A recording of a hidden app would run on unnoticed: it goes away.
        cancelRecording()
        keepDraft()
        seen()
    }

    /**
     * Asks Android to make kpui the default SMS app, and then for the notifications of new
     * messages, which the default app posts itself.
     */
    fun becomeDefault() {
        role.request { held ->
            if (held) {
                launch {
                    val needed = Kpui.notifications.permissions
                    if (needed.isNotEmpty()) asker.ask(PermissionRequest(needed))
                    if (nav.top == MessagesScreen.BecomeDefault) nav.pop()
                }
            }
        }
    }

    /** Shows what changes when kpui becomes the default SMS app. */
    fun showBecomeDefault() {
        if (nav.top != MessagesScreen.BecomeDefault) nav.push(MessagesScreen.BecomeDefault)
    }

    /** Opens conversation [conversation] and loads its messages. */
    fun openConversation(conversation: Conversation) {
        opened = conversation
        show(conversation.id)
        takeForwarded(conversation.id)
        nav.push(MessagesScreen.Thread(conversation.id))
    }

    /**
     * Opens the conversation with [address], an empty one if there is none yet: where another
     * app's "send a message to" lands (`sms:` and `smsto:` links).
     */
    fun openAddress(address: String) {
        launch {
            val conversation = store.conversationWith(address)
            opened = conversation
            show(conversation.id)
            nav.reset(listOf(MessagesScreen.Conversations, MessagesScreen.Thread(conversation.id)))
        }
    }

    // The open conversation is the one the user sees while the app is in front: it is marked
    // read, and its notification goes, as new messages for it come.
    private fun seen() {
        if ((nav.top as? MessagesScreen.Thread)?.id != draftOf) keepDraft()
        val thread = (nav.top as? MessagesScreen.Thread)?.id?.takeIf { resumed }
        notifier?.visible = thread
        if (thread != null && role.held == true && conversationOf(thread)?.let { it.unread > 0 } != false) {
            notifier?.clear(thread)
            launch { store.markRead(thread) }
        }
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
        switchDraft(id)
        if (messagesOf != id) {
            voice.stop()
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

        /** The pictures one MMS carries at most: networks take about a megabyte in all. */
        const val MAX_ATTACHMENTS = 10

        // A recording counts its time in steps of this length.
        const val RECORD_TICK_MILLIS = 250L

        // What one MMS still takes: three minutes of voice at the rate it is recorded here.
        const val MAX_RECORD_MILLIS = 3 * 60_000L
    }
}
