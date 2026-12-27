package dev.kpui.examples.apps.chat

import dev.kpui.Image
import dev.kpui.Kpui
import dev.kpui.PickedFile
import dev.kpui.decodeImage
import dev.kpui.examples.apps.Dates
import dev.kpui.examples.apps.SampleDates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Made-up chats whose other side answers: what the app shows without a server, in the tests and
 * in the screenshots. Nothing leaves the device.
 *
 * The other side takes its time: a message is read a second after it was sent, and answered
 * three seconds after. That is real time in the app; tests and screenshots run on a
 * [dev.kpui.VirtualClock], which moves only when they say so.
 *
 * It can't look into a video. [still] says what one shows, where a test or a screenshot wants its picture.
 */
class FakeChatBackend(signedIn: Boolean = true, locked: Boolean = false, private val still: ((PickedFile) -> Image?)? = null) : ChatBackend {
    private val held = MutableStateFlow(
        ChatState(
            signedIn = signedIn, locked = if (locked) Locked(byKey = true, byDevice = true) else null, me = SamplePeople.me, chats = sampleChats(), invites = listOf(Invite("nora", SamplePeople.nora)), people = SamplePeople.here, contacts = SamplePeople.contacts,
            checked = setOf(SamplePeople.maya.address, SamplePeople.priya.address),
            devices = listOf(ChatDevice("computer", "Computer", "Last used yesterday")),
            recoveryKey = listOf("EsTb", "7cQd", "4mWx", "Kp2R", "9vHn", "uT6y", "Jf3L", "aZ8s", "Dq5G", "wN1e", "Xr7B", "tM4k"),
            server = "chat.example",
            // Nothing answers there: example is a domain kept for samples.
            inviteLink = "https://chat.example/i/7f3k-2qpd",
            bringsChats = true,
            contacted = listOf(Contacted("chat.example", "Your chat server. Everything you do here goes through it.")),
        ),
    )
    override val state: StateFlow<ChatState> = held.asStateFlow()

    private var minutes = 0
    private var minuteTicker: Job? = null
    private var nextId = 1000
    private val replyIndex = HashMap<String, Int>()

    /** It is 9:41 on a Wednesday in every screenshot, and goes on a minute at a time once the first message is sent. */
    override val dates: Dates = object : Dates by SampleDates(SAMPLE_NOW) {
        override fun now(): Long = SAMPLE_NOW + minutes * 60_000L
    }

    /** While set, nothing gets through: a message that is sent fails. */
    var offline = false

    /** The chat whose people were told that the user is writing. */
    var userTypesIn: String? = null
        private set

    // Made with the first coroutine, as an entity's is: by then the window has set its clock.
    private var scope: CoroutineScope? = null

    private fun launch(block: suspend CoroutineScope.() -> Unit): Job =
        (scope ?: CoroutineScope(SupervisorJob() + Kpui.uiDispatcher).also { scope = it }).launch(block = block)

    override fun close() {
        scope?.cancel()
        scope = null
        minuteTicker = null
    }

    override suspend fun signIn() = held.update { it.copy(signedIn = true, keyToKeep = it.locked == null) }

    /** Every server is found, and lets everybody in. */
    override suspend fun findServer(name: String) = ChatServer(name, "https://$name", password = true, browser = true)

    override suspend fun signIn(server: ChatServer, username: String, password: String) = signInTo(server)

    override suspend fun signInWithBrowser(server: ChatServer) = signInTo(server)

    private suspend fun signInTo(server: ChatServer) {
        held.update { it.copy(server = server.name) }
        signIn()
    }

    override suspend fun signOut() = held.update { it.copy(signedIn = false) }

    // -----------------------------------------------------------------------------------------
    // Messages
    // -----------------------------------------------------------------------------------------

    override fun send(chatId: String, message: NewMessage) {
        val sent = Message(
            newId(), message.text, mine = true, at = dates.now(), state = MessageState.Sending, replyTo = message.replyTo,
            picture = message.picture, voice = message.voice, poll = message.poll, forwarded = message.forwarded, file = message.file?.about,
        )
        message.file?.let { files[sent.id] = it }
        deliver(chatId, sent)
    }

    // What is in the files that were sent, by their messages.
    private val files = HashMap<String, ReadyFile>()

