package dev.kpui.backend

import dev.kpui.Entity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.security.SecureRandom

/**
 * A collection of the server's (`notes`, `tasks`) as an app keeps it, for [Sync]. The app keeps
 * its items its own way (the notes as Markdown files); the collection says what they are now
 * as payloads, and writes what the server sent. Items are named by the app's own [key]s; the
 * server's ids and revisions are kept by [Sync].
 *
 * Its calls run on the UI thread.
 */
interface SyncedCollection {
    /** The server's name of the collection. */
    val name: String

    /**
     * Every item there is now, by key, as the fields of its payload this app writes. Fields the
     * server has and the app does not know are kept by [Sync]. [base] is the payload as the
     * server last had it, so that a value that means the same (a time written another way) can
     * be given as the server wrote it.
     */
    suspend fun snapshot(base: (key: String) -> Map<String, Any?>?): Map<String, Map<String, Any?>>

    /**
     * Keeps [payload], the server's item [id], under [key], or as a new item when [key] is `null`,
     * and answers with its key. A new item that is the same as one of the [unsynced] ones (a first
     * sync on a device that already had it) may take that item's key instead of making a copy.
     */
    fun put(key: String?, id: String, payload: Map<String, Any?>, updatedAt: Long, unsynced: Set<String>): String

    /** Removes the item [key], which the server deleted. */
    fun delete(key: String)

    /**
     * Merges this device's version of an item ([local]) with the server's ([remote]), both made
     * from [base]. The default is the contract's field-by-field rule; a collection with text to
     * merge by lines overrides it, and returns what it cannot merge as [Merged.copies].
     */
    fun merge(base: Map<String, Any?>?, local: Map<String, Any?>, remote: Map<String, Any?>): Merged =
        Merged(FieldClocks.merge(local, remote))

    /**
     * The id the item [key] gets when it is first sent, or `null` for a new one. A collection
     * whose items other items name (a calendar and its events) keeps them under ids of its own.
     */
    fun newId(key: String): String? = null

    /** The space the new item [key] goes to, or `null` for the account's own. */
    fun spaceOf(key: String): String? = null

    /** A round of [Sync] wrote into the collection: the app reads its items again. */
    fun changed() {}
}

/** What [SyncedCollection.merge] made: the item, and new items for what could not be merged into it. */
data class Merged(val payload: Map<String, Any?>, val copies: List<Map<String, Any?>> = emptyList())

/** Where [Sync] keeps its state between runs: a file of the app's ([FileSyncStore]), memory in tests. */
interface SyncStore {
    /** The state as last written, or `null`. */
    fun read(): String?

    /** Replaces the state. */
    fun write(text: String)

    /**
     * Keeps [text], a state this version of the app does not fully understand, beside its own as
     * [name] (`v2`, `unreadable`) before it is replaced; once for each name.
     */
    fun keep(name: String, text: String) {}
}

/** A [SyncStore] in a file, written beside it and renamed, so a crash leaves the old state whole. */
class FileSyncStore(private val file: File) : SyncStore {
    override fun read(): String? = runCatching { file.readText() }.getOrNull()

    override fun write(text: String) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, ".${file.name}.tmp")
        temp.writeText(text)
        if (!temp.renameTo(file)) {
            file.delete()
            temp.renameTo(file)
        }
    }

    override fun keep(name: String, text: String) {
        val copy = File(file.parentFile, "${file.name}.$name")
        if (!copy.exists()) copy.writeText(text)
    }
}

/** A [SyncStore] in memory. */
class MemorySyncStore(var text: String? = null) : SyncStore {
    override fun read(): String? = text
    override fun write(text: String) { this.text = text }

    /** What [keep] was given, by name. */
    val kept: MutableMap<String, String> = LinkedHashMap()
    override fun keep(name: String, text: String) { kept.getOrPut(name) { text } }
}

/** Where syncing stands, for the app to show. */
sealed interface SyncStatus {
    /** No account: nothing is synced, the app works on its own. */
    data object Off : SyncStatus

    /** A round is under way. */
    data object Syncing : SyncStatus

    /** Everything is synced, last at [at]. */
    data class Synced(val at: Long) : SyncStatus

