package dev.kpui.examples.apps.messages

import dev.kpui.Entity
import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.Kpui
import dev.kpui.PermissionRequest
import dev.kpui.PermissionState
import dev.kpui.Subscription
import dev.kpui.examples.apps.AccessModel
import dev.kpui.examples.apps.Dates
import dev.kpui.Nav
import dev.kpui.StateSaver
import dev.kpui.examples.apps.Need
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.RoleModel
import dev.kpui.examples.apps.SampleDates
import dev.kpui.examples.apps.reasonOf
import kotlin.concurrent.Volatile
import dev.kpui.examples.platform.waitingDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The platform names of what the messages app asks for. */
object MessagePermissions {
    const val ReadSms = "android.permission.READ_SMS"
    const val ReadContacts = "android.permission.READ_CONTACTS"

    /** The role of the default SMS app (S2). */
    const val SmsRole = "android.app.role.SMS"

    /** The microphone, for recording a voice message (S4). */
    const val RecordAudio = "android.permission.RECORD_AUDIO"

    /** Sending SMS without being the default app, beside the phone's own messages app (S8). */
    const val SendSms = "android.permission.SEND_SMS"
}

/** How the messages app runs (S8). */
enum class MessagesMode {
    /** It only shows the phone's SMS and MMS: another app is the default, and kpui sees no notifications. */
    Reading,

    /** kpui is the default SMS app (S2): it receives, stores and sends SMS and MMS, and the phone has RCS off. */
    Default,

    /**
     * Beside the phone's own messages app, which stays the default and keeps RCS on: kpui shows
     * the chats it sees in that app's notifications, answers through them, and sends SMS.
     */
    Beside,
}

/** How long the typing in the messages' search field rests before the messages are searched (S6). */
const val SEARCH_DELAY_MILLIS = 250L

/** The most messages a search of the messages shows. */
const val SEARCH_LIMIT = 200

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

    /** Saving the messages into a file, restoring them, and switching to another app (S7). */
    data object Backup : MessagesScreen

    /** The numbers that are blocked, each with the button that unblocks it (S6). */
    data object Blocked : MessagesScreen

    /** The conversations reported as spam, out of the list (S6). */
    data object Spam : MessagesScreen

    /** The archived conversations, out of the list until a new message comes (S1). */
    data object Archived : MessagesScreen

    /** What showing chat messages (RCS) takes and what it cannot do, with the way to the access (S8). */
    data object Chats : MessagesScreen

    /** Which screens are lists of conversations. */
    companion object {
        internal val Lists: Set<MessagesScreen> = setOf(Conversations, Archived, Spam)
    }
}

/**
 * A backup or a restore under way (S7): [done] of about [total] messages so far; [total] is
 * `0` while it is not known (a restore reads the file before it knows).
 */
