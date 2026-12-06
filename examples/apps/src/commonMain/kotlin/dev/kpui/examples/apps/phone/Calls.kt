package dev.kpui.examples.apps.phone

import dev.kpui.Entity
import dev.kpui.Subscription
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
 * The phone's clock and calendar, which common code has no library for: days in the phone's
 * time zone and their names. Android asks `java.util.Calendar` and the system's time format.
 */
interface Dates {
    /** Milliseconds since 1970 (UTC). */
    fun now(): Long

    /** The local day [millis] falls on, counted from 1 January 1970. */
    fun day(millis: Long): Long

    /** [day] written out: "Friday, 4 December". */
    fun dayName(day: Long): String

    /** The local time of [millis]: "19:02", or "7:02 PM" where the phone says so. */
    fun time(millis: Long): String
}

/** [Dates] in UTC with a 24-hour clock, standing still at [now]: the desktop and the tests. */
class SampleDates(private val now: Long = DEC_6_2026_NOON) : Dates {
    override fun now(): Long = now

    override fun day(millis: Long): Long = floorDiv(millis, DAY)

    override fun dayName(day: Long): String {
        // Howard Hinnant's civil_from_days: the year, month and day of a day number.
        val z = day + 719_468
        val era = floorDiv(z, 146_097)
        val doe = z - era * 146_097
        val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = if (mp < 10) mp + 3 else mp - 9
        // 1 January 1970 was a Thursday.
        val weekday = weekdays[((day % 7 + 7 + 3) % 7).toInt()]
        return "$weekday, $d ${months[(m - 1).toInt()]}"
    }

    override fun time(millis: Long): String {
        val minutes = floorDiv(millis, 60_000) % (24 * 60)
        val h = minutes / 60
        val m = minutes % 60
        return "$h:${if (m < 10) "0" else ""}$m"
    }

    companion object {
        const val DAY = 86_400_000L

        /** Sunday, 6 December 2026, 12:00 UTC. */
        const val DEC_6_2026_NOON = 1_796_558_400_000L

        private val weekdays = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
        private val months = listOf(
            "January", "February", "March", "April", "May", "June", "July", "August", "September",
            "October", "November", "December",
        )

        private fun floorDiv(a: Long, b: Long): Long = (a / b) - if ((a % b != 0L) && ((a < 0) != (b < 0))) 1 else 0
    }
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

    private var watching: Subscription? = null

    /** The rows of the log. */
    val groups: List<CallGroup> get() = groupCalls(calls, dates)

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
