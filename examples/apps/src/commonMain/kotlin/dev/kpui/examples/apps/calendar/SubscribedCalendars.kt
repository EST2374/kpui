package dev.kpui.examples.apps.calendar

import dev.kpui.Entity
import dev.kpui.Subscription
import dev.kpui.examples.apps.sync.FolderStore
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.TimeZone
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What a server answered when it was asked for a calendar: its [bytes], or `null` when nothing changed since [mark]. */
class FetchedCalendar(val bytes: ByteArray?, val mark: String? = null)

/** Fetches the calendar at an address. [mark] is what the last answer came with, for a server that can say "nothing new". */
fun interface CalendarFetch {
    /** An [IOException] says that the server could not be reached or had nothing there. */
    suspend fun get(address: String, mark: String?): FetchedCalendar
}

/** [CalendarFetch] with the JDK's own client, which Android has as well. */
class UrlCalendarFetch : CalendarFetch {
    override suspend fun get(address: String, mark: String?): FetchedCalendar = withContext(Dispatchers.IO) {
        var url = URI(address).toURL()
        repeat(MOST_HOPS) {
            val connection = url.openConnection() as? HttpURLConnection ?: throw IOException("not a web address")
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 30_000
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("User-Agent", "kpui-calendar/1")
                connection.setRequestProperty("Accept", "text/calendar, */*;q=0.5")
                if (mark != null) connection.setRequestProperty("If-None-Match", mark)
                val status = connection.responseCode
                if (status in 300..399 && status != HttpURLConnection.HTTP_NOT_MODIFIED) {
                    val location = connection.getHeaderField("Location") ?: throw IOException("sent on to nowhere")
                    val to = try {
                        url.toURI().resolve(location).toURL()
                    } catch (e: IllegalArgumentException) {
                        throw IOException("sent on to nowhere", e)
                    }
                    // Never from a protected address to one that anybody on the way can read.
                    if (url.protocol == "https" && to.protocol != "https") throw IOException("sent on to an unprotected address")
                    url = to
                    return@repeat
                }
                if (status == HttpURLConnection.HTTP_NOT_MODIFIED) return@withContext FetchedCalendar(null, mark)
                if (status !in 200..299) throw IOException("the server answered $status")
                return@withContext FetchedCalendar(connection.inputStream.use { it.readCalendar() }, connection.getHeaderField("ETag"))
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("sent on too often")
    }

    private companion object {
        const val MOST_HOPS = 5
    }
}

/** Reads a calendar file, but no more than one may have ([CalendarFile.MOST_BYTES]). */
fun InputStream.readCalendar(): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val count = read(buffer)
        if (count < 0) return out.toByteArray()
        out.write(buffer, 0, count)
        if (out.size() > CalendarFile.MOST_BYTES) throw IOException("too large for a calendar")
    }
}

/**
 * Calendars that others publish at an address on the web (APPS-ROADMAP.md, W12): a school's
 * timetable, public holidays, the days the bins are emptied. They only show; the last state of
 * each is kept in [folder], so they show without a connection too, and [refresh] fetches what is
 * new. In the folder each has one of its own with the file `calendar.ics`, and beside it its
 * address, name and colour.
 *
 * An address may itself be the key to a private calendar (Google's "secret address" is), so it
 * never appears in a message, only its server does. The calls are the UI thread's.
 */
