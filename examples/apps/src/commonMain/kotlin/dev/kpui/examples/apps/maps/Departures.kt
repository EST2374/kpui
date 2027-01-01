package dev.kpui.examples.apps.maps

import dev.kpui.Color
import dev.kpui.Entity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.max

/**
 * One line leaving a stop: at [time], which is [scheduled] unless live data ([realTime]) says
 * otherwise, towards [headsign] from [track], where the timetable names one. [stop] is the
 * stop's own name in the timetable: a square has more than one.
 */
class Departure(
    val mode: LegMode,
    val line: String?,
    val headsign: String,
    val stop: String,
    val time: Long,
    val scheduled: Long = time,
    val track: String? = null,
    val realTime: Boolean = false,
    val cancelled: Boolean = false,
    /** What the operator says about the line and the stop, at any time. */
    val alerts: List<ServiceAlert> = emptyList(),
    /** The server's name for the run of the vehicle on that day, to ask for its way ([RouteSource.trip]). */
    val trip: String? = null,
    /** The railway's number of the train, which tells two of the same line apart; `null` for what has none. */
    val number: String? = null,
    lineColor: Color? = null,
    lineText: Color? = null,
) {
    /** The colour of the line's badge: its own, or its kind's. */
    val color: Color = lineColor ?: mode.color

    /** The colour of type on [color]. */
    val textColor: Color = lineText ?: Color.White

    /** How late it leaves, in whole minutes; 0 when on time or early, or without live data. */
    val delayMinutes: Int get() = if (realTime) max(0L, (time - scheduled) / 60_000L).toInt() else 0
}

/**
 * What the operators say about [lines], of each its next departure: the notices of a stop that
 * are about the same lines stand together. [alerts] has those first that may change a ride.
 */
class StopNotices(val lines: List<Departure>, val alerts: List<ServiceAlert>)

/** What leaves a stop, soonest first; [later] is the server's cursor for the page after it. */
class DepartureBoard(val departures: List<Departure>, val later: String? = null)

/**
 * What leaves the stop that was tapped on the map (W8 in APPS-ROADMAP.md): the next lines with
 * the minutes until they go, on the stop's card. The timetable comes from [MapsModel.routes]
 * (Transitous unless the settings say otherwise), and only when the user asks: by opening a
 * stop, by "Refresh" and by "Later". In between, the minutes count down by the clock alone,
 * and what has left drops off the list. A tap on a departure asks for its way ([follow]).
 */
