package dev.kpui.examples.messenger

import de.connect2x.trixnity.client.MatrixClient
import de.connect2x.trixnity.client.flatten
import de.connect2x.trixnity.client.flattenNotNull
import de.connect2x.trixnity.client.media
import de.connect2x.trixnity.client.room
import de.connect2x.trixnity.client.room.getAccountData
import de.connect2x.trixnity.client.room.getState
import de.connect2x.trixnity.client.room.message.MessageBuilder
import de.connect2x.trixnity.client.room.message.react
import de.connect2x.trixnity.client.room.message.replace
import de.connect2x.trixnity.client.room.message.reply
import de.connect2x.trixnity.client.room.message.text
import de.connect2x.trixnity.client.store.AccountStore
import de.connect2x.trixnity.client.store.Room
import de.connect2x.trixnity.client.store.RoomOutboxMessage
import de.connect2x.trixnity.client.store.TimelineEvent
import de.connect2x.trixnity.client.store.eventId
import de.connect2x.trixnity.client.store.hasBeenReplaced
import de.connect2x.trixnity.client.store.isEncrypted
import de.connect2x.trixnity.client.store.isFirst
import de.connect2x.trixnity.client.store.sender
import de.connect2x.trixnity.client.store.type
import de.connect2x.trixnity.client.user
import de.connect2x.trixnity.client.user.PowerLevel
import de.connect2x.trixnity.client.user.getAccountData
import de.connect2x.trixnity.clientserverapi.client.getStateEventContent
import de.connect2x.trixnity.clientserverapi.client.SyncState
import de.connect2x.trixnity.clientserverapi.model.push.SetPushRule
import de.connect2x.trixnity.clientserverapi.model.room.CreateRoom
import de.connect2x.trixnity.core.MatrixServerException
import de.connect2x.trixnity.core.model.EventId
import de.connect2x.trixnity.core.model.ProfileField
import de.connect2x.trixnity.core.model.RoomAliasId
import de.connect2x.trixnity.core.model.RoomId
import de.connect2x.trixnity.core.model.UserId
import de.connect2x.trixnity.core.model.events.ClientEvent
import de.connect2x.trixnity.core.model.events.InitialStateEvent
import de.connect2x.trixnity.core.model.events.StateEventContent
import de.connect2x.trixnity.core.model.events.m.DirectEventContent
import de.connect2x.trixnity.core.model.events.m.PushRulesEventContent
import de.connect2x.trixnity.core.model.events.m.ReceiptType
import de.connect2x.trixnity.core.model.events.m.room.AvatarEventContent
import de.connect2x.trixnity.core.model.events.m.room.CreateEventContent
import de.connect2x.trixnity.core.model.events.m.room.EncryptionEventContent
import de.connect2x.trixnity.core.model.events.m.room.HistoryVisibilityEventContent
import de.connect2x.trixnity.core.model.events.m.room.MemberEventContent
import de.connect2x.trixnity.core.model.events.m.room.Membership
import de.connect2x.trixnity.core.model.events.m.room.JoinRulesEventContent
import de.connect2x.trixnity.core.model.events.m.room.NameEventContent
import de.connect2x.trixnity.core.model.events.m.room.PowerLevelsEventContent
import de.connect2x.trixnity.core.model.events.m.room.get
import de.connect2x.trixnity.core.model.events.m.room.RoomMessageEventContent
import de.connect2x.trixnity.core.model.push.PushCondition
import de.connect2x.trixnity.core.model.push.PushRuleKind
import dev.kpui.Image
import dev.kpui.PickedFile
import dev.kpui.examples.apps.chat.Chat
import dev.kpui.examples.apps.chat.ChatProblem
import dev.kpui.examples.apps.chat.ChatState
import dev.kpui.examples.apps.chat.GroupRights
import dev.kpui.examples.apps.chat.Invite
import dev.kpui.examples.apps.chat.JoinRequest
import dev.kpui.examples.apps.chat.MessageState
import dev.kpui.examples.apps.chat.NewMessage
import dev.kpui.examples.apps.chat.Person
import dev.kpui.examples.apps.chat.Poll
import dev.kpui.examples.apps.chat.ReadyFile
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.reflect.KClass
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The colour of somebody's picture. It comes from what never changes about them, so it is the same on every device. */
internal fun hueOf(id: String): Float = id.hashCode().mod(360).toFloat()

/** The address of a picture that somebody chose, if it is one of a chat server's. No other place is ever asked for one. */
internal fun faceOf(address: String?): String? = address?.takeIf { it.startsWith("mxc://") }

/**
 * The chats of the user [client] is signed in for. [run] keeps the chats of a [ChatState] as the
 * server has them; the other functions are what the user does, as in
 * [dev.kpui.examples.apps.chat.ChatBackend], and throw whatever the server or the network say.
 */
internal class MatrixRooms(private val client: MatrixClient, private val scope: CoroutineScope) {
    private val me = client.userId
    private val rooms = MutableStateFlow(emptyMap<RoomId, Row>())
    private val kept = MutableStateFlow(emptyMap<RoomId, Kept>())

    /** The rooms as [run] has told of them. */
    private val toldRooms = MutableStateFlow(emptyMap<RoomId, Row>())

    /** The chats, and the invites and requests, that [run] has told of. */
    private val shown = MutableStateFlow(emptySet<String>() to emptySet<String>())

    /** How far the user has read here, before the server says so too. */
    private val readHere = MutableStateFlow(emptyMap<RoomId, EventId>())

    /** Everybody the user has a chat with. */
    val members: Flow<Set<UserId>> = rooms.map { all -> all.values.flatMapTo(LinkedHashSet()) { row -> (row as? Row.Open)?.chat?.people.orEmpty().map { UserId(it.address) } } as Set<UserId> }.distinctUntilChanged()

