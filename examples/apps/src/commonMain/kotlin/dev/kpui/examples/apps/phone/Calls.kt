package dev.kpui.examples.apps.phone

import dev.kpui.Entity
import dev.kpui.Subscription
import dev.kpui.examples.apps.Dates
import dev.kpui.examples.apps.SampleDates
import dev.kpui.examples.apps.contacts.PhoneNumbers
import dev.kpui.examples.apps.contacts.SampleContacts

/** Which way a call went, as the phone's call log keeps it. */
enum class CallType {
    Incoming, Outgoing, Missed, Rejected, Blocked, Voicemail;

    /** Whether the call did not reach the user: shown in red. */
    val missed: Boolean get() = this == Missed || this == Rejected || this == Blocked
}

/**
 * One call of the phone's log. [number] is empty when the caller hid it. [name] is the
 * contact's, when the number belongs to one.
 */
data class CallEntry(
    val id: Long,
    val number: String,
    val type: CallType,
    /** When it started, in milliseconds since 1970 (UTC). */
    val at: Long,
    val seconds: Int = 0,
    val name: String? = null,
)

/**
 * Where the phone app finds the calls (APPS-ROADMAP.md, T2). On Android it reads
 * `CallLog.Calls`; the desktop, the tests and the screenshots use [SampleCalls].
 */
interface CallSource {
    /** The latest calls, newest first. */
    suspend fun calls(): List<CallEntry>

    /** Calls [onChange] when a call was added to the log or removed from it. */
    fun observe(onChange: () -> Unit): Subscription = Subscription {}
}

/**
 * Calls one after another from the same number, of the same kind, on the same day: one row of
 * the log, as phones show them ("Anna Berg (3)"). [calls] are newest first.
 */
class CallGroup(val calls: List<CallEntry>) {
    init {
        require(calls.isNotEmpty())
    }

    val latest: CallEntry get() = calls.first()

    /** Stays the same while newer calls are added above it. */
    val key: String get() = "calls-${calls.last().id}"
}

/**
 * [calls] (newest first) grouped as the log shows them: each run of calls from the same number,
 * of the same kind and on the same local day becomes one [CallGroup].
 */
fun groupCalls(calls: List<CallEntry>, dates: Dates): List<CallGroup> {
    val groups = ArrayList<CallGroup>()
    var run = ArrayList<CallEntry>()
    for (call in calls) {
        val previous = run.lastOrNull()
        val same = previous != null &&
            previous.type == call.type &&
            dates.day(previous.at) == dates.day(call.at) &&
            PhoneNumbers.digits(previous.number) == PhoneNumbers.digits(call.number)
        if (!same && run.isNotEmpty()) {
            groups += CallGroup(run)
            run = ArrayList()
        }
        run += call
    }
    if (run.isNotEmpty()) groups += CallGroup(run)
    return groups
}

/** How long a call took: "45 s", "3 min 20 s", "1 h 5 min". */
fun callDuration(seconds: Int): String = when {
    seconds < 60 -> "$seconds s"
    seconds < 3600 -> "${seconds / 60} min" + if (seconds % 60 == 0) "" else " ${seconds % 60} s"
    else -> "${seconds / 3600} h" + if (seconds % 3600 / 60 == 0) "" else " ${seconds % 3600 / 60} min"
}

/**
 * The call log an app shows, kept as state and loaded again when a call comes in. [start] it
 * once the app may read it.
 */
class CallsModel(private val source: CallSource, val dates: Dates) : Entity() {
    var calls: List<CallEntry> by state(emptyList())
        private set

    var loaded: Boolean by state(false)
        private set

    /** The [CallGroup.key] of the row that is open, showing each call and the buttons. */
    var open: String? by state(null)

    /** Whether the log shows only the calls that did not reach the user. */
    var missedOnly: Boolean by state(false)

    /**
     * What the log is searched for: words of a caller's name in any order, or digits of a
     * number. Empty shows every call.
     */
    var query: String by state("")

    private var watching: Subscription? = null