class Departures internal constructor(
    private val maps: MapsModel,
    private val clock: () -> Long,
    private val zone: ZoneId,
) : Entity() {
    /** The stop whose departures these are; `null` before the first. */
    var stop: MapPlace? by state(null)
        private set

    /** Whether an answer is on its way. */
    var loading: Boolean by state(false)
        private set

    /** Why there is nothing to show, or nothing newer, in words. */
    var note: String? by state(null)
        private set

    /** When the list was asked for. */
    var askedAt: Long by state(0L)
        private set

    /** Whether the notices about the lines are listed, and which of them in full, by their titles. */
    var noticesOpen: Boolean by state(false)
        private set
    var openedNotices: Set<String> by state(emptySet())
        private set

    /** The departure whose way the card and the map show instead of the list; `null` for the list. */
    var followed: Departure? by state(null)
        private set

    /** Whether the way of [followed] is on its way, and why there is none, or no newer one. */
    var wayLoading: Boolean by state(false)
        private set
    var wayNote: String? by state(null)
        private set

    /** Whether the stops before this one are listed as well. */
    var earlierOpen: Boolean by state(false)
        private set

    private var run: LineRun? by state(null)
    private var following: Job? = null

    /** The run of [followed], for as long as its stop is on the card. */
    val way: LineRun? get() = run.takeIf { followed != null && maps.place == stop }

    private var all: List<Departure> by state(emptyList())
    private var later: String? by state(null)

    // The clock the minutes are counted by, moved on while a stop is shown.
    private var now: Long by state(0L)
    private var asking: Job? = null
    private var ticking: Job? = null

    /** The departures still to come. */
    val coming: List<Departure> get() = all.filter { it.time > now - GONE_MILLIS }

    /** What the operators say about the departures still to come, at the time they leave. */
    val notices: List<StopNotices>
        get() {
            val about = LinkedHashMap<String, Pair<ServiceAlert, LinkedHashMap<String, Departure>>>()
            for (departure in coming) {
                for (alert in departure.alerts) {
                    if (!alert.during(departure.time, departure.time)) continue
                    about.getOrPut(alert.title) { alert to LinkedHashMap() }.second.getOrPut("${departure.mode} ${departure.line}") { departure }
                }
            }
            return about.values.groupBy { it.second.keys }.values
                .map { same -> StopNotices(same[0].second.values.toList(), same.map { it.first }.sortedBy { it.quiet }) }
                .sortedBy { it.alerts[0].quiet }
        }

    /** Lists the notices, or puts them back behind their one line. */
    fun toggleNotices() {
        noticesOpen = !noticesOpen
    }

    /** Shows or hides the whole of [alert]. */
    fun toggleNotice(alert: ServiceAlert) {
        openedNotices = if (alert.title in openedNotices) openedNotices - alert.title else openedNotices + alert.title
    }

    /** Whether there is a page of later departures to ask for. */
    val hasLater: Boolean get() = later != null

    /** From when on the list is, when that is later than now: the time a route is at the stop; `null` for now. */
    var from: Long? by state(null)
        private set

    /** Shows what leaves [place], a stop, from [time] on, or from now when that has passed. */
    internal fun open(place: MapPlace, time: Long = 0L) {
        val from = time.takeIf { it > clock() }
        if (stop != place || from != this.from) {
            all = emptyList()
            later = null
            note = null
            noticesOpen = false
            openedNotices = emptySet()
        }
        list()
        this.from = from
        stop = place
        load(null)
        tick()
    }

    /** Asks again: what has left goes, and live data is as it is now. With a way shown, that is asked for. */
    fun refresh() {
        val departure = followed
        if (departure == null) load(null) else ask(departure)
    }

    /**
     * Shows the way of [departure]: its stops on the card, and on the map the line, moved so
     * that all of the way still ahead is in sight. Nothing happens for one whose run the server
     * did not name.
     */
    fun follow(departure: Departure) {
        if (departure.trip == null || stop == null) return
        run = null
        earlierOpen = false
        followed = departure
        ask(departure)
    }

    /** Back to the list, and the map to where it was; whether there was a way shown. */
    fun unfollow(): Boolean {
        if (followed == null || maps.place != stop) return false
        val moved = run != null
        list()
        if (moved) maps.leaveWay()
        return true
    }

    /** Lists the stops before this one, or hides them. */
    fun toggleEarlier() {
        earlierOpen = !earlierOpen
    }

    private fun list() {
        following?.cancel()
        following = null
        followed = null
        run = null
        wayLoading = false
        wayNote = null
    }

    private fun ask(departure: Departure) {
        val place = stop ?: return
        val source = maps.routes ?: return
        val trip = departure.trip ?: return
        following?.cancel()
        wayLoading = true
        wayNote = null
        following = launch {
            try {
                val leg = source.trip(trip)
                if (leg == null) {
                    wayNote = "The timetable does not say which way this one goes."
                } else {
                    val first = run == null
                    val found = LineRun(leg, departure, place.point)
                    run = found
                    // Only once: asked again, the map stays where the user has moved it.
                    if (first && way != null) maps.showWay(found.ahead)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: RouteException) {
                wayNote = e.message
            } catch (e: IOException) {
                wayNote = "The timetable did not answer. Is there a connection?"
            }
            wayLoading = false
        }
    }

    /** Asks for the departures after the last one listed. */
    fun more() {
        later?.let(::load)
    }

    private fun load(cursor: String?) {
        val place = stop ?: return
        val source = maps.routes ?: return
        asking?.cancel()
        now = clock()
        loading = true
        note = null
        asking = launch {
            try {
                val board = source.departures(place.point, maxOf(clock(), from ?: 0L), cursor)
                all = if (cursor == null) board.departures else (all + board.departures).sortedBy { it.time }
                later = board.later
                if (cursor == null) askedAt = clock()
                if (coming.isEmpty()) note = "No departures from here in the timetables."
            } catch (e: CancellationException) {
                throw e
            } catch (e: RouteException) {
                note = e.message
            } catch (e: IOException) {
                note = "The timetable did not answer. Is there a connection?"
            }
            loading = false
        }
    }

    // Counts the minutes while the stop is on its card, and ends by itself when it is not.
    private fun tick() {
        ticking?.cancel()
        ticking = launch {
            while (maps.place == stop) {
                delay(TICK_MILLIS)
                now = clock()
            }
            ticking = null
        }
    }

    /** The app came back on screen. */
    internal fun resume() {
        if (stop == null || maps.place != stop) return
        now = clock()
        tick()
    }

    /** Nobody looks: nothing counts. */
    internal fun pause() {
        ticking?.cancel()
        ticking = null
    }

    /** When [departure] leaves, as a board says it: "now", "4 min", from an hour on "14:05". */
    fun whenText(departure: Departure): String {
        val minutes = Math.floorDiv(departure.time - now, 60_000L)
        return when {
            minutes < 1 -> "now"
            minutes < 60 -> "$minutes min"
            else -> clockTime(departure.time)
        }
    }

    /** [millis] on the clock: "14:05". */
    fun clockTime(millis: Long): String = TIME.format(Instant.ofEpochMilli(millis).atZone(zone))

    companion object {
        /** How far around the tapped point the lines' own stops are looked for, in metres: a stop has one in each direction. */
        const val RADIUS_METRES = 150

        /** How many departures one page asks for. */
        const val PAGE = 24

        private const val TICK_MILLIS = 10_000L

        // A line stays on the board while its doors may still be open.
        private const val GONE_MILLIS = 30_000L
        private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    }
}