    /** Where somebody asks the user to compare emoji with them. */
    val questions = MutableSharedFlow<Pair<RoomId, EventId>>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Who [user] is in the chats. */
    fun somebody(user: UserId): Person =
        rooms.value.values.firstNotNullOfOrNull { row -> (row as? Row.Open)?.chat?.people?.firstOrNull { it.address == user.full } } ?: Person(user.localpart, hueOf(user.full), user.full)

    /** What a room is to the user: a chat, somebody asking them into one, one they asked to be let into, or nothing they see. */
    private sealed interface Row {
        class Open(val chat: Chat, val last: EventId?, val at: Long) : Row
        class Asked(val invite: Invite) : Row
        class Waiting(val request: JoinRequest) : Row
        data object Hidden : Row
    }

    // -----------------------------------------------------------------------------------------
    // From the server to the screen
    // -----------------------------------------------------------------------------------------

    /** Follows the server until it is cancelled, and tells [change] what became of the chats. */
    suspend fun run(change: ((ChatState) -> ChatState) -> Unit): Unit = coroutineScope {
        val muted = MutableStateFlow(emptySet<RoomId>())
        launch { client.user.getAccountData<PushRulesEventContent>().collect { rules -> muted.value = rules.mutedRooms() } }
        launch {
            client.room.getAll().collect { now ->
                for ((id, one) in kept.value - now.keys) {
                    one.job?.cancel()
                    kept.update { it - id }
                    rooms.update { it - id }
                }
                for (id in now.keys - kept.value.keys) {
                    val new = Kept(id)
                    kept.update { it + (id to new) }
                    new.job = launch { new.follow(muted) }
                }
            }
        }
        val offline = MutableStateFlow(false)
        launch {
            client.syncState.collect { state ->
                if (state == SyncState.ERROR || state == SyncState.TIMEOUT) offline.value = true else if (state == SyncState.RUNNING) offline.value = false
            }
        }
        var known = false
        combine(rooms, announced, readHere, offline, ::Seen).conflate().collect { now ->
            known = known || now.announced != null && now.rooms.keys.containsAll(now.announced)
            val (chats, invites, people) = overview(now.rooms, now.read)
            // Chats that are on their way from the store don't wait for the server.
            val waits = now.offline && (known || now.announced == null)
            val requests = now.rooms.values.filterIsInstance<Row.Waiting>().map { it.request }
            change { it.copy(chats = chats, invites = invites, requests = requests, people = people, chatsKnown = known, offline = waits) }
            toldRooms.value = now.rooms
            shown.value = chats.mapTo(HashSet()) { it.id } to (invites.map { it.id } + requests.map { it.id }).toHashSet()
        }
    }

    /** Waits until [run] has told of everything the last answer of the server brought. */
    suspend fun settled() {
        for ((id, room) in client.room.getAll().first()) {
            val now = room.first() ?: continue
            if (now.membership != Membership.JOIN && now.membership != Membership.INVITE) continue
            toldRooms.first { all ->
                when (val row = all[id]) {
                    is Row.Open -> row.last == now.lastEventId
                    null -> false
                    else -> true
                }
            }
        }
    }

    private class Seen(val rooms: Map<RoomId, Row>, val announced: Set<RoomId>?, val read: Map<RoomId, EventId>, val offline: Boolean)

    private fun overview(rooms: Map<RoomId, Row>, read: Map<RoomId, EventId>): Triple<List<Chat>, List<Invite>, List<Person>> {
        val open = rooms.entries.filter { it.value is Row.Open }.map { it.key to it.value as Row.Open }.sortedByDescending { it.second.at }
        val chats = open.map { (id, row) -> if (row.chat.unread > 0 && read[id] == row.last) row.chat.copy(unread = 0) else row.chat }
        val people = chats.flatMap { it.people }.distinctBy { it.address }.sortedBy { it.name.lowercase() }
        return Triple(chats, rooms.values.filterIsInstance<Row.Asked>().map { it.invite }, people)
    }

    private fun PushRulesEventContent?.mutedRooms(): Set<RoomId> = this?.global?.override.orEmpty()
        .filter { rule -> rule.enabled && rule.actions.isEmpty() }
        .mapNotNullTo(HashSet()) { rule -> (rule.conditions?.singleOrNull() as? PushCondition.EventMatch)?.takeIf { it.key == "room_id" }?.let { RoomId(it.pattern) } }

