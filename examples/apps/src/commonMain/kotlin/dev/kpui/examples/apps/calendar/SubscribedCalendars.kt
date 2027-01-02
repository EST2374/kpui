package dev.kpui.examples.apps.calendar

import dev.kpui.Subscription
import dev.kpui.examples.apps.sync.FolderStore
import dev.kpui.examples.platform.Folder
import dev.kpui.examples.platform.HttpAnswer
import dev.kpui.examples.platform.IOException
import dev.kpui.examples.platform.Zone
import dev.kpui.examples.platform.httpGet
import dev.kpui.examples.platform.name
import dev.kpui.examples.platform.readText
import dev.kpui.examples.platform.sha256
import dev.kpui.examples.platform.systemClock
import dev.kpui.examples.platform.systemZone
import dev.kpui.examples.platform.waitingDispatcher
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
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

/**
 * [CalendarFetch] the way every system asks a server ([httpGet]): only at a protected address, and a
 * server sends on only to another such. A program without a JVM fetches with it; the JVM's desktop
 * and Android keep their own (`UrlCalendarFetch`). [ask] is the request itself, which the tests
 * answer in a server's place.
 */
class WebCalendarFetch(
    private val ask: suspend (address: String, headers: Map<String, String>) -> HttpAnswer = { address, headers ->
        httpGet(address, CALENDAR_AGENT, headers, 30.seconds, CalendarFile.MOST_BYTES)
    },
) : CalendarFetch {
    override suspend fun get(address: String, mark: String?): FetchedCalendar {
        // Said here and not by the request, whose words would name the address: it may be the key to a private calendar.
        if (!address.startsWith("https://")) throw IOException("not a protected address")
        val headers = LinkedHashMap<String, String>()
        headers["Accept"] = "text/calendar, */*;q=0.5"
        if (mark != null) headers["If-None-Match"] = mark
        val answer = ask(address, headers)
        if (answer.status == 304) return FetchedCalendar(null, mark)
        if (answer.status !in 200..299) throw IOException("the server answered ${answer.status}")
        if (answer.body.size > CalendarFile.MOST_BYTES) throw IOException("too large for a calendar")
        return FetchedCalendar(answer.body, answer.headers["etag"])
    }
}

// Who asks, as the JVM's fetch says it too.
private const val CALENDAR_AGENT = "kpui-calendar/1"

/**
 * Calendars that others publish at an address on the web (APPS-ROADMAP.md, W12): a school's
 * timetable, public holidays, the days the bins are emptied. They only show; the last state of
 * each is kept in [folder], so they show without a connection too, and [refresh] fetches what is
 * new. In the folder each has one of its own with the file `calendar.ics`, and beside it its
 * address, name and colour.
 *
 * An address may itself be the key to a private calendar (Google's "secret address" is), so it
 * never appears in a message, only its server does. The calls are the UI thread's.
 *
 * The folder is the same on every system, so the JVM's desktop app and the program without one
 * show the same calendars of it.
 */