    /** The server cannot be reached; the changes wait and go when it can. */
    data class Offline(val since: Long) : SyncStatus

    /** The server refused something: [message] says what. */
    data class Failed(val message: String) : SyncStatus

    /** Nothing syncs until [what] is updated; the changes wait. */
    data class Outdated(val what: dev.kpui.backend.Outdated) : SyncStatus
}

/**
 * The offline-first sync of kpui-backend's contract, for any number of [collections]: what
 * changed here goes up (push), what changed elsewhere comes down (pull). It runs on start, a
 * moment after the app says something changed ([requestSync]), when the server's event stream
 * says so, and every [intervalMillis]; while offline the changes wait in a queue kept in
 * [store], and their mutation ids stay the same, so a resend after a lost answer applies once.
 *
 * Conflicts merge as the contract's rules say ([SyncedCollection.merge]); a deletion wins over
 * an edit. Without an account (and after being signed out) it does nothing and the app keeps
 * working with its own data.
 *
 * A server that was put back to a backup has lost what came after it, and mostly also knows this
 * device's sign-in no more. What the device has is sent again then, whether it stayed signed in or
 * its user signed in to the same account again; field by field, the later change counts.
 *
 * A server that no longer takes this version of the app ends the rounds until the app starts again
 * or its user asks for one ([syncNow]); one that is older than the app is asked again on the timer,
 * as it may be updated at any time. [outdated] says so in both cases, and nothing is lost.
 */