    /** One room, and as much of its end as was looked at. */
    private inner class Kept(val id: RoomId) {
        var job: Job? = null
        private val log = ChatLog()
        private val lock = Mutex()

        // Goes up when the log changed without the room saying so.
        private val changes = MutableStateFlow(0)
        private var members: Map<UserId, Person> = emptyMap()
        private var joined: List<Person> = emptyList()
        private var invited: List<Person> = emptyList()
        private var keptOut: List<Person> = emptyList()
        private var knocking: List<Person> = emptyList()
        private var door = Door.Closed
        private var rights: GroupRights? = null
        private var membersOf: Any? = null
        private var asked = false

        /** Whether the user asked to be let in: whoever says yes to that needs no yes of theirs. */
        private var knocked = false

        /** Whether the server has more than the log. */
        private val hasOlder: Boolean get() = !log.fromTheStart

        suspend fun follow(muted: StateFlow<Set<RoomId>>) {
            val seen = client.user.getAllReceipts(id).flattenNotNull().map { all ->
                all.mapValues { (_, one) -> one.receipts.filterKeys { it == ReceiptType.Read || it == ReceiptType.PrivateRead }.values.mapTo(HashSet()) { it.eventId } as Set<EventId> }
            }
            val outbox: Flow<List<RoomOutboxMessage<*>>> = client.room.getOutbox(id).flatten(Duration.ZERO)
            val typing = client.room.usersTyping.map { all -> all[id]?.users.orEmpty().any { it != me } }.distinctUntilChanged()
            val quiet = muted.map { id in it }.distinctUntilChanged()
            // A step of an upload is a change like others: what it is at stands in the message itself.
            val uploads = outbox.flatMapLatest { all -> if (all.isEmpty()) flowOf(Unit) else all.map { one -> one.mediaUploadProgress.map { one.uploaded() }.distinctUntilChanged() }.merge() }
            val signs = combine(typing, quiet, changes, uploads) { writes, isQuiet, _, _ -> writes to isQuiet }
            combine(client.room.getById(id), seen, outbox, signs) { room, who, waiting, (writes, isQuiet) ->
                Now(room, who, waiting, writes, isQuiet)
            }.conflate().collect { now ->
                val row = try {
                    // Its name comes a moment before it does.
                    row(now, now.room ?: return@collect)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Anybody can put anything into a room. One that can't be read stays as it
                    // was, and must not take the others with it.
                    rooms.value[id] ?: Row.Hidden
                }
                rooms.update { it + (id to row) }
            }
        }

        private inner class Now(val room: Room?, val seen: Map<UserId, Set<EventId>>, val outbox: List<RoomOutboxMessage<*>>, val typing: Boolean, val muted: Boolean)

        private suspend fun row(now: Now, room: Room): Row {
            // A space is a folder of rooms, and one that was replaced goes on in another.
            if (room.hasBeenReplaced || room.type is CreateEventContent.RoomType.Space) return Row.Hidden
            return when (room.membership) {
                Membership.INVITE -> if (knocked) letIn(room) else Row.Asked(invite(room))
                Membership.KNOCK -> {
                    knocked = true
                    Row.Waiting(request(room))
                }
                else -> {
                    knocked = false
                    if (room.membership == Membership.JOIN) chat(room, now) else Row.Hidden
                }
            }
        }

        private fun request(room: Room) = JoinRequest(id.full, hueOf(id.full), room.name?.explicitName?.takeIf { it.isNotBlank() }, faceOf(room.avatarUrl))

        private var comingIn: Job? = null

        /** Somebody said yes to the user, who comes in. If that fails it is an invite like others, for the user to try again. */
        private suspend fun letIn(room: Room): Row {
            if (comingIn?.isActive != true) {
                val from = UserId(invite(room).from.address)
                comingIn = scope.launch {
                    if (client.api.room.joinRoom(id, via = setOfNotNull(from.domain.takeIf { it != me.domain })).isSuccess) return@launch
                    knocked = false
                    changes.update { it + 1 }
                }
            }
            return Row.Waiting(request(room))
        }

        private suspend fun invite(room: Room): Invite {
            val asked = client.room.getState<MemberEventContent>(id, me.full).first()
            val from = asked?.sender ?: room.name?.heroes?.firstOrNull() ?: me
            val about = client.room.getState<MemberEventContent>(id, from.full).first()?.content
            val group = if (asked?.content?.isDirect == true || room.isDirect) null else room.name?.explicitName ?: "A group"
            val person = Person(about?.displayName?.takeIf { it.isNotBlank() } ?: from.localpart, hueOf(from.full), from.full, faceOf(about?.avatarUrl))
            return Invite(id.full, person, group, if (group == null) person.picture else faceOf(room.avatarUrl))
        }

        private suspend fun chat(room: Room, now: Now): Row {
            val reading = lock.withLock {
                room.lastEventId?.let { catchUp(it) }
                val people = people(room)
                val readHere = readHere.value[id]
                val seen = if (readHere == null) now.seen else now.seen + (me to now.seen[me].orEmpty() + readHere)
                log.read(me, group = !room.isDirect, seen, now.outbox, moderators(log.enders)) { people[it] ?: stranger(it) }
            }
            val others = others(room)
            val name = if (room.isDirect) others.firstOrNull()?.name ?: "Empty chat" else groupName(room, others)
            val older = hasOlder
            // Else the list says that nothing was written yet where only people came and went lately.
            if (reading.messages.isEmpty() && older && log.last != null && !asked) {
                asked = true
                scope.launch { runCatching { loadOlder(members = false) }.onFailure { asked = false } }
            }
            return Row.Open(
                Chat(
                    id.full, name, hueOf(if (room.isDirect) others.firstOrNull()?.address ?: id.full else id.full), reading.messages,
                    unread = if (reading.unreadKnown) reading.unread else maxOf(reading.unread, unreadThere.value[id] ?: 0),
                    typing = now.typing, muted = now.muted, group = !room.isDirect, people = others, older = older,
                    private = room.encrypted,
                    picture = if (room.isDirect) others.firstOrNull()?.picture else faceOf(room.avatarUrl),
                    notes = reading.notes, asked = if (room.isDirect) emptyList() else invited, rights = if (room.isDirect) null else rights,
                    keptOut = if (room.isDirect) emptyList() else keptOut,
                    link = if (door != Door.Closed && !room.isDirect) GroupLink.to(id.full, me.domain) else null,
                    asksFirst = door == Door.OnRequest, knocking = if (room.isDirect) emptyList() else knocking,
                    closed = if (room.isDirect) others.firstOrNull()?.takeIf { isGone(UserId(it.address)) }?.let { "${it.firstName} is not in this chat any more" } else null,
                ),
                log.last, reading.at,
            )
        }

        /** Whether [user] said no, left, or deleted their account. */
        private suspend fun isGone(user: UserId): Boolean =
            client.user.getById(id, user).first()?.event?.content?.membership.let { it == Membership.LEAVE || it == Membership.BAN }

        /** Adds what came after the log's end, up to [last]. */
        private suspend fun catchUp(last: EventId) {
            if (last in log) return
            val new = ArrayDeque<TimelineEvent>()
            var id: EventId? = last
            var joins = false
            while (id != null) {
                if (id in log) {
                    joins = true
                    break
                }
                val event = event(id) ?: break
                new.addFirst(event)
                // What is before a gap comes when somebody looks for it.
                if (event.gap?.hasGapBefore == true || log.last == null && new.size >= PAGE) break
                id = event.previousEventId
            }
            if (new.isEmpty()) return
            if (!joins) {
                log.clear()
                membersOf = null
            }
            for (event in opened(new)) {
                log.addLast(event)
                notice(event)
                open(event)
                if (event.event.content.let { it is MemberEventContent || it is PowerLevelsEventContent || it is JoinRulesEventContent }) membersOf = null
            }
        }

        private suspend fun event(id: EventId): TimelineEvent? = client.room.getTimelineEvent(this.id, id) {
            // Only what is here: the network has its own turn.
            fetchTimeout = Duration.ZERO
            decryptionTimeout = Duration.ZERO
            allowReplaceContent = false
        }.first()

        /** What [events] say, as far as this device can open them; without that they would come into the chat one by one. */
        private suspend fun opened(events: List<TimelineEvent>): List<TimelineEvent> = coroutineScope {
            events.map { event ->
                if (!event.isEncrypted || event.content != null) return@map CompletableDeferred(event)
                async { withTimeoutOrNull(SOON) { opening(event).first { it.content != null } } ?: event }
            }.awaitAll()
        }

        private fun opening(event: TimelineEvent): Flow<TimelineEvent> = client.room.getTimelineEvent(id, event.eventId) {
            fetchTimeout = Duration.ZERO
            decryptionTimeout = Duration.INFINITE
            allowReplaceContent = false
        }.filterNotNull()

        /**
         * Waits for what [event] says, if it is encrypted and could not be opened yet. The key can come long after it, such as
         * when the user lets this device in.
         */
        private fun open(event: TimelineEvent) {
            if (!event.isEncrypted || event.content?.isSuccess == true) return
            scope.launch {
                opening(event).first { now ->
                    val content = now.content ?: return@first false
                    lock.withLock { log.update(now) }
                    changes.update { it + 1 }
                    if (content.isSuccess) notice(now)
                    content.isSuccess
                }
            }
        }

        // Whoever wants to compare emoji asks in the chat; old questions are over.
        private fun notice(event: TimelineEvent) {
            val content = event.content?.getOrNull()
            if (content is RoomMessageEventContent.VerificationRequest && content.to == me && event.sender != me) questions.tryEmit(id to event.eventId)
        }

        suspend fun loadOlder(members: Boolean = true) {
            // Who is in a group is asked only for the chats somebody looks at.
            if (members) client.user.loadMembers(id, wait = false)
            // The room came before its events, as after a start: they are on their way.
            val before = lock.withLock { log.first?.eventId } ?: throw NotReached()
            var found = 0
            for (round in 0 until ROUNDS) {
                val first = lock.withLock { log.first } ?: break
                // What was known of it is from the time it came; the store knows whether there is more now.
                var start = event(first.eventId) ?: break
                if (start.gap?.hasGapBefore == true && !start.isFirst) {
                    if (client.syncState.value == SyncState.ERROR) throw NotReached()
                    withTimeoutOrNull(ANSWER) { client.room.fillTimelineGaps(id, start.eventId, PAGE.toLong()) } ?: throw NotReached()
                    start = event(first.eventId) ?: break
                }
                val older = lock.withLock {
                    // The log began anew meanwhile, after a time without a network.
                    if (log.first?.eventId != start.eventId) return@withLock -1
                    log.update(start)
                    var id = start.previousEventId
                    val found = ArrayList<TimelineEvent>()
                    while (id != null && found.size < PAGE) {
                        val event = event(id) ?: break
                        found += event
                        if (event.gap?.hasGapBefore == true) break
                        id = event.previousEventId
                    }
                    for (event in opened(found)) {
                        log.addFirst(event)
                        open(event)
                    }
                    found.size
                }
                if (older < 0) break
                found += older
                if (found >= ENOUGH || !hasOlder) break
            }
            if (lock.withLock { log.first?.eventId } != before || !hasOlder) changes.update { it + 1 }
        }

        /**
         * The chat with everything the server has of it. It is read apart from [log], which holds
         * only as much as somebody looked at.
         */
        suspend fun whole(): Chat {
            val chat = (rooms.value[id] as? Row.Open)?.chat ?: throw NotReached()
            // Else some of those who wrote have no name but their address.
            withTimeoutOrNull(ANSWER) { client.user.loadMembers(id, wait = true) }
            val all = ChatLog()
            var next = client.room.getById(id).first()?.lastEventId
            while (next != null) {
                val page = ArrayList<TimelineEvent>()
                while (next != null && page.size < PAGE) {
                    val event = filled(next)
                    page += event
                    next = event.previousEventId
                }
                for (event in opened(page)) all.addFirst(event)
            }
            val names = all.senders.associateWith { person(it) }
            val reading = all.read(me, chat.group, emptyMap(), emptyList(), moderators(all.enders)) { names[it] ?: stranger(it) }
            return chat.copy(messages = reading.messages, notes = reading.notes, older = false)
        }

        /** The event [id], and the one before it is here too, if the server has any. */
        private suspend fun filled(id: EventId): TimelineEvent {
            val event = event(id) ?: throw NotReached()
            if (event.gap?.hasGapBefore != true || event.isFirst) return event
            if (client.syncState.value == SyncState.ERROR) throw NotReached()
            withTimeoutOrNull(PATIENT_ANSWER) { client.room.fillTimelineGaps(this@Kept.id, id, PAGE.toLong()) } ?: throw NotReached()
            return event(id)?.takeIf { it.previousEventId != null || it.gap?.hasGapBefore != true } ?: throw NotReached()
        }

        suspend fun reaction(message: EventId, emoji: String?) = lock.withLock { log.reaction(message, me, emoji) }

        // -------------------------------------------------------------------------------------

        private fun stranger(user: UserId) = Person(user.localpart, hueOf(user.full), user.full)

        private suspend fun person(user: UserId): Person {
            val known = client.user.getById(id, user).first()
            val said = known?.event?.content
            if (said != null && said.displayName.isNullOrBlank() && said.membership != Membership.JOIN && said.membership != Membership.INVITE && said.membership != Membership.KNOCK) {
                // Not every server still names whom somebody sent away: they are called what they were called before.
                members[user]?.let { return it }
                val before = (known.event as? ClientEvent.RoomEvent.StateEvent<*>)?.before as? MemberEventContent
                return if (before?.displayName.isNullOrBlank()) stranger(user) else Person(before.displayName.orEmpty(), hueOf(user.full), user.full, faceOf(before.avatarUrl))
            }
            return Person(known?.name?.takeIf { it.isNotBlank() } ?: user.localpart, hueOf(user.full), user.full, faceOf(known?.event?.content?.avatarUrl))
        }

        /** Everybody whose name is needed, those who left too: they are still in what they wrote. */
        private suspend fun people(room: Room): Map<UserId, Person> {
            // Reading a large group's members takes a while, and they seldom change.
            val of = room.membersLoaded to room.name
            if (membersOf != of) {
                val all = client.user.getAll(id).first()
                members = all.keys.associateWith { person(it) }
                val there = all.keys.filter { it != me }.groupBy { all.getValue(it).first()?.event?.content?.membership }
                fun of(membership: Membership) = there[membership].orEmpty().map { members.getValue(it) }.sortedBy { it.name.lowercase() }
                joined = of(Membership.JOIN)
                invited = of(Membership.INVITE)
                keptOut = of(Membership.BAN)
                knocking = of(Membership.KNOCK)
                door = Door.of(client.room.getState<JoinRulesEventContent>(id).first()?.content)
                rights = if (room.isDirect) null else rights(listOf(Membership.JOIN, Membership.INVITE, Membership.KNOCK).flatMap { there[it].orEmpty() }, there[Membership.BAN].orEmpty())
                membersOf = of
            }
            // The server names a member only with the first message of theirs that it sends.
            val unknown = log.senders - members.keys
            if (unknown.isNotEmpty()) members = members + unknown.associateWith { person(it) }
            return members
        }

        /** What the user may do with the [others] in the room, and with those who are [out] of it for good. */
        private suspend fun rights(others: List<UserId>, out: List<UserId>): GroupRights {
            val made = client.room.getState<CreateEventContent>(id).first() ?: return GroupRights()
            val levels = client.room.getState<PowerLevelsEventContent>(id).first()?.content
            val mine = client.user.getPowerLevel(me, made, levels)
            fun may(needed: Long?, usual: Long) = mine >= (needed ?: usual)
            fun mayChange(kind: KClass<out StateEventContent>) = may(levels?.events?.get(kind) ?: levels?.stateDefault, PowerLevelsEventContent.STATE_DEFAULT)
            val theirs = others.associateWith { client.user.getPowerLevel(it, made, levels) }
            val sends = may(levels?.kick, PowerLevelsEventContent.KICK_DEFAULT)
            val keeps = may(levels?.ban, PowerLevelsEventContent.BAN_DEFAULT)
            fun Map<UserId, PowerLevel>.under() = filterValues { it < mine }.keys.map { it.full }
            // Letting somebody in again takes both rights, so the server's rules have it.
            val back = if (keeps && sends) out.associateWith { client.user.getPowerLevel(it, made, levels) }.under() else emptyList()
            return GroupRights(
                change = mayChange(NameEventContent::class) && mayChange(AvatarEventContent::class),
                add = may(levels?.invite, PowerLevelsEventContent.INVITE_DEFAULT),
                appoint = mine >= ADMIN && mayChange(PowerLevelsEventContent::class),
                above = mine > PowerLevel.User(ADMIN),
                admins = (theirs + (me to mine)).filterValues { it >= ADMIN }.keys.mapTo(HashSet()) { it.full },
                below = if (sends) theirs.under().toHashSet() else emptySet(),
                opens = mayChange(JoinRulesEventContent::class),
                moderators = (theirs + (me to mine)).filterValues { it >= MODERATOR && it < ADMIN }.keys.mapTo(HashSet()) { it.full },
                keepsOut = if (keeps) (theirs.under() + back).toHashSet() else emptySet(),
            )
        }

        /** Those of [users] who may delete what others wrote. */
        private suspend fun moderators(users: Set<UserId>): Set<UserId> {
            if (users.isEmpty()) return users
            val made = client.room.getState<CreateEventContent>(id).first() ?: return emptySet()
            val levels = client.room.getState<PowerLevelsEventContent>(id).first()?.content
            val needed = levels?.redact ?: PowerLevelsEventContent.REDACT_DEFAULT
            return users.filterTo(HashSet()) { client.user.getPowerLevel(it, made, levels) >= needed }
        }

        private suspend fun others(room: Room): List<Person> {
            if (room.isDirect) {
                val other = room.name?.heroes?.firstOrNull { it != me }
                    ?: client.user.getAccountData<DirectEventContent>().first()?.mappings?.entries?.firstOrNull { it.value?.contains(id) == true }?.key
                return listOfNotNull(other).map { members[it] ?: person(it) }
            }
            return joined
        }

        private fun groupName(room: Room, others: List<Person>): String {
            val name = room.name
            return name?.explicitName?.takeIf { it.isNotBlank() }
                ?: name?.heroes.orEmpty().filter { it != me }.map { (members[it] ?: stranger(it)).firstName }.takeIf { it.isNotEmpty() }?.joinToString(", ")
                ?: others.joinToString(", ") { it.firstName }.ifEmpty { "Empty group" }
        }
    }