    override suspend fun prepare(file: PickedFile, original: Boolean): ReadyFile {
        val type = file.type ?: ChatFile.typeOf(file.name)
        val bytes = file.read()
        val kind = if (original) ChatFile.Kind.Other else ChatFile.kindOf(type)
        val image = if (kind == ChatFile.Kind.Picture) withContext(Dispatchers.Default) { runCatching { decodeImage(bytes) }.getOrNull() } else null
        val shown = if (kind == ChatFile.Kind.Video) still?.invoke(file) else null
        if (shown != null) {
            val about = ChatFile(file.name, kind, type, bytes.size.toLong(), shown.width, shown.height, still = true, millis = SAMPLE_VIDEO)
            return ReadyFile(about, bytes, ReadyFile.Small("image/png", ByteArray(0), shown))
        }
        val about = ChatFile(file.name, kind, type, bytes.size.toLong(), image?.width ?: 0, image?.height ?: 0)
        return ReadyFile(about, bytes, image?.let { ReadyFile.Small(type!!, bytes, it) })
    }

    override suspend fun again(chatId: String, messageId: String): ReadyFile = files[messageId] ?: throw ChatProblem("This file is gone.")

    override suspend fun file(chatId: String, messageId: String): ByteArray = again(chatId, messageId).bytes

    override suspend fun picture(chatId: String, messageId: String, whole: Boolean, width: Int, height: Int): Image? = files[messageId]?.small?.image

    override fun retry(chatId: String, messageId: String) {
        val message = held.value.chats.firstOrNull { it.id == chatId }?.messages?.firstOrNull { it.id == messageId } ?: return
        if (message.state != MessageState.Failed) return
        update(chatId) { it.copy(messages = it.messages - message) }
        deliver(chatId, message.copy(state = MessageState.Sending, at = dates.now()))
    }

    private fun deliver(chatId: String, message: Message) {
        if (held.value.chats.none { it.id == chatId }) return
        update(chatId) { it.copy(messages = it.messages + message) }
        moveToTop(chatId)
        startClock()
        launch {
            // A file goes there piece by piece.
            for (part in 1..PARTS) {
                delay(300L / PARTS)
                if (!offline && message.file != null) updateMessage(chatId, message.id) { it.copy(progress = part.toFloat() / PARTS) }
            }
            // The user may have stopped it.
            if (held.value.chats.firstOrNull { it.id == chatId }?.messages?.any { it.id == message.id } != true) return@launch
            if (offline) {
                updateMessage(chatId, message.id) { it.copy(state = MessageState.Failed, progress = null) }
                return@launch
            }
            updateMessage(chatId, message.id) { it.copy(state = MessageState.Sent, progress = null) }
            delay(700)
            updateMessage(chatId, message.id) { it.copy(state = MessageState.Read) }
            delay(400)
            update(chatId) { it.copy(typing = true) }
            delay(1_600)
            reply(chatId)
        }
    }

    private fun reply(chatId: String) {
        val chat = held.value.chats.firstOrNull { it.id == chatId } ?: return
        val index = replyIndex[chatId] ?: 0
        replyIndex[chatId] = index + 1
        // In a group the answers come from its people in turn.
        val sender = if (chat.group) chat.people.getOrNull(index % maxOf(1, chat.people.size)) else null
        // Each chat begins elsewhere in the answers, so that two of them don't say the same.
        val text = replies[((chatId.toIntOrNull() ?: 0) + index) % replies.size]
        val reply = Message(newId(), text, mine = false, at = dates.now(), sender = sender)
        update(chatId) { it.copy(messages = it.messages + reply, typing = false, unread = it.unread + 1) }
        moveToTop(chatId)
    }

    override suspend fun edit(chatId: String, messageId: String, text: String) =
        updateMessage(chatId, messageId) { it.copy(text = text, edited = true) }

    override suspend fun delete(chatId: String, messageId: String) = update(chatId) { chat ->
        chat.copy(
            messages = chat.messages.mapNotNull { message ->
                when {
                    message.id != messageId || !message.mine -> message
                    message.state == MessageState.Failed || message.state == MessageState.Sending -> null
                    else -> message.copy(text = "", deleted = true, picture = null, file = null, voice = null, poll = null, reactions = emptyList(), replyTo = null)
                }
            },
        )
    }