    /** The calls that [missedOnly] and [query] let through, newest first. */
    val shown: List<CallEntry> get() {
        val words = query.trim().lowercase().split(' ').filter { it.isNotEmpty() }
        if (!missedOnly && words.isEmpty()) return calls
        return calls.filter { call -> (!missedOnly || call.type.missed) && words.all { matches(call, it) } }
    }

    /**
     * The rows of the log. Calls that a filter leaves next to each other are one row, as they
     * would be had nothing been between them.
     */
    val groups: List<CallGroup> get() = groupCalls(shown, dates)

    // A word is found in the caller's name, or as digits in the number: "0650" finds
    // "+43 650 ..." too, since the zero only stands for the country.
    private fun matches(call: CallEntry, word: String): Boolean {
        if (call.name?.lowercase()?.contains(word) == true) return true
        if (word.any { !it.isDigit() && it !in "+-/()" }) return false
        val digits = word.filter { it.isDigit() }
        if (digits.isEmpty()) return false
        val number = call.number.filter { it.isDigit() }
        return number.contains(digits) || (digits.length > 1 && digits[0] == '0' && number.contains(digits.drop(1)))
    }

    /** Loads the calls and follows the log; calling it again only loads again. */
    fun start() {
        if (watching == null) watching = own(source.observe { load() })
        load()
    }

    /** Opens the row [key], or closes it when it is open. */
    fun toggle(key: String) {
        open = if (open == key) null else key
    }

    /** What the log calls [day]: "Today", "Yesterday" or its name. */
    fun dayLabel(day: Long): String {
        val today = dates.day(dates.now())
        return when (day) {
            today -> "Today"
            today - 1 -> "Yesterday"
            else -> dates.dayName(day)
        }
    }

    private fun load() {
        launch {
            calls = source.calls()
            loaded = true
        }
    }
}

/** Made-up calls of the last days, from the [SampleContacts] and two strangers. */
class SampleCalls(now: Long = SampleDates.DEC_6_2026_NOON) : CallSource {
    private var listeners = emptyList<() -> Unit>()
    private var current: List<CallEntry>

    init {
        val hour = 3_600_000L
        val minute = 60_000L
        fun name(number: String) = SampleContacts.defaults.firstOrNull { c -> c.numbers.any { PhoneNumbers.same(it.number, number) } }?.name
        fun call(id: Long, number: String, type: CallType, ago: Long, seconds: Int = 0) =
            CallEntry(id, number, type, now - ago, seconds, name(number))
        current = listOf(
            call(12, "+49 151 23456789", CallType.Missed, 25 * minute),
            call(11, "+49 151 23456789", CallType.Missed, 40 * minute),
            call(10, "0170 9876543", CallType.Outgoing, 2 * hour, 312),
            call(9, "0221 4455667", CallType.Incoming, 3 * hour + 10 * minute, 48),
            call(8, "+49 160 5550123", CallType.Incoming, 22 * hour, 1260),
            call(7, "", CallType.Rejected, 26 * hour),
            call(6, "+49 160 5550123", CallType.Outgoing, 28 * hour, 95),
            call(5, "089 7654321", CallType.Outgoing, 50 * hour, 4020),
            call(4, "+39 347 1234567", CallType.Incoming, 74 * hour, 610),
            call(3, "+39 347 1234567", CallType.Missed, 75 * hour),
            call(2, "0176 44455566", CallType.Outgoing, 98 * hour, 30),
            call(1, "0176 44455566", CallType.Outgoing, 98 * hour + 5 * minute, 0),
        )
    }

    override suspend fun calls(): List<CallEntry> = current.sortedByDescending { it.at }

    override fun observe(onChange: () -> Unit): Subscription {
        listeners = listeners + onChange
        return Subscription { listeners = listeners - onChange }
    }

    /** Adds [call] to the log, as a call coming in would, and tells the observers. */
    fun add(call: CallEntry) {
        current = current + call
        for (listener in listeners) listener()
    }
}