    // What the server counts, for the chats whose last read message is not here.
    private val unreadThere = MutableStateFlow(emptyMap<RoomId, Int>())

    // The rooms the server has told of, `null` before its first answer. The client's own signs of
    // that (`initialSyncDone`, `syncState`) can be a moment ahead of its rooms.
    private val announced = MutableStateFlow<Set<RoomId>?>(null)

    /**
     * Notes what the server says besides the chats themselves. Call it before the first sync. The
     * chats that were kept count as told of: they are shown at once, and brought up to date behind that.
     */
    suspend fun listen() {
        dropLost()
        if (client.di.get<AccountStore>().getAccount()?.syncBatchToken != null) announced.value = client.room.getAll().first().keys
        client.api.sync.subscribe { sync ->
            val said = sync.syncResponse.room
            announced.update { it.orEmpty() + said?.join?.keys.orEmpty() + said?.invite?.keys.orEmpty() + said?.knock?.keys.orEmpty() - said?.leave?.keys.orEmpty() }
            val counts = sync.syncResponse.room?.join.orEmpty().mapNotNull { (id, room) -> room.unreadNotifications?.notificationCount?.let { id to it.toInt() } }
            if (counts.isNotEmpty()) unreadThere.update { it + counts }
        }
    }

    // -----------------------------------------------------------------------------------------
    // What the user does
    // -----------------------------------------------------------------------------------------