data class BackupProgress(val restoring: Boolean, val done: Int, val total: Int)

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
    /** Where backups are saved and found (S7), or `null` where the platform has no files to offer. */
    private val backups: BackupPlatform? = null,
    /** The phone's list of blocked numbers (S6), or `null` where there is none. */
    private val blocker: BlockedNumbers? = null,
    /** The access to the notifications of the phone's own messages app (S8), or `null` where there is none. */
    private val chats: ChatAccess? = null,
    /** What opens and reads the links in messages (S1), or `null` where they are only text. */
    links: LinkReader? = null,
    /** Where backups are written and read; the tests pass `Dispatchers.Unconfined`, which works at once. */
    private val io: CoroutineDispatcher = waitingDispatcher,
) : Entity() {
    /** The messages, and the contacts for the names. */
    val access = AccessModel(Need(listOf(MessagePermissions.ReadSms, MessagePermissions.ReadContacts)), asker)

    /** The voice message that plays in the open conversation (S4). */
    val voice = VoiceModel(audio)

    /** The previews of the links in messages, each loaded when the user asks for it (S1). */
    val links = LinkPreviews(links)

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
     * Whether [messages] begin with the conversation's very first one. Until then the ones
     * before them are read with [loadOlder].
     */
    var fromTheStart: Boolean by state(false)
        private set

    // How far back the open conversation is wanted: as far as the user scrolled up in it, or
    // to the message a search found.
    private var wantedSince = Long.MAX_VALUE

    // One read at a time, and what is to be read after it: all of what is wanted, or one more page.
    private var reading = false
    private var readAgain = false
    private var readOlder = false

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
     * The pictures, videos, recordings and files picked or recorded to go with the draft (S4).
     * They belong to the open conversation and are not kept when the user leaves it.
     */
    var attachments: List<Attachment> by state(emptyList())
        private set

    /**
     * What the composer tells the user about its attachments (S4): one that does not fit in
     * an MMS, or a message that could not go with them. `null` when there is nothing to say.
     */
    var notice: String? by state(null)
        private set

    // The keys of the recordings among [attachments], which the recorder deletes once they
    // were sent or taken out.
    private val recorded = HashSet<String>()

    /**
     * Whether the user can write in [conversation]: as chat while the phone's own app shows a
     * notification of it that takes a reply (S8), as the default SMS app to everyone the
     * phone's messages know, and beside the phone's own app as SMS to one number.
     */
    fun canWrite(conversation: Conversation): Boolean = when {
        repliesAsChat(conversation) -> true
        role.held == true -> conversation.people.isNotEmpty() && (conversation.chat == null || smsNumber(conversation) != null)
        chatAccess -> smsNumber(conversation) != null
        else -> false
    }

    // The one number an SMS to [conversation] goes to; none for a group or a chat without one.
    private fun smsNumber(conversation: Conversation): String? =
        conversation.people.singleOrNull()?.number?.takeIf { !conversation.group && it.isNotBlank() }

    /**
     * Whether what the composer holds goes as MMS: it carries attachments, or the conversation
     * is a group, whose messages reach everyone only as MMS.
     */
    fun sendsMms(conversation: Conversation): Boolean =
        !repliesAsChat(conversation) && (attachments.isNotEmpty() || conversation.group)

    /**
     * Whether pictures, files and voice messages can go to [conversation]: as MMS, which only
     * the default app sends. A notification's reply action takes text alone.
     */
    fun canAttach(conversation: Conversation): Boolean = role.held == true && !repliesAsChat(conversation)

    /** Whether the composer holds something to send. */
    val canSend: Boolean get() = draft.isNotBlank() || attachments.isNotEmpty()

    /** Sends the draft and the attachments to the open conversation and empties the composer. */
    fun send() {
        val conversation = (nav.top as? MessagesScreen.Thread)?.id?.let(::conversationOf) ?: return
        val text = draft.trim()
        if (!canSend || !canWrite(conversation) || recording) return
        val chat = repliesAsChat(conversation)
        val mms = sendsMms(conversation)
        if (chat && text.isEmpty()) return
        // A chat takes text alone: what was attached before it became one stays.
        val sending = if (mms) attachments else emptyList()
        draft = ""
        draftChanged = false
        attachments = attachments - sending.toSet()
        notice = null
        launch {
            val why = try {
                if (mms) sendMms(conversation, text, sending) else sendText(conversation, text, chat)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The notification went while the user wrote, and no SMS can stand in.
                if (chat && e is IllegalStateException) "Not sent: $systemApp no longer shows a notification of this chat to answer."
                else "Not sent. ${reasonOf(e)}"
            }
            if (why != null) giveBack(conversation, text, sending, why)
            // The store has what it needs of the recordings: their files can go.
            else for (a in sending) forgetRecording(a)
        }
    }

    // Both answer why nothing was sent, or `null` when the message is on its way.
    private suspend fun sendText(conversation: Conversation, text: String, chat: Boolean): String? {
        // Beside the phone's own app, Android asks once whether kpui may send SMS.
        if (!chat && role.held != true) {
            val answer = asker.ask(PermissionRequest(listOf(MessagePermissions.SendSms)))
            if (answer[MessagePermissions.SendSms] != PermissionState.Granted) return "kpui may not send text messages. Allow SMS for it in the phone's settings."
        }
        store.send(conversation.id, conversation.people.firstOrNull()?.number.orEmpty(), text)
        return null
    }

    private suspend fun sendMms(conversation: Conversation, text: String, sending: List<Attachment>): String? =
        store.sendMms(conversation.id, conversation.people.map { it.number }, text, sending).takeIf { it.isNotEmpty() }?.let(::tooLarge)

    // What was not sent, and why, until its conversation is opened again.
    private class Unsent(val text: String, val attachments: List<Attachment>, val why: String)

    private val unsent = HashMap<Long, Unsent>()

    /** The conversation whose message was not sent after the user had left it, while the list says so. */
    var unsentTo: Conversation? by state(null)
        private set

    private var unsentJob: Job? = null

    // Nothing went: the composer gets it back with [why]. What was typed meanwhile stays, below it.
    // Where the user left the conversation it waits there, and they are told where they are now.
    private fun giveBack(conversation: Conversation, text: String, sending: List<Attachment>, why: String) {
        val id = conversation.id
        val before = unsent.remove(id)
        unsent[id] = Unsent(joined(before?.text.orEmpty(), text), before?.attachments.orEmpty() + sending, why)
        if (draftOf == id && MessagesScreen.Thread(id) in nav.stack) {
            takeUnsent(id)
            return
        }
        // The draft shows in the list, and outlives the app.
        launch {
            try {
                if (role.held == true || id < 0) store.saveDraft(id, joined(text, store.draft(id)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // [unsent] has it for as long as the app runs.
            }
        }
        if (nav.top is MessagesScreen.Thread) {
            notice = "Your message to ${conversation.title} was not sent. It is back in that conversation."
            return
        }
        unsentTo = conversation
        unsentJob?.cancel()
        unsentJob = launch {
            delay(UNSENT_MILLIS)
            unsentTo = null
        }
    }

    // Puts what was not sent back into the composer of conversation [id], which is the one it shows.
    private fun takeUnsent(id: Long) {
        val back = unsent.remove(id) ?: return
        draft = joined(back.text, draft)
        draftChanged = true
        attachments = back.attachments + attachments
        notice = back.why
        if (unsentTo?.id == id) unsentTo = null
    }

    // [first] and what was written after it. A draft saved while [first] was typed is a part of it.
    private fun joined(first: String, then: String): String = when {
        then.isBlank() || first.startsWith(then) -> first
        first.isBlank() || then.startsWith("$first\n") -> then
        else -> "$first\n$then"
    }

    /** Lets the user pick pictures and videos for the open conversation's next message. */
    fun attach() = pickInto { photos.pick(it) }

    /** Lets the user pick a file of any kind for the open conversation's next message. */
    fun attachFile() = pickInto { photos.pickFiles(it) }

    private fun pickInto(pick: suspend (Int) -> List<Attachment>) {
        val thread = (nav.top as? MessagesScreen.Thread)?.id ?: return
        val room = MAX_ATTACHMENTS - attachments.size
        if (room <= 0) return
        launch {
            val picked = pick(room)
            // The user may have left the conversation while the picker showed.
            if (picked.isNotEmpty() && draftOf == thread) add(picked.filter { p -> attachments.none { it.key == p.key } })
        }
    }

    // Adds [more] to the composer, but not what would make the message larger than one MMS:
    // the user hears of that at once, not after writing the rest.
    private fun add(more: List<Attachment>) {
        val kept = ArrayList(attachments)
        val refused = ArrayList<Attachment>()
        for (a in more) {
            if (kept.size >= MAX_ATTACHMENTS || !fits(kept + a)) refused += a else kept += a
        }
        attachments = kept
        notice = refused.takeIf { it.isNotEmpty() }?.let(::tooLarge)
        for (a in refused) forgetRecording(a)
    }

    /**
     * Whether [all] fit in one MMS: the videos, sounds and files as they are, each picture in
     * at least the little room it is shrunk into. A size the platform did not say counts as
     * none; the store refuses it when it sends.
     */
    private fun fits(all: List<Attachment>): Boolean {
        val asIs = all.filter { !isPicture(it) }.sumOf { it.size.coerceAtLeast(0) }
        val pictures = all.count { isPicture(it) } * MIN_PICTURE_BYTES.toLong()
        return asIs + pictures <= roomBytes()
    }

    // What one MMS has for attachments.
    private fun roomBytes(): Long = (store.mmsMaxBytes - MMS_OVERHEAD_BYTES).toLong()

    private fun tooLarge(refused: List<Attachment>): String {
        val limit = "${store.mmsMaxBytes / 1024} KB"
        val what = refused.singleOrNull()?.name?.takeIf { it.isNotBlank() }?.let { "“$it” is" }
            ?: if (refused.size == 1) "This attachment is" else "${refused.size} attachments are"
        return "$what too large for a picture message, which takes at most $limit."
    }

    /** Takes [attachment] out of the next message. */
    fun detach(attachment: Attachment) {
        attachments = attachments - attachment
        notice = null
        forgetRecording(attachment)
    }

    /** Hides what [notice] said. */
    fun dismissNotice() {
        notice = null
    }

    // Deletes [attachment] when it is a recording that is no longer needed.
    private fun forgetRecording(attachment: Attachment) {
        if (recorded.remove(attachment.key)) recorder?.discard(attachment)
    }

    // Empties the composer's attachments, deleting its recordings.
    private fun dropAttachments() {
        for (a in attachments) forgetRecording(a)
        attachments = emptyList()
        notice = null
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

    /** How long the recording may run: what still fits in the message, at most three minutes. */
    var recordLimitMillis: Long by state(MAX_RECORD_MILLIS)
        private set

    // The conversation a recording is for, from the press on the button until it was handed
    // over or thrown away; Long.MIN_VALUE while there is none. Set at once, so that a second
    // press while the microphone is asked for starts no second recorder.
    private var recordingFor = Long.MIN_VALUE

    // Counts the recordings that ended, so that the work of one (asking, starting, counting,
    // stopping) does nothing once it was cancelled or stopped.
    private var recordingRun = 0

    // The recording counts its quarters of a second itself, so that a test that moves a
    // VirtualClock sees the time grow without a real clock.
    private var recordTicks = 0

    /**
     * Starts recording a voice message for the open conversation: it asks for the microphone
     * where it must, and stops by itself at [recordLimitMillis], as networks do not take
     * larger messages.
     */
    fun startRecording() {
        val rec = recorder ?: return
        val thread = (nav.top as? MessagesScreen.Thread)?.id ?: return
        if (recordingFor != Long.MIN_VALUE || attachments.size >= MAX_ATTACHMENTS) return
        val pictures = attachments.count { isPicture(it) } * MIN_PICTURE_BYTES.toLong()
        val room = roomBytes() - pictures - attachments.filter { !isPicture(it) }.sumOf { it.size.coerceAtLeast(0) }
        val limit = minOf(MAX_RECORD_MILLIS, room * 1000 / rec.bytesPerSecond / RECORD_TICK_MILLIS * RECORD_TICK_MILLIS)
        if (limit < MIN_RECORD_MILLIS) {
            notice = "No room is left in this message for a voice message."
            return
        }
        recordingFor = thread
        val run = recordingRun
        notice = null
        launch {
            val answer = asker.ask(PermissionRequest(listOf(MessagePermissions.RecordAudio)))
            if (run != recordingRun) return@launch
            if (answer[MessagePermissions.RecordAudio] != PermissionState.Granted) {
                recordingFor = Long.MIN_VALUE
                // Refused for good, Android asks no more: without a word the button looks broken.
                notice = if (answer[MessagePermissions.RecordAudio] == PermissionState.DeniedForGood) {
                    "A voice message needs the microphone. Allow it for this app in the phone's settings."
                } else {
                    "A voice message needs the microphone. Tap it again and allow it."
                }
                return@launch
            }
            val started = rec.start(limit, room)
            if (run != recordingRun) {
                // Cancelled while the recorder started: it gives the microphone back.
                if (started) rec.cancel()
                return@launch
            }
            if (!started) {
                recordingFor = Long.MIN_VALUE
                notice = "The microphone did not start. Another app may be using it, a call for example."
                return@launch
            }
            recordTicks = 0
            recordedMillis = 0L
            recordLimitMillis = limit
            recording = true
            while (true) {
                delay(RECORD_TICK_MILLIS)
                if (run != recordingRun || !recording) break
                recordTicks++
                recordedMillis = recordTicks * RECORD_TICK_MILLIS
                if (recordedMillis >= limit) {
                    stopRecording()
                    break
                }
            }
        }
    }

    /** Stops the recording and puts it among the composer's attachments; when it failed, [notice] says so. */
    fun stopRecording() {
        if (!recording) return
        val rec = recorder ?: return
        val thread = recordingFor
        recording = false
        val run = ++recordingRun
        launch {
            val made = rec.stop()
            // A cancel while it stopped already let the next recording begin.
            if (run == recordingRun) recordingFor = Long.MIN_VALUE
            if (made == null) {
                if (run == recordingRun && draftOf == thread) notice = "Nothing was recorded. Try again, and speak a little longer."
                return@launch
            }
            recorded += made.key
            // The user may have left the conversation, or thrown the recording away, meanwhile.
            if (run == recordingRun && draftOf == thread && made.type.startsWith("audio/")) add(listOf(made)) else forgetRecording(made)
        }
    }

    /**
     * Whether leaving the conversation would lose a voice message: one attached and not sent,
     * or one being recorded for longer than a wrong tap takes ([worthAsking]).
     */
    val holdsVoiceMessage: Boolean get() = recording && worthAsking || attachments.any(::isRecording)

    /** Whether the running recording is long enough to ask before it is thrown away. */
    val worthAsking: Boolean get() = recordedMillis >= ASK_RECORD_MILLIS

    /** Whether [attachment] was recorded here, so that taking it out deletes it. */
    fun isRecording(attachment: Attachment): Boolean = attachment.key in recorded

    /** Throws the recording away and frees the microphone; one still starting does not begin. */
    fun cancelRecording() {
        if (recordingFor == Long.MIN_VALUE) return
        recordingFor = Long.MIN_VALUE
        recordingRun++
        if (recording) {
            recording = false
            recorder?.cancel()
        }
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

    /**
     * Whether [message] can be deleted: the phone's messages only by the default app, a
     * captured chat (S8) always, as it lies in kpui's own store.
     */
    fun canDelete(message: Message): Boolean = role.held == true || message.chat

    /** Shows [view] in the chosen message's sheet. */
    fun showChosen(view: ChosenView) {
        if (view == ChosenView.ConfirmDelete && chosen?.let(::canDelete) != true) return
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
        if (!canDelete(message)) return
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
        // What was not sent there, and came back when it opened, is not in its way.
        draft = if (notice != null) joined(draft, text) else text
        draftChanged = true
        draftOf = id
    }

    // Keeps the draft of the conversation the user left; loads the one of [id] when it opens.
    private fun switchDraft(id: Long) {
        if (draftOf == id) {
            takeUnsent(id)
            return
        }
        // A recording belongs to the conversation it was started in.
        cancelRecording()
        keepDraft()
        draftOf = id
        draft = ""
        draftChanged = false
        dropAttachments()
        takeUnsent(id)
        val back = draft
        launch {
            val found = store.draft(id)
            if (draftOf == id && (!draftChanged || back.isNotEmpty() && draft == back)) draft = joined(back, found)
        }
    }

    private fun keepDraft() {
        if (!draftChanged || draftOf == Long.MIN_VALUE) return
        draftChanged = false
        val thread = draftOf
        val text = draft
        // Only the default app may write drafts into the phone's messages.
        // A captured chat's draft (S8) is kpui's own to keep.
        if (role.held == true || thread < 0) launch {
            try {
                store.saveDraft(thread, text.trimEnd())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The composer still has it, and it is kept the next time the user leaves.
                if (draftOf == thread) draftChanged = true
            }
        }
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
            // The message a search led to is marked while its conversation is open.
            if (marked != null && nav.top !is MessagesScreen.Thread) marked = null
            // A voice message stops when its conversation is left, and one being recorded goes.
            if ((nav.top as? MessagesScreen.Thread)?.id != messagesOf) voice.stop()
            if (recordingFor != Long.MIN_VALUE && (nav.top as? MessagesScreen.Thread)?.id != recordingFor) cancelRecording()
            seen()
        }
        observe(role) {
            seen()
            loadBlocked()
        }
        val opener: (Long) -> Unit = { openConversation(it) }
        notifier?.onOpen = opener
        // A model released after the next one took over (an activity made again) leaves it be.
        own(Subscription {
            voice.release()
            cancelRecording()
            for (a in attachments + unsent.values.flatMap { it.attachments }) forgetRecording(a)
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
        val sees = chats?.allowed() == true
        if (sees && !chatAccess && role.held != true) {
            // Turned on a moment ago: kpui posts its own notifications of the chats, which
            // Android 13 and later ask the user about.
            launch {
                val needed = Kpui.notifications.permissions
                if (needed.isNotEmpty()) asker.ask(PermissionRequest(needed))
            }
        }
        chatAccess = sees
        seen()
        (nav.top as? MessagesScreen.Thread)?.id?.let {
            loadSim(it)
            loadChatReply(it)
        }
    }

    /** The app went to the background: new messages notify again. */
    fun pause() {
        resumed = false
        voice.pause()
        // A recording of a hidden app would run on unnoticed: it goes away. One that is still
        // asking for the microphone is left be, since the system's question pauses the app.
        if (recording) cancelRecording()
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
        showScreen(MessagesScreen.BecomeDefault)
    }

    // -----------------------------------------------------------------------------------------
    // Chat messages (RCS) through the notifications of the phone's own app (S8)
    // -----------------------------------------------------------------------------------------

    /** Whether chats can be shown here at all: the platform lets apps read notifications. */
    val canShowChats: Boolean get() = chats != null

    /** What the phone's own messages app is called. */
    val systemApp: String get() = chats?.systemApp ?: "Google Messages"

    /** Whether kpui may read the notifications; looked at each time the app comes to the front. */
    var chatAccess: Boolean by state(false)
        private set

    /** How the app runs now: as the default app, beside the phone's own, or only reading. */
    val mode: MessagesMode
        get() = when {
            role.held == true -> MessagesMode.Default
            chatAccess -> MessagesMode.Beside
            else -> MessagesMode.Reading
        }

    // Whether the open conversation's next message goes as chat, and the conversation it is for.
    private var chatReply: Boolean by state(false)
    private var chatReplyOf = Long.MIN_VALUE

    /**
     * Whether a message to [conversation], the open one, goes as a chat message through the
     * phone's own app: while that app shows a notification of it that takes a reply.
     */
    fun repliesAsChat(conversation: Conversation): Boolean = chatReply && chatReplyOf == conversation.id

    private fun loadChatReply(id: Long) {
        if (chatReplyOf != id) chatReply = false
        chatReplyOf = id
        launch {
            val found = store.sendsChat(id)
            if (chatReplyOf == id) chatReply = found
        }
    }

    /** Shows what chat messages take and what they cannot do. */
    fun showChats() {
        if (!canShowChats) return
        showScreen(MessagesScreen.Chats)
    }

    /** Opens the system's page where the user gives kpui the notifications, or takes them back. */
    fun openChatAccess() {
        chats?.openSettings()
    }

    // -----------------------------------------------------------------------------------------
    // Search over all messages (S6)
    // -----------------------------------------------------------------------------------------

    /** What the list's search field holds; while it holds something, the list shows [hits]. */
    var query: String by state("")
        private set

    /** The messages that hold [query], the latest first, once the search came back. */
    var hits: List<MessageHit> by state(emptyList())
        private set

    /** Whether [hits] are those of [query]: to tell "nothing found" from "still looking". */
    var searched: Boolean by state(false)
        private set

    private var searchJob: Job? = null

    /**
     * The search field changed: a moment after the typing stops, every conversation is searched
     * for [text]. An empty field shows the conversations again.
     */
    fun search(text: String) {
        query = text
        searchJob?.cancel()
        val wanted = text.trim()
        if (wanted.isEmpty()) {
            hits = emptyList()
            searched = false
            return
        }
        searched = false
        searchJob = launch {
            delay(SEARCH_DELAY_MILLIS)
            val found = store.search(wanted, SEARCH_LIMIT)
            if (query.trim() == wanted) {
                hits = found
                searched = true
            }
        }
    }

    /** The message a search led to: its conversation scrolls to it and marks it. */
    var marked: String? by state(null)
        private set

    /** Opens the conversation of [hit] at its message. */
    fun openHit(hit: MessageHit) {
        val conversation = conversationOf(hit.conversation)
        if (conversation != null) openConversation(conversation) else openConversation(hit.conversation)
        marked = hit.messageId
        if (hit.at < wantedSince) {
            wantedSince = hit.at
            readMessages()
        }
    }

    // -----------------------------------------------------------------------------------------
    // Two SIMs (S6)
    // -----------------------------------------------------------------------------------------

    /** The phone's SIMs that can send; the composer offers a choice only with two or more. */
    var sims: List<Sim> by state(emptyList())
        private set

    // The SIM the open conversation sends with, by id, and the conversation it is for.
    private var simId: Int? by state(null)
    private var simOfThread = Long.MIN_VALUE

    /** The SIM the open conversation sends with, or `null` where there is nothing to choose. */
    val sim: Sim? get() = if (sims.size < 2) null else sims.firstOrNull { it.id == simId }

    /**
     * "SIM 2" for a message that came in on or went with the second SIM, on a phone with two;
     * `null` where there is nothing to tell apart.
     */
    fun simLabelOf(message: Message): String? {
        if (sims.size < 2) return null
        val id = message.sim ?: return null
        return sims.firstOrNull { it.id == id }?.label
    }

    /** Makes [sim] the SIM that the open conversation sends with, now and next time. */
    fun chooseSim(sim: Sim) {
        val thread = (nav.top as? MessagesScreen.Thread)?.id ?: return
        if (sims.none { it.id == sim.id }) return
        simId = sim.id
        simOfThread = thread
        launch { store.chooseSim(thread, sim.id) }
    }

    // Asks the store which SIM conversation [id] sends with; a SIM put in or taken out shows
    // when the app comes back.
    private fun loadSim(id: Long) {
        if (simOfThread != id) simId = null
        simOfThread = id
        launch {
            val found = store.sims()
            sims = found
            val chosen = if (found.size < 2) null else store.simOf(id)
            if (simOfThread == id) simId = chosen
        }
    }

    // -----------------------------------------------------------------------------------------
    // Spam (S6)
    // -----------------------------------------------------------------------------------------

    /** The conversations the user reported as spam. */
    var spam: Set<Long> by state(emptySet())
        private set

    /** The conversations of the list: all but those reported as spam or archived. */
    val listed: List<Conversation>
        get() = if (spam.isEmpty() && archived.isEmpty()) conversations else conversations.filter { it.id !in spam && !isArchived(it) }

    /** The conversations reported as spam, the latest first. */
    val spamConversations: List<Conversation> get() = conversations.filter { it.id in spam }

    /** Whether [conversation] was reported as spam. */
    fun isSpam(conversation: Conversation): Boolean = conversation.id in spam

    /**
     * Reports [conversation] as spam: it leaves the list for the spam folder, its messages stop
     * notifying, and where kpui may, its sender is blocked too, so that nothing more comes.
     * A group's people are not blocked: one of them may be a friend.
     */
    fun reportSpam(conversation: Conversation) {
        spam = spam + conversation.id
        launch { store.markSpam(conversation.id, true) }
        notifier?.clear(conversation.id)
        if (canBlock && !conversation.group && !isBlocked(conversation)) block(conversation)
        if ((nav.top as? MessagesScreen.Thread)?.id == conversation.id) nav.pop()
    }

    /** Takes [conversation] out of the spam folder, back into the list. Its sender stays blocked until unblocked. */
    fun notSpam(conversation: Conversation) {
        spam = spam - conversation.id
        launch { store.markSpam(conversation.id, false) }
    }

    /** Shows the conversations reported as spam. */
    fun showSpam() {
        showScreen(MessagesScreen.Spam)
    }

    // -----------------------------------------------------------------------------------------
    // Archived (S1)
    // -----------------------------------------------------------------------------------------

    /**
     * The archived conversations, each with the time of its latest message when it was
     * archived; one with a later message is back in the list.
     */
    var archived: Map<Long, Long> by state(emptyMap())
        private set

    /** The archived conversations without a newer message, the latest first; none of them is spam. */
    val archivedConversations: List<Conversation>
        get() = if (archived.isEmpty()) emptyList() else conversations.filter { it.id !in spam && isArchived(it) }

    /** Whether [conversation] is archived and nothing came since. */
    fun isArchived(conversation: Conversation): Boolean = archived[conversation.id]?.let { conversation.at <= it } == true

    /**
     * Archives [conversation]: it leaves the list for the archived folder until a message comes
     * or goes in it. Only the app's own mark changes, not the phone's messages. An open
     * conversation closes, as Google's Messages closes it.
     */
    fun archive(conversation: Conversation) {
        archived = archived + (conversation.id to conversation.at)
        launch { store.markArchived(conversation.id, conversation.at) }
        if ((nav.top as? MessagesScreen.Thread)?.id == conversation.id) nav.pop()
    }

    /** Takes [conversation] out of the archived folder, back into the list. */
    fun unarchive(conversation: Conversation) {
        archived = archived - conversation.id
        launch { store.markArchived(conversation.id, null) }
    }

    /** The conversation that a swipe has just archived, for as long as one tap takes that back. */
    var justArchived: Conversation? by state(null)
        private set
    private var forgetsArchived: Job? = null

    /** Archives [conversation], which was pushed out of the list, and offers for [UNDO_MILLIS] to take it back. */
    fun archiveSwiped(conversation: Conversation) {
        archive(conversation)
        justArchived = conversation
        forgetsArchived?.cancel()
        forgetsArchived = launch {
            delay(UNDO_MILLIS)
            justArchived = null
        }
    }

    /** Brings back what [archiveSwiped] took out of the list. */
    fun undoArchive() {
        forgetsArchived?.cancel()
        justArchived?.let(::unarchive)
        justArchived = null
    }

    /** Shows the archived conversations. */
    fun showArchived() {
        showScreen(MessagesScreen.Archived)
    }

    // -----------------------------------------------------------------------------------------
    // Blocked numbers (S6)
    // -----------------------------------------------------------------------------------------

    /** The numbers on the phone's list of blocked numbers, as far as kpui may read it. */
    var blocked: List<String> by state(emptyList())
        private set

    /** Whether numbers can be blocked here: the platform has a list, and only the default app may change it. */
    val canBlock: Boolean get() = blocker != null && role.held == true

    /** Whether [conversation] is with one sender who is blocked. */
    fun isBlocked(conversation: Conversation): Boolean {
        if (conversation.group) return false
        val number = conversation.people.firstOrNull()?.number ?: return false
        return blocked.any { sameSender(it, number) }
    }

    /**
     * Blocks the sender of [conversation]: the system then keeps their messages and calls
     * away, from every app. A group has no one sender to block.
     */
    fun block(conversation: Conversation) {
        val list = blocker ?: return
        if (!canBlock || conversation.group) return
        val number = conversation.people.firstOrNull()?.number ?: return
        if (blocked.none { sameSender(it, number) }) blocked = blocked + number
        launch {
            list.block(number)
            loadBlocked()
        }
    }

    /** Takes [number] off the list of blocked numbers. */
    fun unblock(number: String) {
        val list = blocker ?: return
        if (!canBlock) return
        blocked = blocked.filter { !sameSender(it, number) }
        launch {
            list.unblock(number)
            loadBlocked()
        }
    }

    /** Shows the numbers that are blocked. */
    fun showBlocked() {
        if (!canBlock) return
        showScreen(MessagesScreen.Blocked)
    }

    // Reads the list again; only the default app may, so it is empty for any other.
    private fun loadBlocked() {
        val list = blocker ?: return
        if (role.held != true) {
            blocked = emptyList()
            return
        }
        launch { blocked = list.numbers() }
    }

    // -----------------------------------------------------------------------------------------
    // Backup, restore and moving back (S7)
    // -----------------------------------------------------------------------------------------

    // The store's messages as a whole, where it can hand them over.
    private val archive: MessageArchive? get() = store as? MessageArchive

    /** Whether the app can save and restore its messages here: the platform gives files, the store its messages. */
    val canBackUp: Boolean get() = backups != null && archive != null

    /** The backup or restore under way, or `null` when none is. */
    var backupProgress: BackupProgress? by state(null)
        private set

    /** What the last backup or restore came to, for the line under the buttons; `null` before one. */
    var backupResult: String? by state(null)
        private set

    // How many messages the work under way has handled, counted on the thread that writes or
    // reads the file and shown from here every so often.
    @Volatile
    private var backupCounted = 0

    /** Shows the page of backups and of switching to another app. */
    fun showBackup() {
        if (!canBackUp) return
        showScreen(MessagesScreen.Backup)
    }

    /** Whether the system's page of default apps can be opened from here. */
    val canOpenDefaultApps: Boolean get() = backups != null

    /** Opens the system's page of default apps, where the user picks another messages app. */
    fun openDefaultApps() {
        backups?.openDefaultApps()
    }

    /**
     * Saves every message into a file the user picks: as XML that a restore reads back, or,
     * with [asText], as text to read. Pictures and other files of an MMS are in the XML; the
     * text names them. Nothing starts while another backup or restore runs.
     */
    fun backUp(asText: Boolean = false) {
        val platform = backups ?: return
        val archive = archive ?: return
        if (backupProgress != null) return
        backupResult = null
        backupProgress = BackupProgress(restoring = false, done = 0, total = 0)
        launch {
            val madeAt = dates.now()
            val name = "messages-${isoDay(dates.day(madeAt))}" + if (asText) ".txt" else ".xml"
            val sink = try {
                platform.create(name, if (asText) "text/plain" else "text/xml")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                backupResult = "The file could not be made. ${reasonOf(e)}"
                null
            }
            if (sink == null) {
                backupProgress = null
                return@launch
            }
            backupCounted = 0
            val shown = showProgress(restoring = false)
            try {
                val total = archive.backupCount()
                backupProgress = BackupProgress(restoring = false, done = 0, total = total)
                withContext(io) {
                    val text = BackupText(dates)
                    sink.write(if (asText) text.header(madeAt) else SmsBackupXml.header(total, madeAt))
                    archive.backUp { conversation, message ->
                        sink.write(if (asText) text.lines(conversation, message) else SmsBackupXml.element(message, dates))
                        backupCounted++
                    }
                    if (!asText) sink.write(SmsBackupXml.FOOTER)
                    sink.close()
                }
                val n = backupCounted
                backupResult = "Saved ${count(n)} in “$name”."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { withContext(io) { sink.close() } }
                backupResult = "The backup stopped after ${count(backupCounted)}. ${reasonOf(e)}"
            } finally {
                shown.cancel()
                backupProgress = null
            }
        }
    }

    /**
     * Puts the messages of a backup the user picks back on the phone, leaving out those that are
     * there already, so that restoring the same file twice changes nothing. Only the default
     * SMS app may write messages, so it does nothing before kpui is the default.
     */
    fun restore() {
        val platform = backups ?: return
        val archive = archive ?: return
        if (backupProgress != null || role.held != true) return
        backupResult = null
        backupProgress = BackupProgress(restoring = true, done = 0, total = 0)
        launch {
            val source = try {
                platform.open()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                backupResult = "The file could not be opened. ${reasonOf(e)}"
                null
            }
            if (source == null) {
                backupProgress = null
                return@launch
            }
            backupCounted = 0
            val shown = showProgress(restoring = true)
            try {
                val stored = withContext(io) {
                    try {
                        archive.restore { keep -> SmsBackupXml.read(source) { message -> keep(message); backupCounted++ } }
                    } finally {
                        source.close()
                    }
                }
                val read = backupCounted
                backupResult = when {
                    read == 0 -> "The backup holds no messages."
                    stored == 0 -> "All ${count(read)} of the backup were on the phone already."
                    stored == read -> "Restored ${count(stored)}."
                    else -> "Restored ${count(stored)}; the other ${read - stored} were on the phone already."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: BackupFormatException) {
                backupResult = e.message
            } catch (e: Exception) {
                backupResult = "The restore stopped after ${count(backupCounted)}. ${reasonOf(e)}"
            } finally {
                shown.cancel()
                backupProgress = null
            }
        }
    }

    // Copies the count of the work under way into the state that the page shows, a few times
    // a second, rather than drawing the page again for each message.
    private fun showProgress(restoring: Boolean) = launch {
        while (true) {
            delay(BACKUP_PROGRESS_MILLIS)
            val now = backupProgress ?: break
            if (now.restoring == restoring && now.done != backupCounted) backupProgress = now.copy(done = backupCounted)
        }
    }

    private fun count(n: Int): String = if (n == 1) "1 message" else "$n messages"

    /** Opens conversation [conversation] and loads its messages. */
    fun openConversation(conversation: Conversation) {
        opened = conversation
        show(conversation.id)
        takeForwarded(conversation.id)
        marked = null
        // From a list it slides in. On a tablet the list stays beside what is open, so the
        // conversation takes the place of whatever is over the list.
        val lists = nav.stack.filter { it in MessagesScreen.Lists }
        val thread = MessagesScreen.Thread(conversation.id)
        if (lists.size == nav.stack.size) nav.push(thread) else nav.reset(lists + thread)
    }

    // Opens a list or a page from the list's menu. The menu is there beside an open conversation
    // or page too: another list closes those, a page that is open already is not opened twice.
    private fun showScreen(screen: MessagesScreen) {
        if (screen in MessagesScreen.Lists) nav.popTo { it == MessagesScreen.Conversations }
        if (screen in nav.stack) nav.popTo { it == screen } else nav.push(screen)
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
        // Beside the phone's own app, reading marks the captured chats and presses that app's
        // "Mark as read" (S8); the phone's messages themselves are only the default app's to mark.
        if (thread != null && mode != MessagesMode.Reading && conversationOf(thread)?.let { it.unread > 0 } != false) {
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

    /**
     * Keeps the screens across Android dropping the activity (`KpuiView.keepState`): the
     * conversation that was open opens again, with its messages loaded, as from a notification.
     */
    fun stateSaver(): StateSaver = nav.saver(
        encode = { screen ->
            when (screen) {
                MessagesScreen.Conversations -> "list"
                is MessagesScreen.Thread -> "thread:${screen.id}"
                MessagesScreen.BecomeDefault -> "default"
                MessagesScreen.Backup -> "backup"
                MessagesScreen.Blocked -> "blocked"
                MessagesScreen.Spam -> "spam"
                MessagesScreen.Archived -> "archived"
                MessagesScreen.Chats -> "chats"
            }
        },
        decode = { text ->
            when {
                text == "list" -> MessagesScreen.Conversations
                text.startsWith("thread:") -> text.substringAfter(':').toLongOrNull()?.let { MessagesScreen.Thread(it) }
                text == "default" -> MessagesScreen.BecomeDefault
                text == "backup" -> MessagesScreen.Backup
                text == "blocked" -> MessagesScreen.Blocked
                text == "spam" -> MessagesScreen.Spam
                text == "archived" -> MessagesScreen.Archived
                text == "chats" -> MessagesScreen.Chats
                else -> null
            }
        },
        restore = { screens ->
            // Under a page too: going back from it shows the conversation.
            val thread = screens.lastOrNull { it is MessagesScreen.Thread } as? MessagesScreen.Thread
            if (thread != null) {
                if (opened?.id != thread.id) opened = null
                show(thread.id)
            }
            nav.reset(screens)
        },
    )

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
            fromTheStart = false
        }
        // Opened again it starts at its end, and needs no more than that; one that is open
        // already may be scrolled far up.
        if ((nav.top as? MessagesScreen.Thread)?.id != id) wantedSince = Long.MAX_VALUE
        readMessages()
        loadSim(id)
        loadChatReply(id)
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

    /** [part] as a request that plays it, or `null` for a picture that stands still. */
    fun moving(part: MessagePart.Picture): ImageRequest? = if (part.mayMove) store.movingPicture(part.key) else null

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
                if (messagesOf != Long.MIN_VALUE) {
                    readMessages()
                    loadChatReply(messagesOf)
                }
            })
        }
        load()
    }

    private fun load() {
        launch {
            val found = store.conversations()
            spam = store.spam()
            archived = stillArchived(store.archived(), found)
            conversations = found
            loaded = true
            // The open one gets its new title and photo, if they changed.
            opened?.let { current -> found.firstOrNull { it.id == current.id }?.let { opened = it } }
        }
    }

    // The marks of [marks] that still hold: a conversation with a message since its mark is
    // back in the list, and the mark is taken away, so that archiving it again starts afresh.
    private fun stillArchived(marks: Map<Long, Long>, found: List<Conversation>): Map<Long, Long> {
        if (marks.isEmpty()) return marks
        val stale = found.filter { c -> marks[c.id]?.let { c.at > it } == true }
        if (stale.isEmpty()) return marks
        launch { for (c in stale) store.markArchived(c.id, null) }
        return marks - stale.map { it.id }.toSet()
    }

    /**
     * Reads the messages before the first of [messages], which the list asks for as it nears
     * its top. The list keeps its place, by the message that is there.
     */
    fun loadOlder() {
        if (fromTheStart || messages.isEmpty()) return
        readOlder = true
        read()
    }

    private fun readMessages() {
        readAgain = true
        read()
    }

    private fun read() {
        if (reading) return
        reading = true
        launch {
            try {
                while (readAgain || readOlder) {
                    val anew = readAgain
                    readAgain = false
                    readOlder = false
                    if (anew) readWanted(messagesOf) else readPageBefore(messagesOf)
                }
            } finally {
                reading = false
            }
        }
    }

    // The latest messages of conversation [id], and those before them back to [wantedSince]:
    // each of them may have changed.
    private suspend fun readWanted(id: Long) {
        var found = store.messages(id)
        // Fewer than a full page are all there are. A draft or a report may be missing in one.
        var all = found.size < MESSAGES_PAGE / 2
        while (!all && found.first().at > wantedSince) {
            val older = olderThan(id, found)
            if (messagesOf != id) return
            if (older.isEmpty()) all = true else found = older + found
        }
        if (messagesOf != id) return
        // What was found to be the first message still is.
        fromTheStart = all || fromTheStart && found.first().id == messages.firstOrNull()?.id
        messages = found
    }

    private suspend fun readPageBefore(id: Long) {
        val shown = messages
        if (shown.isEmpty()) return
        val older = olderThan(id, shown)
        if (messagesOf != id) return
        if (older.isEmpty()) {
            fromTheStart = true
        } else {
            wantedSince = older.first().at
            // A message deleted meanwhile is gone from the list already.
            messages = older + messages
        }
    }

    private suspend fun olderThan(id: Long, messages: List<Message>): List<Message> {
        val known = messages.mapTo(HashSet(messages.size)) { it.id }
        return store.messagesBefore(id, messages.first().at).filter { it.id !in known }
    }

    private companion object {
        /** How long the list says that a message was not sent. */
        const val UNSENT_MILLIS = 10_000L

        /** How long a tap brings back a conversation that a swipe archived. */
        const val UNDO_MILLIS = 6_000L
        const val PICTURE_SIDE = 720
        const val PICTURES_KEPT = 40

        /** The attachments one MMS carries at most: networks take only a few hundred KB in all. */
        const val MAX_ATTACHMENTS = 10

        // The least room a picture is shrunk into, as the store does.
        private const val MIN_PICTURE_BYTES = 16 * 1024

        // A recording shorter than this is not worth starting.
        private const val MIN_RECORD_MILLIS = 5_000L

        // From this length on a recording is not thrown away without asking.
        private const val ASK_RECORD_MILLIS = 3_000L

        // A recording counts its time in steps of this length.
        const val RECORD_TICK_MILLIS = 250L

        /** The longest voice message, where the message has room for more. */
        const val MAX_RECORD_MILLIS = 3 * 60_000L

        /** How often the count of a backup or restore under way is shown anew. */
        const val BACKUP_PROGRESS_MILLIS = 250L
    }
}