class SubscribedCalendars(
    private val folder: Folder,
    private val fetch: CalendarFetch = WebCalendarFetch(),
    private val zone: () -> Zone = ::systemZone,
    private val now: () -> Long = systemClock::now,
    private val io: CoroutineDispatcher = waitingDispatcher,
) : CalendarSubscriptions {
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
    override val any: Boolean get() = if (read) kept.isNotEmpty() else folder.list()?.any { !it.name.startsWith(".") } == true

    private suspend fun load() = reading.withLock {
        val zone = zone()
        if (read && zone.name == readZone) return@withLock
        val before = kept
        val found = withContext(io) {
            if (read) {
                // On a journey: the same events by another clock.
                before.values.map { it.copy(items = items(it.text, zone).orEmpty()) }
            } else {
                folder.list().orEmpty().filter { it.isFolder && !it.name.startsWith(".") }.map { it.name }.sorted().mapNotNull { dir ->
                    try {
                        val text = folder.readText("$dir/$FILE")
                        val address = folder.readText("$dir/$ADDRESS").trim()
                        Kept(
                            dir, address, line(dir, NAME) ?: host(address), FolderStore.color(line(dir, COLOR)) ?: StoredCalendars.colorFor(dir),
                            line(dir, MARK), folder.entry("$dir/$FILE")?.modified ?: 0L, text, items(text, zone).orEmpty(), leads = leads(dir),
                        )
                    } catch (e: IOException) {
                        // Half made when the app went away: it is not there.
                        null
                    }
                }
            }
        }
        kept = found.associateBy { it.key }
        readZone = zone.name
        read = true
    }

    // What the file [name] of the calendar [dir] says, for one that is there and says something.
    private fun line(dir: String, name: String): String? =
        if (folder.entry("$dir/$name")?.isFolder == false) folder.readText("$dir/$name").trim().ifEmpty { null } else null

    // A line for the events with a time and one for whole days, each empty where nothing reminds.
    private fun leads(dir: String): CalendarLeads {
        val lines = if (folder.entry("$dir/$LEADS")?.isFolder == false) folder.readText("$dir/$LEADS").lines() else emptyList()
        return CalendarLeads(lines.getOrNull(0)?.trim()?.toIntOrNull(), lines.getOrNull(1)?.trim()?.toIntOrNull())
    }

    private fun items(text: String, zone: Zone): Map<String, IcalItem>? = CalendarFile.items(text, zone)?.associateBy { hash(it.uid.orEmpty()) }

    private fun write(path: String, text: String) = folder.write(path, text.encodeToByteArray())

    // The calendar's folder with the files in it. No deeper: nothing here puts a folder into it, and a
    // link somebody laid there is taken away itself, not what it leads to.
    private fun remove(key: String) {
        for (entry in folder.list(key).orEmpty()) folder.delete("$key/${entry.name}")
        folder.delete(key)
    }

    // -----------------------------------------------------------------------------------------
    // Subscribing
    // -----------------------------------------------------------------------------------------

    override suspend fun subscribe(address: String): String {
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
                write("$key/$ADDRESS", url)
                write("$key/$NAME", name)
                write("$key/$COLOR", FolderStore.hex(color))
                write(made)
            } catch (e: IOException) {
                remove(key)
                throw IOException("The calendar could not be saved.", e)
            }
        }
        kept = kept + (key to made)
        changed()
        return key
    }

    // The folder writes it beside its place and moves it there, so that a crash leaves the old one whole.
    // The file's own time is when it was fetched.
    private fun write(calendar: Kept) {
        folder.write("${calendar.key}/$FILE", calendar.text.encodeToByteArray(), calendar.at)
        if (calendar.mark == null) folder.delete("${calendar.key}/$MARK") else write("${calendar.key}/$MARK", calendar.mark)
    }

    /** Whether any of them reminds of its events. */
    suspend fun reminds(): Boolean {
        load()
        return kept.values.any { it.leads.any }
    }

    override suspend fun remind(id: String, leads: CalendarLeads): Boolean {
        load()
        val old = kept[id] ?: return false
        if (old.leads == leads) return true
        val written = withContext(io) {
            try {
                write("$id/$LEADS", "${leads.timed ?: ""}\n${leads.wholeDays ?: ""}\n")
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

    override suspend fun refresh(age: Long) {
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
            withContext(io) { remove(was.key) }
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
                write("$id/$NAME", name)
                write("$id/$COLOR", FolderStore.hex(color))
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
        withContext(io) { remove(id) }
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
            val host = server(whole) ?: return null
            if ('.' !in host && host != "localhost") return null
            return whole
        }

        /** The server of an address, all of it that is ever shown. */
        fun host(address: String): String = server(address)?.removePrefix("www.") ?: "The server"

        /**
         * The server's name in the web address [address], and `null` for what is none: another kind of
         * address, one with a blank or another sign no address has, and a name no server has. It is as
         * strict as Java's `URI`, which read the addresses before and still fetches them on the JVM.
         */
        private fun server(address: String): String? {
            val rest = when {
                address.startsWith("https://") -> address.substring(8)
                address.startsWith("http://") -> address.substring(7)
                else -> return null
            }
            for ((at, char) in rest.withIndex()) {
                val fits = when {
                    char == '%' -> rest.getOrNull(at + 1)?.isHex() == true && rest.getOrNull(at + 2)?.isHex() == true
                    char.code < 0x80 -> char.isPlain() || char in "-._~:/?#@!$&'()*+,;="
                    else -> !char.isISOControl() && !char.isWhitespace()
                }
                if (!fits) return null
            }
            // Only the first `#` begins what the page itself is to show; Java's reader takes no second one.
            if (rest.count { it == '#' } > 1) return null
            val authority = rest.substring(0, rest.indexOfAny(charArrayOf('/', '?', '#')).let { if (it < 0) rest.length else it })
            // What stands before an `@` is a name for the server and no server; two of them are no address.
            if (authority.count { it == '@' } > 1) return null
            val server = authority.substringAfter('@')
            val name = server.substringBefore(':')
            if (!server.substringAfter(':', "").all { it in '0'..'9' }) return null
            val labels = name.removeSuffix(".").split('.')
            if (labels.any { label -> label.isEmpty() || !label.all { it.isPlain() || it == '-' } || label.first() == '-' || label.last() == '-' }) return null
            // The last part of a name begins with a letter, unless the whole is the four numbers of a machine.
            val numbers = labels.size == 4 && !name.endsWith('.') && labels.all { label -> label.length <= 3 && label.all { it in '0'..'9' } && label.toInt() <= 255 }
            if (!numbers && labels.size > 1 && labels.last().first() in '0'..'9') return null
            return name
        }

        private fun Char.isPlain(): Boolean = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'

        private fun Char.isHex(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

        // The first twelve bytes of the SHA-256, which is what the folders made on the JVM are named by.
        private fun hash(text: String): String =
            sha256(text.encodeToByteArray()).take(12).joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }
}