class Sync(
    internal val backend: Backend,
    private val collections: List<SyncedCollection>,
    private val store: SyncStore,
    private val now: () -> Long = System::currentTimeMillis,
    /** How often to pull without being told. */
    private val intervalMillis: Long = 5 * 60_000L,
    /** How long after a local change to wait for more before pushing. */
    private val delayMillis: Long = 1_500L,
    /** Whether to listen to the server's event stream (the tests drive rounds themselves). */
    private val listen: Boolean = true,
) : Entity() {
    /** Where syncing stands. */
    var status: SyncStatus by state(if (backend.signedIn) SyncStatus.Offline(0) else SyncStatus.Off)
        private set

    /** What needs an update before anything syncs again, or `null`. */
    var outdated: Outdated? by state(null)
        private set

    // What the server refused in this round, in its words.
    private var refused: String? = null

    private val clocks = FieldClocks({ backend.deviceId ?: "0" }, now)
    private val running = Mutex()
    private var state = store.read().let { text ->
        // A later version's state, or one cut short, is read as far as it goes and then replaced.
        if (!text.isNullOrBlank()) SyncState.foreign(text)?.let { store.keep(it, text) }
        SyncState.read(text)
    }
    private var loop: Job? = null
    private var events: Job? = null
    private var soon: Job? = null
    private var paused = false

    // The answer to an app that is too old stays the same however often it asks.
    private val refusedForAge: Boolean get() = outdated == Outdated.App

    init {
        for (items in state.items.values) for (item in items.values) clocks.observe(item.base)
        own(backend.onAccountChange { signedIn ->
            if (!signedIn) stop(forget = true) else if (paused) requestSync() else start()
        })
    }

    /** Starts syncing, if an account is signed in: a round now, then on events and on the timer. */
    fun start() {
        paused = false
        if (!backend.signedIn || loop?.isActive == true) return
        loop = launch {
            while (true) {
                // Once per start, even when it was refused before: the server may have changed.
                round()
                if (refusedForAge) break
                delay(intervalMillis)
            }
        }
        events?.cancel()
        if (listen) events = launch { listenToEvents() }
    }

    /** Something changed here: a round follows in a moment, once the changes stop for [delayMillis]. */
    fun requestSync() {
        if (!backend.signedIn || refusedForAge) return
        soon?.cancel()
        soon = launch {
            delay(delayMillis)
            round()
        }
    }

    /** Runs one round now and waits for it; for the app's "sync now" and the tests. */
    suspend fun syncNow() {
        round()
        // The rounds on the timer ended when the server refused this version, and it takes it again.
        if (loop?.isActive == false && !refusedForAge) start()
    }

    /**
     * Stops listening to the server and the rounds on the timer, for an app that left the screen;
     * [start] takes them up again. A round that a change or a sign-in asked for still runs.
     */
    fun pause() {
        paused = true
        loop?.cancel(); loop = null
        events?.cancel(); events = null
    }

    /** The space of the item [key] of [collection] on the server, or `null` when it was never sent. */
    fun spaceOf(collection: String, key: String): String? = state.items[collection]?.values?.firstOrNull { it.key == key }?.space

    /** Whether changes made here still wait to be sent, as far as the last round knew. */
    val waiting: Boolean get() = state.pending.isNotEmpty()

    private fun stop(forget: Boolean) {
        loop?.cancel(); loop = null
        events?.cancel(); events = null
        soon?.cancel(); soon = null
        if (forget) {
            // What was synced counts again only for the same account, and nobody knows what
            // happens on the server until then: the next round starts from all it has.
            val account = state.account
            state = if (account == null) SyncState() else SyncState(items = state.items, account = account, again = true)
            store.write(state.write())
            status = SyncStatus.Off
            outdated = null
        }
    }

    private suspend fun listenToEvents() {
        var wait = 2_000L
        do {
            try {
                backend.authorized { api, token ->
                    api.events(token) { requestSync() }
                }
                wait = 2_000L
            } catch (e: CancellationException) {
                throw e
            } catch (e: SignedOutException) {
                return
            } catch (e: Exception) {
                // Offline or the line dropped: the timer still pulls; try the stream again later.
            }
            delay(wait)
            wait = (wait * 2).coerceAtMost(intervalMillis)
        } while (backend.signedIn && !refusedForAge)
    }

    private suspend fun round() {
        if (!backend.signedIn) return
        running.withLock {
            status = SyncStatus.Syncing
            refused = null
            status = try {
                val account = backend.account ?: return
                if (state.account != account.id) {
                    // Another account's items are none of this one's. A state from before accounts
                    // were noted belongs to the one still signed in.
                    if (state.account != null) state = SyncState()
                    state.account = account.id
                }
                if (state.again) forgetWhatIsGone()
                // What changed here is queued first, so that the queue is kept even when the
                // server cannot be reached. What the server has is taken before anything is sent: a
                // first sync matches the items this device already shares with it instead of sending
                // them again, and later on revisions mean nothing to a server that was put back to
                // a backup, which only a pull tells.
                for (collection in collections) queue(collection, account.personalSpaceId)
                store.write(state.write())
                val first = state.token == null
                if (first || state.pending.isNotEmpty()) {
                    val again = pull()
                    // An item may name another one that was just matched with the server's.
                    if (first || again) for (collection in collections) queue(collection, account.personalSpaceId)
                }
                push(account.personalSpaceId)
                if (pull()) {
                    // Only now it said that it was put back: what it lost goes there.
                    for (collection in collections) queue(collection, account.personalSpaceId)
                    push(account.personalSpaceId)
                    pull()
                }
                outdated = null
                refused?.let { SyncStatus.Failed(it) } ?: SyncStatus.Synced(now())
            } catch (e: CancellationException) {
                throw e
            } catch (e: SignedOutException) {
                SyncStatus.Off
            } catch (e: IOException) {
                SyncStatus.Offline((status as? SyncStatus.Offline)?.since?.takeIf { it > 0 } ?: now())
            } catch (e: ProblemException) {
                val old = when (e.problem.code) {
                    Backend.CLIENT_OUTDATED -> Outdated.App
                    UNKNOWN_COLLECTION -> Outdated.Server
                    else -> null
                }
                outdated = old
                if (old != null) SyncStatus.Outdated(old) else SyncStatus.Failed(e.problem.title.ifBlank { e.problem.code })
            } finally {
                store.write(state.write())
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Push
    // -----------------------------------------------------------------------------------------

    // Turns what changed since the last round into mutations, keeping the ones already queued
    // for the same change (and so their ids), and sends them until no conflict is left.
    private suspend fun push(space: String) {
        var rounds = 0
        var unknown: Problem? = null
        while (state.pending.isNotEmpty() && rounds++ < 5) {
            val batch = state.pending.take(MAX_BATCH)
            val results = backend.authorized { api, token -> api.push(token, batch) }
            var again = false
            for ((mutation, result) in batch.zip(results)) {
                state.pending.remove(mutation)
                val problem = result.problem
                // The item stays one that was never sent, and goes up as a new mutation once the
                // server knows its collection: a server remembers what it answered to this one.
                if (problem?.code == UNKNOWN_COLLECTION) unknown = problem else if (handle(mutation, result, space)) again = true
            }
            store.write(state.write())
            if (!again && state.pending.isEmpty()) break
        }
        unknown?.let { throw ProblemException(it) }
    }

    private suspend fun queue(collection: SyncedCollection, space: String) {
        val items = state.items.getOrPut(collection.name) { LinkedHashMap() }
        val byKey = items.entries.associate { it.value.key to it.key }
        val local = collection.snapshot { key -> byKey[key]?.let { items[it]?.base } }
        val queued = state.pending.filter { it.collection == collection.name }.associateBy { it.id }
        val wanted = ArrayList<Mutation>()
        for ((key, fields) in local) {
            val id = byKey[key]
            val item = id?.let { items[it] }
            if (item == null) {
                val newId = collection.newId(key) ?: uuid7()
                val home = collection.spaceOf(key) ?: space
                items[newId] = Item(key, home, null, null)
                wanted += Mutation(uuid7(), home, collection.name, newId, Op.Put, null, withClocks(null, stamp(null, fields)))
                continue
            }
            val payload = stamp(item.base, fields)
            val old = queued[id]
            if (item.base != null && unchanged(item.base, payload)) {
                // Sent again as it was, to a server that lost it.
                if (old != null && old.op == Op.Put && unchanged(old.payload, payload)) wanted += old
                continue
            }
            wanted += if (old != null && old.op == Op.Put && unchanged(old.payload, payload)) old
            else Mutation(uuid7(), item.space, collection.name, id, Op.Put, item.rev, withClocks(old?.payload, payload))
        }
        for ((id, item) in items.entries.toList()) {
            if (item.key in local) continue
            if (item.rev == null) { items.remove(id); continue }
            val old = queued[id]
            wanted += if (old != null && old.op == Op.Delete) old
            else Mutation(uuid7(), item.space, collection.name, id, Op.Delete, item.rev)
        }
        state.pending.removeAll { it.collection == collection.name }
        state.pending.addAll(wanted)
    }

    // The payload to send: the server's fields this app does not write kept from [base], the
    // app's fields over them, and a new clock for every field that changed.
    private fun stamp(base: Map<String, Any?>?, fields: Map<String, Any?>): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>(base ?: emptyMap())
        val baseClocks = base?.obj(FieldClocks.FIELD_CLOCK).orEmpty()
        val clocksOut = LinkedHashMap<String, Any?>(baseClocks)
        for ((field, value) in fields) {
            if (field == FieldClocks.FIELD_CLOCK) continue
            if (base == null || base[field] != value || field !in base) clocksOut[field] = CLOCK_PENDING
            out[field] = value
        }
        out[FieldClocks.FIELD_CLOCK] = clocksOut
        return out
    }

    // A queued payload keeps its clocks for fields that did not change since; new ones tick.
    private fun withClocks(previous: Map<String, Any?>?, payload: Map<String, Any?>): Map<String, Any?> {
        val prev = previous?.obj(FieldClocks.FIELD_CLOCK).orEmpty()
        val out = LinkedHashMap<String, Any?>()
        for ((field, value) in payload.obj(FieldClocks.FIELD_CLOCK).orEmpty()) {
            out[field] = if (value == CLOCK_PENDING) {
                if (previous != null && previous[field] == payload[field] && prev[field] is String) prev[field] else clocks.tick()
            } else value
        }
        return LinkedHashMap(payload).apply { put(FieldClocks.FIELD_CLOCK, out) }
    }

    // Whether [payload] says the same as [base], clocks aside.
    private fun unchanged(base: Map<String, Any?>?, payload: Map<String, Any?>?): Boolean {
        if (base == null || payload == null) return base == payload
        val keys = (base.keys + payload.keys) - FieldClocks.FIELD_CLOCK
        return keys.all { base[it] == payload[it] }
    }

    // Takes in a result; true when a new mutation was queued and wants another push.
    private fun handle(mutation: Mutation, result: MutationResult, space: String): Boolean {
        val collection = collections.first { it.name == mutation.collection }
        val items = state.items.getOrPut(mutation.collection) { LinkedHashMap() }
        val item = items[mutation.id]
        when (result.status) {
            MutationStatus.Applied -> {
                if (mutation.op == Op.Delete) items.remove(mutation.id)
                else if (item != null) items[mutation.id] = item.copy(rev = result.rev ?: item.rev, base = mutation.payload)
                return false
            }
            MutationStatus.Rejected -> {
                // Resending will not help; the item stays here as it is, and is tried again only
                // once it changes. The base goes to the payload, so it does not count as changed.
                if (item != null && mutation.op == Op.Put) items[mutation.id] = item.copy(base = mutation.payload)
                refused = result.problem?.title?.ifBlank { null } ?: result.problem?.code ?: "The server refused a change"
                return false
            }
            MutationStatus.Conflict -> {
                val current = result.current ?: return false
                if (current.deleted || current.payload == null) {
                    // A deletion wins over an edit made offline.
                    if (current.deleted) {
                        if (item != null) collection.delete(item.key)
                        items.remove(mutation.id)
                        return false
                    }
                    return false
                }
                if (mutation.op == Op.Delete) {
                    state.pending += mutation.copy(mutationId = uuid7(), baseRev = current.rev)
                    return true
                }
                val key = item?.key ?: return false
                clocks.observe(current.payload)
                val local = mutation.payload ?: return false
                val merged = if (current.updatedByDevice != null && current.updatedByDevice == backend.deviceId) {
                    // The server's version is this device's own (an answer that got lost): what
                    // is here grew from it.
                    Merged(local)
                } else {
                    collection.merge(item.base, local, current.payload)
                }
                items[mutation.id] = item.copy(rev = current.rev, base = current.payload)
                collection.put(key, mutation.id, merged.payload, now(), emptySet())
                if (!unchanged(current.payload, merged.payload)) {
                    state.pending += Mutation(uuid7(), current.spaceId, mutation.collection, mutation.id, Op.Put, current.rev, merged.payload)
                }
                for (copy in merged.copies) {
                    val id = uuid7()
                    val copyKey = collection.put(null, id, copy, now(), emptySet())
                    items[id] = Item(copyKey, space, null, null)
                    state.pending += Mutation(uuid7(), space, mutation.collection, id, Op.Put, null, copy)
                }
                collection.changed()
                return true
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Pull
    // -----------------------------------------------------------------------------------------

    // Takes in what the server has that is new here; true when it was asked for everything because
    // it may lack what this device once sent ([SyncState.again], a restored backup).
    private suspend fun pull(): Boolean {
        val names = collections.map { it.name }
        var token = state.token
        var again = state.again
        var snapshot: MutableSet<Pair<String, String>>? = if (again) HashSet() else null
        val wrote = HashSet<SyncedCollection>()
        // On a first sync the app's items the server has no id for may be the same as some it
        // sends: those are matched instead of kept twice.
        val unsynced = HashMap<String, MutableSet<String>>()
        if (token == null) {
            for (collection in collections) {
                val known = state.items[collection.name]?.values?.filter { it.rev != null }?.map { it.key }.orEmpty().toSet()
                unsynced[collection.name] = (collection.snapshot { null }.keys - known).toMutableSet()
            }
        }
        do {
            val batch = backend.authorized { api, access -> api.pull(access, token, names) }
            if (batch.reset) snapshot = HashSet()
            if (batch.restored) again = true
            for (entity in batch.changes) {
                snapshot?.add(entity.collection to entity.id)
                val collection = collections.firstOrNull { it.name == entity.collection } ?: continue
                val known = again && state.items[collection.name]?.get(entity.id)?.rev != null
                if (if (known) compare(collection, entity) else apply(collection, entity, unsynced[collection.name] ?: mutableSetOf())) wrote += collection
            }
            token = batch.token
        } while (batch.hasMore)
        if (snapshot != null) {
            // A snapshot: what is not in it is gone, except what was never pushed, or was lost there.
            for (collection in collections) {
                if (again) { sendAgain(collection, snapshot); continue }
                val items = state.items[collection.name] ?: continue
                val waiting = state.pending.filter { it.collection == collection.name }.map { it.id }.toSet()
                for ((id, item) in items.entries.toList()) {
                    if (item.rev == null || id in waiting || (collection.name to id) in snapshot) continue
                    collection.delete(item.key)
                    items.remove(id)
                    wrote += collection
                }
            }
        }
        state.token = token
        state.again = false
        for (collection in wrote) collection.changed()
        return again
    }

    // Before a round that starts over: items the app no longer has. While it was signed out nobody
    // knew whether its user deleted them or only cleared the device, so the server's are kept.
    private suspend fun forgetWhatIsGone() {
        for (collection in collections) {
            val local = collection.snapshot { null }.keys
            state.items[collection.name]?.values?.removeAll { it.key !in local }
        }
    }

    // Puts this device's version of an item beside that of a server which may have an older one:
    // revisions say nothing then, the clocks of the fields do. True when the item changed here.
    private fun compare(collection: SyncedCollection, entity: ServerEntity): Boolean {
        val items = state.items.getValue(collection.name)
        val item = items.getValue(entity.id)
        if (entity.deleted) {
            state.pending.removeAll { it.id == entity.id }
            items.remove(entity.id)
            collection.delete(item.key)
            return true
        }
        val remote = entity.payload ?: return false
        val waiting = state.pending.firstOrNull { it.id == entity.id }
        val local = waiting?.payload ?: item.base ?: return false
        clocks.observe(remote)
        items[entity.id] = item.copy(space = entity.spaceId, rev = entity.rev, base = remote)
        state.pending.remove(waiting)
        if (waiting?.op == Op.Delete) {
            state.pending += waiting.copy(mutationId = uuid7(), spaceId = entity.spaceId, baseRev = entity.rev)
            return false
        }
        val merged = FieldClocks.merge(local, remote)
        if (!unchanged(remote, merged)) {
            state.pending += Mutation(uuid7(), entity.spaceId, collection.name, entity.id, Op.Put, entity.rev, merged)
        }
        if (unchanged(local, merged)) return false
        collection.put(item.key, entity.id, merged, Iso.parse(entity.updatedAt) ?: now(), emptySet())
        return true
    }

    // Sends what a server that starts over does not have, under the same ids, so that several
    // devices with the same items make one of each. What was deleted there it still knows, and says so.
    private fun sendAgain(collection: SyncedCollection, there: Set<Pair<String, String>>) {
        val items = state.items[collection.name] ?: return
        for ((id, item) in items.entries.toList()) {
            if (item.rev == null || (collection.name to id) in there) continue
            val waiting = state.pending.firstOrNull { it.id == id }
            state.pending.remove(waiting)
            val payload = waiting?.payload ?: item.base
            if (waiting?.op == Op.Delete || payload == null) { items.remove(id); continue }
            items[id] = item.copy(rev = null, base = payload)
            state.pending += Mutation(uuid7(), item.space, collection.name, id, Op.Put, null, payload)
        }
    }

    // Writes one change from the server; true when the collection changed.
    private fun apply(collection: SyncedCollection, entity: ServerEntity, unsynced: MutableSet<String>): Boolean {
        val items = state.items.getOrPut(collection.name) { LinkedHashMap() }
        val item = items[entity.id]
        // A change of this device's waits for its push, which merges with this version.
        if (state.pending.any { it.id == entity.id }) return false
        if (item != null && item.rev != null && entity.rev <= item.rev) return false
        if (entity.deleted) {
            if (item == null) return false
            collection.delete(item.key)
            items.remove(entity.id)
            return true
        }
        val payload = entity.payload ?: return false
        clocks.observe(payload)
        val key = collection.put(item?.key, entity.id, payload, Iso.parse(entity.updatedAt) ?: now(), if (item == null) unsynced else emptySet())
        unsynced.remove(key)
        // A matched item whose new id replaces the one its queued push made up.
        items.entries.removeAll { it.key != entity.id && it.value.key == key && it.value.rev == null }
        state.pending.removeAll { it.collection == collection.name && items[it.id] == null && it.op == Op.Put && it.baseRev == null }
        items[entity.id] = Item(key, entity.spaceId, entity.rev, payload)
        return true
    }

    override fun release() {
        stop(forget = false)
        super.release()
    }

    companion object {
        private const val MAX_BATCH = 500

        // What a server answers that is older than what the app keeps on it.
        private const val UNKNOWN_COLLECTION = "sync.unknown_collection"

        // Stands for a clock to be ticked when the mutation is made.
        private const val CLOCK_PENDING = "\u0000"

        private val random = SecureRandom()

        /** A new UUIDv7: the time first, so ids made later sort later. */
        fun uuid7(millis: Long = System.currentTimeMillis()): String {
            val bytes = ByteArray(16)
            random.nextBytes(bytes)
            for (i in 0 until 6) bytes[i] = (millis ushr (8 * (5 - i))).toByte()
            bytes[6] = ((bytes[6].toInt() and 0x0F) or 0x70).toByte()
            bytes[8] = ((bytes[8].toInt() and 0x3F) or 0x80).toByte()
            val hex = bytes.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
            return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20)}"
        }
    }
}

// What the server knows of an item: the app's [key] for it, its [space], its [rev] (`null` when
// it was never pushed) and its payload as the server last had it ([base]).
internal data class Item(val key: String, val space: String, val rev: Long?, val base: Map<String, Any?>?)

// Everything Sync keeps between runs, as one JSON object.
internal class SyncState(
    var token: String? = null,
    val items: MutableMap<String, MutableMap<String, Item>> = LinkedHashMap(),
    val pending: MutableList<Mutation> = ArrayList(),
    /** The id of the account all this is of; `null` before its first round. */
    var account: String? = null,
    /**
     * Whether the next pull starts over with items the server knew before: the device was signed
     * out meanwhile. They are compared with what the server has instead of being replaced by it.
     */
    var again: Boolean = false,
) {
    fun write(): String = Json.write(
        mapOf(
            "version" to VERSION,
            "token" to token,
            "account" to account,
            "again" to again,
            "items" to items.mapValues { (_, byId) ->
                byId.mapValues { (_, item) -> mapOf("key" to item.key, "space" to item.space, "rev" to item.rev, "base" to item.base) }
            },
            "pending" to pending.map { it.json() },
        ),
    )

    companion object {
        /** Raised when what is written changes its meaning; [read] has to know the ones before it. */
        const val VERSION = 1

        /** What to keep [text] as before it is replaced, `v2` or `unreadable`; `null` for a state of this version. */
        fun foreign(text: String): String? {
            val m = runCatching { Json.parseObject(text) }.getOrNull() ?: return "unreadable"
            val version = m.long("version") ?: return "unreadable"
            return if (version == VERSION.toLong()) null else "v$version"
        }

        @Suppress("UNCHECKED_CAST")
        fun read(text: String?): SyncState {
            if (text.isNullOrBlank()) return SyncState()
            val m = runCatching { Json.parseObject(text) }.getOrNull() ?: return SyncState()
            val items = LinkedHashMap<String, MutableMap<String, Item>>()
            for ((collection, byId) in m.obj("items").orEmpty()) {
                val out = LinkedHashMap<String, Item>()
                for ((id, raw) in (byId as? Map<String, Any?>).orEmpty()) {
                    val item = raw as? Map<String, Any?> ?: continue
                    out[id] = Item(item.str("key") ?: continue, item.str("space") ?: continue, item.long("rev"), item.obj("base"))
                }
                items[collection] = out
            }
            val pending = m.list("pending").mapNotNull { runCatching { Mutation.of(it as Map<String, Any?>) }.getOrNull() }
            return SyncState(m.str("token"), items, pending.toMutableList(), m.str("account"), m["again"] == true)
        }
    }
}