    override suspend fun react(chatId: String, messageId: String, emoji: String) = updateMessage(chatId, messageId) { message ->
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

    override suspend fun vote(chatId: String, messageId: String, option: Int) =
        updateMessage(chatId, messageId) { it.copy(poll = it.poll?.voted(option)) }

    override suspend fun endPoll(chatId: String, messageId: String) {
        val chat = held.value.chats.firstOrNull { it.id == chatId } ?: return
        val poll = chat.messages.firstOrNull { it.id == messageId }?.poll ?: return
        updateMessage(chatId, messageId) { it.copy(poll = poll.copy(ended = true)) }
        if (chat.group) note(chatId, "You ended the poll “${poll.question}”") { it }
    }

    override fun markRead(chatId: String, tellOthers: Boolean) = update(chatId) { it.copy(unread = 0) }

    override fun setTyping(chatId: String, typing: Boolean) {
        userTypesIn = if (typing) chatId else null
    }

    // -----------------------------------------------------------------------------------------
    // Chats and people
    // -----------------------------------------------------------------------------------------

    override suspend fun setMuted(chatId: String, muted: Boolean) = update(chatId) { it.copy(muted = muted) }

    override suspend fun chatWith(person: Person): String =
        held.value.chats.firstOrNull { !it.group && it.people.firstOrNull() == person }?.id
            ?: add(Chat(newId(), person.name, person.hue, emptyList(), people = listOf(person)))

    // The colour is the group's own, from its name: the same group looks the same wherever it is made.
    override suspend fun newGroup(name: String, people: List<Person>, picture: PickedFile?): String {
        val face = picture?.let { keepFace(it) }
        return add(
            Chat(
                newId(), name, (name.fold(0) { sum, char -> (sum * 31 + char.code) and 0xFFFF } % 360).toFloat(), emptyList(), group = true, people = people,
                notes = listOf(Note(newId(), "You made this group", dates.now())), rights = ownRights(people), picture = face,
            ),
        )
    }

    // In the samples nobody has to be asked twice: whoever is added is there.
    override suspend fun addPeople(chatId: String, people: List<Person>) = note(chatId, people.joinToString(" and ") { it.firstName }.let { if (knocks(chatId, people)) "You let $it in" else "You added $it" }) {
        it.copy(people = it.people + people, knocking = it.knocking - people, rights = it.rights?.run { people.map { one -> one.address }.let { new -> copy(below = below + new, keepsOut = if (above) keepsOut + new else keepsOut) } })
    }

    override suspend fun removePerson(chatId: String, person: Person) = note(chatId, if (knocks(chatId, listOf(person))) "You did not let ${person.firstName} in" else "You removed ${person.firstName}") {
        it.copy(people = it.people - person, knocking = it.knocking - person)
    }

    private fun knocks(chatId: String, people: List<Person>) = held.value.chats.firstOrNull { it.id == chatId }?.knocking.orEmpty().containsAll(people)

    override suspend fun renameGroup(chatId: String, name: String) = note(chatId, "You called the group “$name”") { it.copy(name = name) }

    override suspend fun setAdmin(chatId: String, person: Person, admin: Boolean) =
        note(chatId, if (admin) "You made ${person.firstName} an admin" else "${person.firstName} is no longer an admin") {
            it.copy(rights = it.rights?.run { copy(admins = if (admin) admins + person.address else admins - person.address, moderators = moderators - person.address) })
        }

    override suspend fun setModerator(chatId: String, person: Person, moderator: Boolean) =
        note(chatId, if (moderator) "You made ${person.firstName} a moderator" else "${person.firstName} is no longer a moderator") {
            it.copy(rights = it.rights?.run { copy(admins = admins - person.address, moderators = if (moderator) moderators + person.address else moderators - person.address) })
        }

    override suspend fun keepOut(chatId: String, person: Person) = note(chatId, "You removed ${person.firstName} for good") {
        it.copy(
            people = it.people - person, asked = it.asked - person, keptOut = it.keptOut + person,
            rights = it.rights?.run { copy(admins = admins - person.address, moderators = moderators - person.address) },
        )
    }

    override suspend fun setOpen(chatId: String, open: Boolean, asksFirst: Boolean) {
        note(chatId, if (!open) "You turned off joining by link" else if (asksFirst) "You turned on asking to join by link" else "You turned on joining by link") {
            it.copy(link = if (open) GROUP_LINK + chatId else null, asksFirst = open && asksFirst)
        }
        if (!open || !asksFirst) return
        // Somebody has the link already.
        val nora = SamplePeople.nora
        launch {
            delay(ANSWER_MILLIS)
            val chat = held.value.chats.firstOrNull { it.id == chatId }?.takeIf { it.asksFirst && nora !in it.people + it.knocking + it.keptOut } ?: return@launch
            note(chat.id, "${nora.firstName} asked to be let in") { it.copy(knocking = it.knocking + nora, rights = it.rights?.run { copy(below = below + nora.address) }) }
        }
    }

    override fun isGroupLink(text: String): Boolean = text.startsWith(GROUP_LINK) && text.length > GROUP_LINK.length

    // In the samples every link leads somewhere: to the group it is of, or to one that is new here.
    override suspend fun join(link: String): String? {
        if (!isGroupLink(link)) return super.join(link)
        held.value.chats.firstOrNull { it.link == link }?.let { return it.id }
        if (!link.startsWith(ASK_LINK)) return joined(link, "Book Club", 265f)
        val request = JoinRequest(link, 95f, "Choir")
        if (request in held.value.requests) return null
        held.update { it.copy(requests = it.requests + request) }
        launch {
            delay(2 * ANSWER_MILLIS)
            if (request !in held.value.requests) return@launch
            held.update { it.copy(requests = it.requests - request) }
            joined(link, "Choir", request.hue)
        }
        return null
    }

    override suspend fun takeBack(request: JoinRequest) = held.update { it.copy(requests = it.requests - request) }

    private fun joined(link: String, name: String, hue: Float): String {
        val people = listOf(SamplePeople.nora, SamplePeople.leo)
        return add(Chat(newId(), name, hue, emptyList(), group = true, people = people, notes = listOf(Note(newId(), "You joined", dates.now())), rights = GroupRights(add = true, admins = setOf(SamplePeople.nora.address)), link = link, asksFirst = link.startsWith(ASK_LINK)))
    }

    override suspend fun letIn(chatId: String, person: Person) = note(chatId, "You allowed ${person.firstName} back") { it.copy(keptOut = it.keptOut - person) }

    override suspend fun setGroupPicture(chatId: String, file: PickedFile?) {
        val picture = file?.let { keepFace(it) }
        note(chatId, if (file == null) "You took the group's picture away" else "You changed the group's picture") { it.copy(picture = picture) }
    }

    override suspend fun setPicture(file: PickedFile?) {
        val picture = file?.let { keepFace(it) }
        held.update { it.copy(me = it.me.copy(picture = picture)) }
    }

    private val faces = HashMap<String, Image>()

    private suspend fun keepFace(file: PickedFile): String {
        val bytes = file.read()
        val image = withContext(Dispatchers.Default) { runCatching { decodeImage(bytes) }.getOrNull() } ?: throw ChatProblem("${file.name} can't be shown here.")
        return newId().also { faces[it] = image }
    }

    override suspend fun face(picture: String, side: Int): Image? = faces[picture]

    private inline fun note(chatId: String, text: String, crossinline change: (Chat) -> Chat) {
        val note = Note(newId(), text, dates.now(), after = held.value.chats.firstOrNull { it.id == chatId }?.last?.id)
        update(chatId) { chat -> change(chat).let { it.copy(notes = it.notes + note) } }
    }

    override suspend fun leave(chatId: String) = held.update { state -> state.copy(chats = state.chats.filter { it.id != chatId }) }

    override suspend fun accept(invite: Invite): String {
        val person = invite.from
        held.update { it.copy(invites = it.invites - invite) }
        val hello = Message(newId(), "Hi, it's ${person.firstName} from the climbing gym. Same time next week?", mine = false, at = dates.now())
        return add(Chat(newId(), person.name, person.hue, listOf(hello), unread = 1, people = listOf(person)))
    }

    override suspend fun decline(invite: Invite) = held.update { it.copy(invites = it.invites - invite) }

    override suspend fun invite(person: Person) = Unit

    override suspend fun keyKept() = held.update { it.copy(keyToKeep = false) }

    override suspend fun unlock(recoveryKey: String) {
        if (recoveryKey.filterNot { it.isWhitespace() } != held.value.recoveryKey.joinToString("")) throw ChatProblem("This is not your recovery key. Look for a letter that is not right.")
        held.update { it.copy(locked = null) }
    }

    override suspend fun newKey(password: String?) {
        if (password == null) throw NeedsPassword()
        held.update { it.copy(locked = null, keyToKeep = true) }
    }

    /** Somebody else begins it: [person], or another device of the user's. */
    fun askToCompare(person: Person?) = held.update { it.copy(comparing = Comparing(person, Comparing.Step.Asked)) }

    // The other side is always there, and sees the same.
    override suspend fun compare(person: Person?) = held.update { it.copy(comparing = Comparing(person, Comparing.Step.Compare(COMPARED))) }

    override suspend fun acceptComparing() = compare(held.value.comparing?.with)

    override suspend fun emojiMatch(): Boolean {
        val with = held.value.comparing?.with
        held.update { if (with == null) it.copy(comparing = null, locked = null) else it.copy(comparing = null, checked = it.checked + with.address) }
        return true
    }

    override suspend fun emojiDiffer() =
        held.update { it.copy(comparing = it.comparing?.copy(step = Comparing.Step.Failed(NOT_THE_SAME))) }

    override suspend fun stopComparing() = held.update { it.copy(comparing = null) }

    override suspend fun rename(name: String) = held.update { it.copy(me = it.me.copy(name = name)) }

    override suspend fun signOutDevice(device: ChatDevice, password: String?) = held.update { it.copy(devices = it.devices - device) }

    /** Any password is right. */
    override suspend fun deleteAccount(password: String?) {
        if (password == null) throw NeedsPassword()
        held.update { it.copy(signedIn = false, signedOutBecause = "Your account on ${it.server} is deleted.") }
    }

    override suspend fun aboutServer() = AboutServer(listOf("hello@chat.example"), "https://chat.example/help")

    // -----------------------------------------------------------------------------------------

    private fun newId(): String = "${nextId++}"

    private fun add(chat: Chat): String {
        held.update { it.copy(chats = listOf(chat) + it.chats) }
        return chat.id
    }

    private inline fun update(id: String, crossinline change: (Chat) -> Chat) =
        held.update { state -> state.copy(chats = state.chats.map { if (it.id == id) change(it) else it }) }

    private inline fun updateMessage(chatId: String, messageId: String, crossinline change: (Message) -> Message) = update(chatId) { chat ->
        chat.copy(messages = chat.messages.map { if (it.id == messageId) change(it) else it })
    }

    private fun moveToTop(id: String) = held.update { state ->
        val (moved, others) = state.chats.partition { it.id == id }
        state.copy(chats = moved + others)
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

    private companion object {
        const val PARTS = 5

        /** How long somebody takes to ask to be let into a group, and half as long as one takes to let the user in. */
        const val ANSWER_MILLIS = 2_500L

        /** How long a video with a picture says it plays. */
        const val SAMPLE_VIDEO = 12_000L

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

/** The people of the samples: those who are here already, and contacts who are not. */
internal object SamplePeople {
    val me = Person("Alex Berger", 150f, "@alex")
    val aiko = Person("Aiko Tanaka", 300f, "@aiko")
    val jonas = Person("Jonas Weber", 120f, "@jonas")
    val leo = Person("Leo Martins", 60f, "@leo")
    val maya = Person("Maya Lindqvist", 200f, "@maya")
    val mum = Person("Mum", 270f, "@ingrid")
    val nora = Person("Nora Haddad", 20f, "@nora")
    val priya = Person("Priya Shah", 330f, "@priya")
    val tom = Person("Tom Keller", 10f, "@tom")

    val here = listOf(aiko, jonas, leo, maya, mum, priya, tom)
    val contacts = listOf(
        Person("Emil Novak", 15f, "Mobile"),
        Person("Hannah Berg", 175f, "Mobile"),
        Person("Sam Okafor", 240f, "E-mail"),
    )
}

/** How the link of a sample group starts. */
internal const val GROUP_LINK = "https://chat.example/g/"

/** How the link of one starts where somebody has to let the user in first. */
internal const val ASK_LINK = "${GROUP_LINK}ask-"

/** What the user may do in a group they made. */
private fun ownRights(people: List<Person>) =
    people.mapTo(HashSet()) { it.address }.let { GroupRights(change = true, add = true, appoint = true, above = true, opens = true, admins = setOf(SamplePeople.me.address), below = it, keepsOut = it) }

/** The chats a new installation shows, with one message of every kind the app knows. */
internal fun sampleChats(): List<Chat> {
    var id = 1
    // [time] on a day so many [days] before the samples' today.
    fun msg(
        text: String, mine: Boolean, time: String, days: Int = 0, sender: Person? = null, replyTo: String? = null,
        reactions: List<Reaction> = emptyList(), picture: SamplePicture? = null, voice: Int? = null, poll: Poll? = null,
    ) = Message(
        "${id++}", text, mine, sampleTime(time, days), MessageState.Read, sender = sender, replyTo = replyTo, reactions = reactions,
        picture = picture, voice = voice?.let { Voice(it * 1_000L) }, poll = poll,
    )

    return with(SamplePeople) {
        listOf(
            Chat(
                "1", maya.name, maya.hue,
                listOf(
                    msg("Are we still on for Saturday?", false, "18:02", 1),
                    msg("Yes! Hiking at ten, I'll bring snacks.", true, "18:05", 1),
                    msg("Great. Weather looks perfect", false, "18:06", 1),
                    msg("Good morning ☀️", false, "8:57"),
                    msg("Did you see the trail is closed after the bridge?", false, "8:58"),
                    msg("Oh no. We could take the lake loop instead, it's about the same length.", true, "9:12", replyTo = "5"),
                    msg("From last year", false, "9:20", picture = SamplePicture.Lake, reactions = listOf(Reaction("❤️", 1, mine = true))),
                    msg("", true, "9:26", voice = 18),
                    msg("Lake loop it is. Meet at the parking lot?", false, "9:30"),
                ),
                people = listOf(maya),
            ),
            Chat(
                "2", "Weekend Crew", 30f,
                listOf(
                    msg("Last weekend in three pictures", false, "19:40", 3, sender = priya, picture = SamplePicture.Dunes),
                    msg("", false, "19:41", 3, sender = priya, picture = SamplePicture.Sea),
                    msg("", false, "19:41", 3, sender = priya, picture = SamplePicture.Dusk),
                    msg("Who has the projector?", false, "8:10", sender = priya),
                    msg("Not me, I gave it back in autumn.", true, "8:21"),
                    msg(
                        "", false, "8:30", sender = tom,
                        poll = Poll("Which evening?", listOf(PollOption("Friday", 3, mine = true), PollOption("Saturday", 1))),
                    ),
                    msg("Friday is good. I'll bring something to eat.", false, "8:39", sender = maya),
                    msg("Found it", false, "8:43", sender = tom),
                    msg("I have the projector", false, "8:44", sender = tom),
                    msg("Perfect, then Friday at mine", false, "8:44", sender = priya),
                ),
                unread = 3, group = true, people = listOf(maya, priya, tom), rights = ownRights(listOf(maya, priya, tom)).run { copy(admins = admins + maya.address) },
            ),
            Chat(
                "3", jonas.name, jonas.hue,
                listOf(
                    msg("Thanks for the review yesterday", false, "16:20", 1),
                    msg("Anytime! The layout code looks much cleaner now.", true, "16:31", 1),
                ),
                people = listOf(jonas),
            ),
            Chat(
                "4", priya.name, priya.hue,
                listOf(msg("The photos from the concert are up 🎶", false, "22:15", 2)),
                unread = 1, people = listOf(priya),
            ),
            Chat(
                "5", mum.name, mum.hue,
                listOf(
                    msg("Call me when you have a minute", false, "17:02", 3),
                    msg("Will do ❤️", true, "17:10", 3),
                    msg("", false, "17:12", 3, voice = 42),
                ),
                people = listOf(mum),
            ),
            Chat(
                "6", "Book Club", 160f,
                listOf(msg("Next pick: something short please 😅", false, "11:05", 4, sender = aiko)),
                unread = 12, muted = true, group = true, people = listOf(aiko, jonas), rights = GroupRights(add = true, admins = setOf(aiko.address)),
            ),
            Chat(
                "7", leo.name, leo.hue,
                listOf(msg("Do you still have my charger?", false, "19:48", 5)),
                people = listOf(leo),
            ),
            Chat(
                "8", aiko.name, aiko.hue,
                listOf(msg("ありがとう! See you in Kyoto", false, "12:26", 6)),
                people = listOf(aiko),
            ),
        )
    }
}

/** Wednesday, 23 December 2026, 9:41: the moment every screenshot shows. */
private const val SAMPLE_NOW = SampleDates.DEC_6_2026_NOON - SampleDates.DAY / 2 + 17 * SampleDates.DAY + (9 * 60 + 41) * 60_000L

/** The moment [time] ("8:57") on the day [days] before [SAMPLE_NOW]. */
private fun sampleTime(time: String, days: Int): Long {
    val (hours, minutes) = time.split(':').map { it.toInt() }
    return SAMPLE_NOW - SAMPLE_NOW % SampleDates.DAY - days * SampleDates.DAY + (hours * 60 + minutes) * 60_000L
}