    suspend fun loadOlder(chatId: String) = kept.value[RoomId(chatId)]?.loadOlder() ?: Unit

    suspend fun whole(chatId: String): Chat = (kept.value[RoomId(chatId)] ?: throw NotReached()).whole()

    fun send(chatId: String, message: NewMessage) {
        val file = message.file
        val poll = message.poll
        if (message.text.isBlank() && file == null && poll == null) return
        // One after the other, in the order they were written.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            sending.withLock {
                client.room.sendMessage(RoomId(chatId)) {
                    message.replyTo?.let { reply(EventId(it), null) }
                    if (poll != null) content(PollStart(poll)) else if (file == null) text(message.text) else with(files) { put(file, message.text, message.voice) }
                }
            }
        }
    }

    private val sending = Mutex()

    /** What the file of a message is, which may still wait to be sent. */
    private suspend fun fileOf(chatId: String, messageId: String): RoomMessageEventContent.FileBased {
        val id = RoomId(chatId)
        val content = if (messageId.startsWith("$")) client.room.getTimelineEvent(id, EventId(messageId)) { allowReplaceContent = false }.filterNotNull().first { it.content != null }.content?.getOrNull()
        else client.room.getOutbox(id, messageId).first()?.content
        return content as? RoomMessageEventContent.FileBased ?: throw ChatProblem("This file is gone.")
    }

    suspend fun again(chatId: String, messageId: String): ReadyFile = files.again(fileOf(chatId, messageId))

    suspend fun file(chatId: String, messageId: String): ByteArray = files.bytes(fileOf(chatId, messageId))

    suspend fun picture(chatId: String, messageId: String, whole: Boolean, width: Int, height: Int): Image? = files.picture(fileOf(chatId, messageId), whole, width, height)

    val files = MatrixFiles(client)

    // Trixnity tries for ever to send a file that is no longer here, and nothing gets past it. It
    // is gone where no store keeps the files, or after the disk was full.
    private suspend fun dropLost() {
        for (message in client.room.getOutbox().first().mapNotNull { it.first() }) {
            val content = message.content as? RoomMessageEventContent.FileBased ?: continue
            val url = content.file?.url ?: content.url ?: continue
            if (!client.media.isMediaCached(url)) client.room.cancelSendMessage(message.roomId, message.transactionId)
        }
    }

    fun retry(chatId: String, messageId: String) {
        scope.launch { client.room.retrySendMessage(RoomId(chatId), messageId) }
    }

    suspend fun edit(chatId: String, messageId: String, text: String) = deliver(RoomId(chatId)) {
        replace(EventId(messageId))
        text(text)
    }

    suspend fun delete(chatId: String, messageId: String) {
        val id = RoomId(chatId)
        if (messageId.startsWith("$")) return client.api.room.redactEvent(id, EventId(messageId)).map { }.getOrThrow()
        // One that waits or is on its way; that ends with it. It may just have arrived all the same.
        val waiting = client.room.getOutbox(id, messageId).first() ?: return
        val there = waiting.eventId
        if (there == null) client.room.cancelSendMessage(id, messageId) else client.api.room.redactEvent(id, there).getOrThrow()
    }

    // One after the other: what a tap means depends on what the one before it did.
    suspend fun react(chatId: String, messageId: String, emoji: String) = reacting.withLock {
        val id = RoomId(chatId)
        val message = EventId(messageId)
        val had = kept.value[id]?.reaction(message, null)
        val now = emoji.takeIf { it != had?.second }
        if (had != null) client.api.room.redactEvent(id, had.first).getOrThrow()
        if (now != null) deliver(id) { react(message, now) }
        // The server took it, but it is here only with the next news from there.
        withTimeoutOrNull(ANSWER) { rooms.first { kept.value[id]?.reaction(message, null)?.second == now } }
        Unit
    }

    private val reacting = Mutex()

    suspend fun vote(chatId: String, messageId: String, option: Int) = reacting.withLock {
        val picks = (poll(chatId, messageId) ?: return@withLock).voted(option).picks()
        deliver(RoomId(chatId)) { content(PollVote(EventId(messageId), picks)) }
        until(chatId) { chat -> chat.messages.none { it.id == messageId && it.poll?.picks() != picks } }
    }

    suspend fun endPoll(chatId: String, messageId: String) {
        val poll = poll(chatId, messageId)?.takeIf { !it.ended } ?: return
        deliver(RoomId(chatId)) { content(PollEnd(EventId(messageId), poll)) }
        until(chatId) { chat -> chat.messages.none { it.id == messageId && it.poll?.ended == false } }
    }

    private fun poll(chatId: String, messageId: String): Poll? = chat(chatId)?.messages?.firstOrNull { it.id == messageId }?.poll

    private fun Poll.picks(): List<String> = options.filter { it.mine }.map { it.id }

    /** Sends what [builder] makes, and returns when the server has it. */
    private suspend fun deliver(id: RoomId, builder: suspend MessageBuilder.() -> Unit) {
        val transaction = client.room.sendMessage(id, builder = builder)
        val out = withTimeoutOrNull(ANSWER) { Sent(client.room.getOutbox(id, transaction).first { it == null || it.sentAt != null || it.sendError != null }) }
        if (out != null && out.message?.sendError == null) return
        // Nobody sees that it waits, so it must not be sent some day after all.
        client.room.cancelSendMessage(id, transaction)
        throw if (out == null) NotReached() else ChatProblem("The server did not take it.")
    }

    private class Sent(val message: RoomOutboxMessage<*>?)

    /** What is in the chat is read, here at once; [tellOthers] says whether for the others too. */
    fun markRead(chatId: String, tellOthers: Boolean) {
        val id = RoomId(chatId)
        val row = rooms.value[id] as? Row.Open ?: return
        val last = row.last ?: return
        if (readHere.value[id] == last) return
        readHere.update { it + (id to last) }
        scope.launch {
            // The server has to know in any case, for the user's other devices.
            while (readHere.value[id] == last) {
                val told = client.api.room.setReadMarkers(id, fullyRead = last, read = last.takeIf { tellOthers }, privateRead = last.takeIf { !tellOthers })
                val problem = told.exceptionOrNull() ?: break
                if (problem is CancellationException) throw problem
                // It said no, and will again.
                if (problem is MatrixServerException) break
                delay(2.seconds)
                client.syncState.first { it == SyncState.RUNNING }
            }
        }
    }

    private var typing: Job? = null

    fun setTyping(chatId: String, writes: Boolean) {
        val before = typing
        typing = scope.launch {
            before?.cancelAndJoin()
            // The server forgets it by itself, so that nobody writes for ever.
            while (writes) {
                client.api.room.setTyping(RoomId(chatId), me, true, TYPING.inWholeMilliseconds)
                delay(TYPING / 2)
            }
            client.api.room.setTyping(RoomId(chatId), me, false)
        }
    }

    suspend fun setMuted(chatId: String, muted: Boolean) {
        val rule = SetPushRule.Request(actions = emptySet(), conditions = setOf(PushCondition.EventMatch("room_id", chatId)))
        if (muted) client.api.push.setPushRule("global", PushRuleKind.OVERRIDE, chatId, rule).getOrThrow()
        else client.api.push.deletePushRule("global", PushRuleKind.OVERRIDE, chatId).getOrThrow()
    }

    suspend fun findPeople(query: String): List<Person> {
        val name = query.removePrefix("@").trim()
        val exact = UserId(if (':' in name) "@$name" else "@${name.lowercase()}:${me.domain}")
        val found = client.api.user.searchUsers(query, limit = 20).getOrThrow().results.map { Triple(it.userId, it.displayName, it.avatarUrl) }
        // The directory may leave out who shares no chat with the user; an address finds them all the same.
        val named = if (exact.isReasonable && found.none { it.first == exact }) client.api.user.getProfile(exact).getOrNull()?.let { Triple(exact, it[ProfileField.DisplayName]?.value, it[ProfileField.AvatarUrl]?.value) } else null
        return (listOfNotNull(named) + found).filter { it.first != me }.map { (user, shown, picture) -> Person(shown?.takeIf { it.isNotBlank() } ?: user.localpart, hueOf(user.full), user.full, faceOf(picture)) }
    }

    suspend fun chatWith(person: Person): String {
        val there = rooms.value.entries.firstOrNull { (_, row) -> row is Row.Open && !row.chat.group && row.chat.closed == null && row.chat.people.singleOrNull()?.address == person.address }
        if (there != null) return there.key.full
        val user = UserId(person.address)
        val id = client.api.room.createRoom(invite = setOf(user), isDirect = true, preset = CreateRoom.Request.Preset.TRUSTED_PRIVATE, initialState = LOCKED).getOrThrow()
        // The client notes by itself whose chat this is, but not when the other one says yes before it has seen the invite.
        val direct = client.user.getAccountData<DirectEventContent>().first()?.mappings.orEmpty()
        client.api.user.setAccountData(DirectEventContent(direct + (user to direct[user].orEmpty() + id)), me)
        return arrived(id)
    }

    suspend fun newGroup(name: String, people: List<Person>, picture: PickedFile?): String {
        // Part of making it, so that nobody is asked into a group that has none yet, and none is left without one if this fails.
        val face = picture?.let { InitialStateEvent(AvatarEventContent(files.uploadFace(it)), stateKey = "") }
        val state = LOCKED + FROM_THEN_ON + listOfNotNull(face)
        return arrived(client.api.room.createRoom(name = name, invite = people.mapTo(LinkedHashSet()) { UserId(it.address) }, isDirect = false, preset = CreateRoom.Request.Preset.PRIVATE, initialState = state).getOrThrow())
    }

    suspend fun renameGroup(chatId: String, name: String) = change(chatId, NameEventContent(name)) { it.name == name }

    suspend fun setGroupPicture(chatId: String, file: PickedFile?) {
        val picture = file?.let { files.uploadFace(it) }
        change(chatId, AvatarEventContent(picture)) { it.picture == picture }
    }

    suspend fun addPeople(chatId: String, people: List<Person>) {
        for (person in people) client.api.room.inviteUser(RoomId(chatId), UserId(person.address)).getOrThrow()
        until(chatId) { chat -> people.all { one -> (chat.asked + chat.people).any { it.address == one.address } } }
    }

    suspend fun removePerson(chatId: String, person: Person) {
        client.api.room.kickUser(RoomId(chatId), UserId(person.address)).getOrThrow()
        until(chatId) { chat -> (chat.asked + chat.people + chat.knocking).none { it.address == person.address } }
    }

    suspend fun setAdmin(chatId: String, person: Person, admin: Boolean) {
        // From the server and not from here: whoever else was appointed meanwhile must not lose it again.
        val levels = client.api.room.getStateEventContent<PowerLevelsEventContent>(RoomId(chatId)).getOrThrow()
        val users = levels.users - UserId(person.address)
        val now = levels.copy(users = if (admin) users + (UserId(person.address) to ADMIN) else users)
        change(chatId, now) { chat -> (person.address in chat.rights?.admins.orEmpty()) == admin }
    }

    suspend fun setModerator(chatId: String, person: Person, moderator: Boolean) {
        val levels = client.api.room.getStateEventContent<PowerLevelsEventContent>(RoomId(chatId)).getOrThrow()
        val users = levels.users - UserId(person.address)
        val now = levels.copy(users = if (moderator) users + (UserId(person.address) to MODERATOR) else users)
        change(chatId, now) { chat -> (person.address in chat.rights?.moderators.orEmpty()) == moderator }
    }

    suspend fun keepOut(chatId: String, person: Person) {
        client.api.room.banUser(RoomId(chatId), UserId(person.address)).getOrThrow()
        until(chatId) { chat -> chat.keptOut.any { it.address == person.address } }
    }

    suspend fun letIn(chatId: String, person: Person) {
        client.api.room.unbanUser(RoomId(chatId), UserId(person.address)).getOrThrow()
        until(chatId) { chat -> chat.keptOut.none { it.address == person.address } }
    }

    suspend fun setOpen(chatId: String, open: Boolean, asksFirst: Boolean) {
        val rule = if (!open) JoinRulesEventContent.JoinRule.Invite else if (asksFirst) JoinRulesEventContent.JoinRule.Knock else JoinRulesEventContent.JoinRule.Public
        change(chatId, JoinRulesEventContent(rule)) { chat -> (chat.link != null) == open && chat.asksFirst == (open && asksFirst) }
    }

    suspend fun join(link: String): String? {
        val to = GroupLink.parse(link) ?: throw ChatProblem("There is no group behind this link.")
        val via = to.via.ifEmpty { null }
        val joined = if (to.named) client.api.room.joinRoom(RoomAliasId(to.room), via) else client.api.room.joinRoom(RoomId(to.room), via)
        joined.onSuccess { return arrived(it) }
        // The link does not say whether one has to ask first; the server does by saying no.
        val refused = (joined.exceptionOrNull() as? MatrixServerException)?.statusCode == HttpStatusCode.Forbidden
        if (refused && rooms.value[RoomId(to.room)] is Row.Waiting) return null
        val asked = if (!refused) joined else if (to.named) client.api.room.knockRoom(RoomAliasId(to.room), via) else client.api.room.knockRoom(RoomId(to.room), via)
        val id = asked.getOrElse { e ->
            throw when ((e as? MatrixServerException)?.statusCode) {
                HttpStatusCode.Forbidden -> ChatProblem("This group takes only whom it asks. Ask somebody who is in it.", e)
                HttpStatusCode.NotFound -> ChatProblem("There is no group behind this link.", e)
                else -> e
            }
        }
        // Somebody can have said yes by now.
        val there = withTimeoutOrNull(ANSWER) { shown.first { (chats, waiting) -> id.full in chats || id.full in waiting } } ?: throw NotReached()
        return id.full.takeIf { it in there.first }
    }

    /** Who is in a group is known only of those who wrote lately, until somebody wants to see them all. */
    suspend fun loadPeople(chatId: String) = client.user.loadMembers(RoomId(chatId), wait = true)

    private suspend fun change(chatId: String, content: StateEventContent, done: (Chat) -> Boolean) {
        client.api.room.sendStateEvent(RoomId(chatId), content).getOrThrow()
        until(chatId, done)
    }

    // The server took it; here it is with the next news from there.
    private suspend fun until(chatId: String, done: (Chat) -> Boolean) {
        withTimeoutOrNull(ANSWER) { toldRooms.first { all -> (all[RoomId(chatId)] as? Row.Open)?.chat?.let(done) == true } }
    }

    suspend fun accept(invite: Invite): String {
        // A room on another server is found through the one who asks.
        val domain = UserId(invite.from.address).domain
        return arrived(client.api.room.joinRoom(RoomId(invite.id), via = setOfNotNull(domain.takeIf { it != me.domain })).getOrThrow())
    }

    /** Leaves a chat, says no to an invite, or takes back that the user asked to be let in, and waits until it is gone from the screen too. */
    suspend fun leave(chatId: String) {
        client.api.room.leaveRoom(RoomId(chatId)).getOrThrow()
        withTimeoutOrNull(ANSWER) { shown.first { (chats, invites) -> chatId !in chats && chatId !in invites } }
    }

    private fun chat(id: String): Chat? = (rooms.value[RoomId(id)] as? Row.Open)?.chat

    /** The server has the chat [id]; returns when it is on the screen too. */
    private suspend fun arrived(id: RoomId): String {
        withTimeoutOrNull(ANSWER) { shown.first { (chats, _) -> id.full in chats } } ?: throw NotReached()
        return id.full
    }

    class NotReached : ChatProblem("The server can't be reached. Check your connection.")

    private companion object {
        /** A chat is encrypted from its first message, and can't be made anything else later. */
        val LOCKED = listOf(InitialStateEvent(EncryptionEventContent(), stateKey = ""))

        /** Whoever is asked in later could not open what was written before, and would only see that something was. */
        val FROM_THEN_ON = InitialStateEvent(HistoryVisibilityEventContent(HistoryVisibilityEventContent.HistoryVisibility.INVITED), stateKey = "")

        /** How many events are asked for at once, and how many of them are enough for a screen or two. */
        const val PAGE = 60
        const val ENOUGH = 40
        const val ROUNDS = 5

        /** How long the user waits for an answer before the app says that there is none. */
        val ANSWER = 20.seconds

        /** The same for what runs for minutes anyway and can be cancelled: a phone fresh from another app is slow at first. */
        val PATIENT_ANSWER = 60.seconds
        val TYPING = 30.seconds

        /** How long new messages may take to be opened before the chat shows them without. */
        val SOON = 5.seconds
    }
}