class SubscribedCalendars(
    private val folder: File,
    private val fetch: CalendarFetch = UrlCalendarFetch(),
    private val zone: () -> TimeZone = TimeZone::getDefault,
    private val now: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : CalendarSource {
    private data class Kept(
        val key: String,
        val address: String,
        val name: String,
        val color: Int,
        val mark: String?,
        /** When it was fetched last, in milliseconds. */
        val at: Long,
        val text: String,
        val items: Map<String, IcalItem>,
        /** Whether the last try to fetch it failed. */
        val failed: Boolean = false,
        val leads: CalendarLeads = CalendarLeads(),
    ) {
        val timed: Boolean = items.values.any { it.allDay == false }
        val wholeDays: Boolean = items.values.any { it.allDay == true }
    }

    private var kept: Map<String, Kept> = emptyMap()
    private var read = false
    private var readZone = ""
    private val reading = Mutex()
    private val fetching = Mutex()
    private var listeners = emptyList<() -> Unit>()

    /** Whether there is any, without reading them. */
    val any: Boolean get() = if (read) kept.isNotEmpty() else folder.list()?.any { !it.startsWith(".") } == true

    private suspend fun load() = reading.withLock {
        val zone = zone()
        if (read && zone.id == readZone) return@withLock
        val before = kept
        val found = withContext(io) {
            if (read) {
                // On a journey: the same events by another clock.
                before.values.map { it.copy(items = items(it.text, zone).orEmpty()) }
            } else {
                folder.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }.sortedBy { it.name }.mapNotNull { dir ->
                    try {
                        val text = File(dir, FILE).readText()
                        val address = File(dir, ADDRESS).readText().trim()
                        Kept(
                            dir.name, address, line(dir, NAME) ?: host(address), FolderStore.color(line(dir, COLOR)) ?: StoredCalendars.colorFor(dir.name),
                            line(dir, MARK), File(dir, FILE).lastModified(), text, items(text, zone).orEmpty(), leads = leads(dir),
                        )
                    } catch (e: IOException) {
                        // Half made when the app went away: it is not there.
                        null
                    }
                }
            }
        }
        kept = found.associateBy { it.key }
        readZone = zone.id
        read = true
    }

    private fun line(dir: File, name: String): String? = File(dir, name).takeIf(File::isFile)?.readText()?.trim()?.ifEmpty { null }

    // A line for the events with a time and one for whole days, each empty where nothing reminds.
    private fun leads(dir: File): CalendarLeads {
        val lines = File(dir, LEADS).takeIf(File::isFile)?.readLines().orEmpty()
        return CalendarLeads(lines.getOrNull(0)?.trim()?.toIntOrNull(), lines.getOrNull(1)?.trim()?.toIntOrNull())
    }

    private fun items(text: String, zone: TimeZone): Map<String, IcalItem>? = CalendarFile.items(text, zone)?.associateBy { hash(it.uid.orEmpty()) }

    // -----------------------------------------------------------------------------------------
    // Subscribing
    // -----------------------------------------------------------------------------------------

    /**
     * Subscribes to the calendar at [address] and returns its id. Throws an [IOException] whose
     * message says in words what went wrong. One that is subscribed to already is fetched again.
     */
    suspend fun subscribe(address: String): String {
        val given = addressOf(address) ?: throw IOException("That is not the address of a calendar.")
        // Old links still say `http:` where the server has long been protected, and Android fetches nothing else.
        val safe = if (given.startsWith("http://") && host(given) != "localhost") "https://" + given.substring(7) else given
        load()
        val old = kept.values.firstOrNull { it.address == safe || it.address == given }
        if (old != null) {
            refresh(old)
            return old.key
        }
        var url = safe
        val answer = try {
            try {
                fetch.get(safe, null)
            } catch (e: IOException) {
                if (given == safe) throw e
                url = given
                fetch.get(given, null)
            }
        } catch (e: IOException) {
            throw IOException("${host(url)} could not be reached, or has no calendar there.", e)
        }
        val zone = zone()
        val text = CalendarFile.text(answer.bytes ?: ByteArray(0))
        val items = withContext(io) { items(text, zone) } ?: throw IOException("What ${host(url)} has there is not a calendar.")
        val key = hash(url)
        val name = CalendarFile.name(text)?.take(200) ?: host(url)
        val color = CalendarFile.color(text) ?: StoredCalendars.colorFor(key)
        val made = Kept(key, url, name, color, answer.mark, now(), text, items)
        withContext(io) {
            try {
                val dir = File(folder, key)
                if (!dir.isDirectory && !dir.mkdirs()) throw IOException("${dir.name} cannot be made")
                File(dir, ADDRESS).writeText(url)
                File(dir, NAME).writeText(name)
                File(dir, COLOR).writeText(FolderStore.hex(color))
                write(made)
            } catch (e: IOException) {
                File(folder, key).deleteRecursively()
                throw IOException("The calendar could not be saved.", e)
            }
        }
        kept = kept + (key to made)
        changed()
        return key
    }

    // Written beside it and renamed, so that a crash leaves the old one whole.
    private fun write(calendar: Kept) {
        val dir = File(folder, calendar.key)
        val temp = File(dir, ".$FILE.tmp")
        temp.writeText(calendar.text)
        val file = File(dir, FILE)
        if (!temp.renameTo(file)) {
            // Windows renames onto no file that is there.
            file.delete()
            if (!temp.renameTo(file)) throw IOException("${file.name} cannot be written")
        }
        file.setLastModified(calendar.at)
        if (calendar.mark == null) File(dir, MARK).delete() else File(dir, MARK).writeText(calendar.mark)
    }

    /** Whether any of them reminds of its events. */
    suspend fun reminds(): Boolean {
        load()
        return kept.values.any { it.leads.any }
    }

    /** Reminds of the events of the calendar [id] as [leads] says, on this device; answers whether that could be kept. */
    suspend fun remind(id: String, leads: CalendarLeads): Boolean {
        load()
        val old = kept[id] ?: return false
        if (old.leads == leads) return true
        val written = withContext(io) {
            try {
                File(folder, "$id/$LEADS").writeText("${leads.timed ?: ""}\n${leads.wholeDays ?: ""}\n")
                true
            } catch (e: IOException) {
                false
            }
        }
        if (!written) return false
        kept = kept + (id to (kept[id] ?: return false).copy(leads = leads))
        changed()
        return true
    }

    /** Fetches every calendar that was not fetched in the last [age] milliseconds; one that cannot be reached stays as it was. */
    suspend fun refresh(age: Long = 0L) {
        load()
        for (calendar in kept.values.toList()) if (now() - calendar.at !in 0 until age) refresh(calendar)
    }

    private suspend fun refresh(old: Kept) = fetching.withLock {
        // Renamed, fetched or gone while others were fetched.
        val was = kept[old.key] ?: return@withLock
        val zone = zone()
        val next = try {
            val answer = fetch.get(was.address, was.mark)
            val text = answer.bytes?.let(CalendarFile::text) ?: was.text
            // A page that asks to sign in, or an error, does not take the events away.
            val items = if (text == was.text) was.items else withContext(io) { items(text, zone) } ?: throw IOException("not a calendar")
            was.copy(mark = answer.mark, at = now(), text = text, items = items, failed = false).also { withContext(io) { write(it) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            was.copy(failed = true)
        }
        val named = kept[was.key] ?: run {
            // Unsubscribed meanwhile.
            withContext(io) { File(folder, was.key).deleteRecursively() }
            return@withLock
        }
        kept = kept + (was.key to next.copy(name = named.name, color = named.color, leads = named.leads))
        if (next.text != was.text || next.failed != was.failed) changed()
    }

    // -----------------------------------------------------------------------------------------
    // The source
    // -----------------------------------------------------------------------------------------

    override suspend fun calendars(): List<CalendarInfo> {
        load()
        return kept.values.sortedBy { it.name.lowercase() }.map {
            CalendarInfo(it.key, it.name, it.color, ACCOUNT, writable = false, own = true, from = CalendarOrigin(host(it.address), WallTime.of(it.at, zone()), it.failed, it.leads, it.timed, it.wholeDays))
        }
    }

    override suspend fun events(from: Long, to: Long): List<CalendarEvent> {
        load()
        val all = kept.values.toList()
        return withContext(io) {
            all.flatMap { calendar -> calendar.items.flatMap { (id, item) -> item.events("${calendar.key}.$id", calendar.key, from, to) } }
                .sortedWith(compareBy({ it.start }, { it.id }))
        }
    }

    override suspend fun draft(id: String, start: Long): EventDraft? {
        load()
        val whole = id.substringBefore('/')
        val calendar = kept[whole.substringBefore('.')] ?: return null
        val draft = calendar.items[whole.substringAfter('.')]?.draft(whole, calendar.key, id.substringAfter('/', "").ifEmpty { null }, start) ?: return null
        // The publisher's reminders are left out: when to be reminded is the reader's to say, for the whole calendar.
        return draft.copy(notify = listOfNotNull(if (draft.allDay) calendar.leads.wholeDays else calendar.leads.timed))
    }

    override suspend fun file(id: String, start: Long, scope: EditScope): String? {
        load()
        val whole = id.substringBefore('/')
        return kept[whole.substringBefore('.')]?.items?.get(whole.substringAfter('.'))?.forOthers(id.substringAfter('/', "").ifEmpty { null }, start, scope, now())
    }

    override suspend fun save(draft: EventDraft, scope: EditScope): String? = null
    override suspend fun delete(id: String, start: Long, scope: EditScope): Boolean = false

    override suspend fun saveCalendar(id: String?, name: String, color: Int): String? {
        load()
        val old = kept[id ?: return null] ?: return null
        return withContext(io) {
            try {
                File(folder, "$id/$NAME").writeText(name)
                File(folder, "$id/$COLOR").writeText(FolderStore.hex(color))
                id
            } catch (e: IOException) {
                null
            }
        }?.also {
            val latest = kept[id] ?: old
            kept = kept + (id to latest.copy(name = name, color = color))
            changed()
        }
    }

    override suspend fun deleteCalendar(id: String): Boolean {
        load()
        if (id !in kept) return false
        kept = kept - id
        withContext(io) { File(folder, id).deleteRecursively() }
        changed()
        return true
    }

    private fun changed() {
        for (listener in listeners) listener()
    }

    override fun observe(onChange: () -> Unit): Subscription {
        listeners = listeners + onChange
        return Subscription { listeners = listeners - onChange }
    }

    companion object {
        /** Where the app's list of calendars says that these come from. */
        const val ACCOUNT = "Subscribed"

        /** The folder for these inside the one of [StoredCalendars], which leaves it out. */
        const val FOLDER = ".subscriptions"

        private const val FILE = "calendar.ics"
        private const val ADDRESS = "address"
        private const val NAME = "displayname"
        private const val COLOR = "color"
        private const val MARK = "etag"
        private const val LEADS = "remind"

        /**
         * The web address that [text] means, as the user pasted it or a link had it: `webcal:` is how
         * links to calendars begin and means the web, one without a beginning too. `null` for anything else.
         */
        fun addressOf(text: String): String? {
            val given = text.trim()
            val whole = when {
                given.startsWith("webcals://", ignoreCase = true) -> "https://" + given.substring(10)
                given.startsWith("webcal://", ignoreCase = true) -> "https://" + given.substring(9)
                given.startsWith("https://", ignoreCase = true) -> "https://" + given.substring(8)
                given.startsWith("http://", ignoreCase = true) -> "http://" + given.substring(7)
                "://" !in given -> "https://$given"
                else -> given
            }
            val uri = runCatching { URI(whole) }.getOrNull() ?: return null
            val host = uri.host ?: return null
            if (uri.scheme != "https" && uri.scheme != "http" || '.' !in host && host != "localhost") return null
            return whole
        }

        /** The server of an address, all of it that is ever shown. */
        fun host(address: String): String = runCatching { URI(address).host }.getOrNull()?.removePrefix("www.") ?: "The server"

        private fun hash(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).take(12).joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }
}

/** What the dialog that subscribes to a calendar holds: the [address], and what went wrong with it. */
class CalendarSubscribing internal constructor(address: String) : Entity() {
    var address: String by state(address)
    var problem: String? by state(null)
        internal set

    /** Whether the calendar is being fetched. */
    var busy: Boolean by state(false)
        internal set
}
