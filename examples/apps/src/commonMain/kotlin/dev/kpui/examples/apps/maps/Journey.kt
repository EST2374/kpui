package dev.kpui.examples.apps.maps

import dev.kpui.Color
import dev.kpui.Entity
import dev.kpui.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import java.io.IOException
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A route being travelled: "Start" on a route's details (W8 in APPS-ROADMAP.md). The map
 * follows the phone, close in, and a card says what to do now: walk to a stop, ride a line
 * towards its end and get off at a stop, how many stops are left, when the next line leaves
 * and how late it is. The journey moves on to the next leg by itself once the phone is at the
 * end of the one it is on ([moved]), or with [next] by hand; [end] leaves it. A sheet below
 * says where on the route the traveller is ([place]) and what is still ahead ([sheetOpen]).
 * Back leads to the routes there are to choose from and keeps the journey at hand ([leave],
 * [goOn]). The screen stays on while its panels show ([keepScreenOn]).
 *
 * While a line ahead has live data, the route is asked for again with the question it came
 * from, so that its delays stay current: once a minute ([REFRESH_MILLIS]) when a departure or
 * the stop to get off at is near, down to every five minutes ([REFRESH_REST]) while there is
 * nothing to catch for long, since each request wakes the phone's radio for many seconds. They
 * go through [Transitous]'s memory and its second between requests, as its usage policy asks;
 * a route without live data is never asked for again, nor is any while the app is not on
 * screen ([pause]), unless the platform shows the journey there ([MapsPlatform.accompany],
 * [glance]). When the route server no longer offers the connection, the runs of the lines
 * ahead are asked for one by one: one of them was cancelled, say, or a change can not be made any
 * more. [trouble] says so, and [replan] looks for another way from where the traveller is.
 *
 * A journey outlasts the app: the route and how far the traveller is along it are written to
 * the settings as they change ([SavedJourney]), and a new [MapsModel] takes the journey up
 * again ([restore]) until [end] is pressed, the journey has arrived, or it is [forgotten].
 * Android ends an app nobody looks at whenever it needs the memory, which on a journey is the
 * moment the ticket app or a message was opened.
 */
class Journey internal constructor(
    private val maps: MapsModel,
    private val clock: () -> Long,
    private val settings: SettingsStore = SettingsStore.inMemory(),
) : Entity() {
    /** The route travelled; `null` while there is no journey. */
    var route: Itinerary? by state(null)
        private set

    /** The leg the traveller is on, as an index into [route]'s legs. */
    var leg: Int by state(0)
        private set

    /** Whether the end of the last leg was reached. */
    var arrived: Boolean by state(false)
        private set

    /** The name of where the route ends, as the directions' field has it. */
    var destination: String by state("")
        private set

    /** Whether the sheet with the route's steps is up; down, only the arrival and the buttons show. */
    var sheetOpen: Boolean by state(true)
        private set

    /** Whether the sheet lists the steps already done as well. */
    var showsDone: Boolean by state(false)
        private set

    /** Where on the route the traveller is; `null` without a journey. Changes only when the words for it do. */
    var place: JourneyPlace? by state(null)
        private set

    /** Why the journey will not go as planned; `null` while it does, as far as anybody knows. */
    var trouble: JourneyTrouble? by state(null)
        private set

    /** What to do now in the few words there is room for outside the app; `null` without a journey. */
    var glance: JourneyGlance? by state(null)
        private set

    /**
     * Whether the next stop is the one to get off at, and near enough to get up for. Once true
     * it stays so until the next step.
     */
    var getsOff: Boolean by state(false)
        private set

    // A later connection took the place of one that was missed: said until the next step.
    private var switched: JourneyTrouble? = null

    /** The journey that back has left for the list of routes, to be taken up again with [goOn]. */
    var left: LeftJourney? by state(null)
        private set

    // The stops of the current ride the phone has been at, counted from the first one after
    // where it got on; never fewer than before, so that a stop passed stays passed.
    private var atStop: Int by state(0)

    // The minute the card's times were worked out in: it moves once a minute, so that "12 min"
    // and the stops left by the timetable stay true without a fix.
    private var minute: Long by state(0L)

    private var question: RouteRequest? = null
    private var ticker: Job? = null
    private var lastRefresh = 0L
    private var ticked = 0L

    // When the phone last said where it is: underground it may not for a while.
    private var fixedAt = Long.MIN_VALUE

    /** Whether a route is being travelled. */
    val active: Boolean get() = route != null

    /** The leg the traveller is on; `null` without a journey. */
    val current: RouteLeg? get() = route?.legs?.getOrNull(leg)

    /** The legs in all. */
    val legs: Int get() = route?.legs?.size ?: 0

    /**
     * Starts travelling [route], which ends at [destination]; [question] is what the route was
     * found with, to ask for its live data again.
     */
    fun start(route: Itinerary, destination: String, question: RouteRequest?) {
        begin(LeftJourney(route, destination, question, 0, 0))
    }

    private fun begin(journey: LeftJourney) {
        route = journey.route
        destination = journey.destination
        question = journey.question
        leg = journey.leg
        atStop = journey.atStop
        arrived = false
        left = null
        switched = null
        getsOff = false
        sheetOpen = true
        showsDone = false
        cameOn = clock()
        nearest = Double.MAX_VALUE
        lastRefresh = clock()
        keepRoute()
        keepProgress()
        watch()
        look()
        maps.journeyStarted()
        // The phone may already be past the first leg's end: at the stop, say.
        maps.fix?.let(::moved)
    }

    /**
     * Back from the journey to the routes there are to choose from. The journey stops, and
     * [left] keeps it as it was: whoever pressed back by mistake goes on with it ([goOn]).
     */
    fun leave() {
        val route = route ?: return
        val kept = if (arrived) null else LeftJourney(route, destination, question, leg, atStop)
        end()
        left = kept
        maps.directions.choices()
    }

    /**
     * Looks for another way to the destination, from where the traveller is now; aboard a line,
     * from the next stop at the time it gets there, so that staying on is among the ways. The
     * routes are listed to choose from, and the journey is kept as [leave] keeps it.
     */
    fun replan() {
        val route = route ?: return
        val current = current ?: return
        val aboard = place?.aboard == true && !current.cancelled
        val stop = when {
            aboard -> current.stops.getOrNull(passed(current)) ?: current.to
            maps.fix != null -> null
            // Nobody knows where the traveller is: by the journey, at the start of this step.
            else -> current.from
        }
        val time = if (aboard) stop?.arrival ?: stop?.departure ?: current.end else null
        val kept = LeftJourney(route, destination, question, leg, atStop)
        end()
        left = kept
        maps.directions.replan(stop?.let { MapPlace(it.name, "", it.point, kind = PlaceKind.Stop) }, time)
    }

    /** Takes up the journey that [leave] left, where it was. */
    fun goOn() {
        val kept = left ?: return
        maps.directions.show(kept)
        begin(kept)
    }

    /** Lets go of the journey that was [left]: the directions close, or another one starts. */
    internal fun forgetLeft() {
        left = null
    }

    /** Raises the sheet with the route's steps. */
    fun raise() {
        sheetOpen = true
    }

    /** Lowers it to the arrival and the buttons, so that the map shows past it. */
    fun lower() {
        sheetOpen = false
    }

    /** Shows or hides the steps already done. */
    fun toggleDone() {
        showsDone = !showsDone
    }

    /**
     * Takes up the journey the settings keep, if any: the one that was on when the app was
     * closed or ended by the system. One that has arrived or is [forgotten] is let go instead.
     */
    internal fun restore() {
        val saved = settings[ROUTE]?.let(SavedJourney::read)
        val progress = settings[PROGRESS]?.split('\t').orEmpty()
        if (saved == null || progress.getOrNull(2) == "1" || forgotten(saved.route)) {
            forget()
            return
        }
        route = saved.route
        destination = saved.destination
        question = saved.question
        leg = (progress.getOrNull(0)?.toIntOrNull() ?: 0).coerceIn(0, saved.route.legs.size - 1)
        atStop = (progress.getOrNull(1)?.toIntOrNull() ?: 0).coerceAtLeast(0)
        arrived = false
        // What was kept is as old as the app was closed: a route with live data is asked for
        // again at the first tick.
        lastRefresh = clock() - REFRESH_MILLIS
        maps.directions.restore(saved)
        watch()
        look()
        maps.journeyRestored()
    }

    // When the traveller last came further, and how close the phone was to the leg's end then.
    private var cameOn = 0L
    private var nearest = Double.MAX_VALUE

    /**
     * Whether [route] should have arrived long ago and nobody has come any further on it since:
     * whoever travelled got off somewhere else, or never left. How long depends on the way, as
     * a delay does: as long again as the route takes, but [KEEP_LEAST] at least and
     * [KEEP_MILLIS] at most.
     */
    private fun forgotten(route: Itinerary): Boolean =
        clock() > max(route.end, cameOn) + (route.end - route.start).coerceIn(KEEP_LEAST, KEEP_MILLIS)

    private fun watch() {
        ticked = clock()
        minute = ticked / 60_000L
        ticker?.cancel()
        ticker = launch {
            while (true) {
                delay(TICK_MILLIS)
                tick()
            }
        }
    }

    /** The app left the screen: nobody reads the card, and nothing is asked for it. */
    internal fun pause() {
        ticker?.cancel()
        ticker = null
    }

    /** The app is on screen again: the card's times are brought up to date at once. */
    internal fun resume() {
        val route = route ?: return
        if (!arrived && forgotten(route)) return end()
        if (ticker == null) {
            watch()
            launch { tick() }
        } else {
            beat()
        }
    }

    private fun keepRoute() {
        val route = route ?: return
        settings[ROUTE] = SavedJourney(route, destination, question, maps.directions.from, maps.directions.to).write()
    }

    private fun keepProgress() {
        settings[PROGRESS] = "$leg\t$atStop\t${if (arrived) 1 else 0}"
    }

    private fun forget() {
        settings.remove(ROUTE)
        settings.remove(PROGRESS)
    }

    /** Leaves the journey; the route's details show again. */
    fun end() {
        if (route == null) return
        ticker?.cancel()
        ticker = null
        route = null
        arrived = false
        question = null
        place = null
        trouble = null
        switched = null
        getsOff = false
        glance = null
        forget()
        maps.accompany()
        maps.journeyEnded()
    }

    /** On to the next leg by hand; after the last one, the journey has arrived. */
    fun next() {
        if (route == null || arrived) return
        advance()
        look()
        maps.journeyMoved()
    }

    /**
     * The phone is at [fix]: the stops of a ride it passed count as passed, and at the end of
     * a leg the journey moves on to the next one (more than one, where a change of platform
     * is no way at all).
     */
    internal fun moved(fix: MapFix) {
        fixedAt = clock()
        val route = route ?: return
        if (arrived) return
        // Out of the way for a while is still on the way, once it comes closer again.
        val away = fix.point.metresTo(route.legs[leg].to.point)
        if (away < nearest - CLOSER) {
            nearest = away
            cameOn = clock()
        }
        var moved = false
        while (!arrived) {
            val now = route.legs[leg]
            if (now.mode.transit) passStops(now, fix)
            if (fix.point.metresTo(now.to.point) > reach(now, fix)) break
            advance()
            moved = true
        }
        look()
        if (moved) maps.journeyMoved()
    }

    private fun advance() {
        val route = route ?: return
        cameOn = clock()
        nearest = Double.MAX_VALUE
        if (leg >= route.legs.size - 1) {
            arrived = true
        } else {
            leg++
            atStop = 0
            showsDone = false
            switched = null
            getsOff = false
        }
        keepProgress()
    }

    // How close to a leg's end counts as there: a stop is a platform's length, and the phone's
    // own doubt is added up to a point.
    private fun reach(leg: RouteLeg, fix: MapFix): Double =
        (if (leg.mode.transit) RIDE_REACH else WALK_REACH) + min(fix.accuracy.toDouble(), MAX_DOUBT)

    private fun passStops(ride: RouteLeg, fix: MapFix) {
        for ((index, stop) in ride.stops.withIndex()) {
            if (index + 1 > atStop && fix.point.metresTo(stop.point) <= RIDE_REACH + min(fix.accuracy.toDouble(), MAX_DOUBT)) {
                atStop = index + 1
                keepProgress()
            }
        }
    }

    private suspend fun tick() {
        ticked = clock()
        minute = ticked / 60_000L
        // Under somebody's eyes the journey stays until they end it. Unseen, a forgotten one
        // would ask the phone for its place until the battery is empty.
        if (!maps.seen && !arrived && route?.let(::forgotten) == true) return end()
        if (clock() - lastRefresh >= refreshEvery()) {
            lastRefresh = clock()
            refresh()
        }
        look()
        maps.pace()
    }

    // How long the live data of before is good enough: a fifth of the time to the nearest
    // moment that matters, a line that leaves or the stop where one gets off. One just past
    // counts like one to come: whoever still waits for a line then needs its delay most.
    private fun refreshEvery(): Long {
        val now = clock()
        var near = Long.MAX_VALUE
        for ((index, ride) in route?.legs.orEmpty().withIndex()) {
            if (index >= leg && ride.mode.transit) near = minOf(near, abs(ride.start - now), abs(ride.end - now))
        }
        return (near / 5).coerceIn(REFRESH_MILLIS, REFRESH_REST)
    }

    // The same question again, for the live data of the lines still ahead; the route found
    // takes the place of the one travelled when it is the same connection.
    private suspend fun refresh() {
        val travelled = route ?: return
        val question = question ?: return
        val source = maps.routes ?: return
        if (!travelled.realTime || travelled.legs.drop(leg).none { it.mode.transit }) return
        val plan = try {
            source.plan(question)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            return
        }
        val same = plan.transit.firstOrNull { sameConnection(it, travelled) }
        val current = same ?: inquire(source, travelled) ?: return
        if (route === travelled) {
            if (same != null) laterRide(travelled, same)?.let { switched = it }
            route = current
            keepRoute()
        }
    }

    // The connection is not among the ones the server offers now. That alone says nothing (a
    // better one may have pushed it off the list), so each line still ahead is asked for itself.
    private suspend fun inquire(source: RouteSource, travelled: Itinerary): Itinerary? {
        val rides = HashMap<Int, RouteLeg>()
        for ((index, ride) in travelled.legs.withIndex()) {
            val trip = ride.trip
            if (index < leg || trip == null) continue
            val run = try {
                source.trip(trip)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                null
            }
            run?.let(ride::updated)?.let { rides[index] = it }
        }
        return if (rides.isEmpty()) null else travelled.with(rides)
    }

    // The server put a later run of the same line where a change has become too short.
    private fun laterRide(before: Itinerary, after: Itinerary): JourneyTrouble? {
        for ((old, new) in before.legs.zip(after.legs).drop(leg)) {
            if (old.mode.transit && new.scheduledStart > old.scheduledStart) {
                val clock = maps.directions::clockTime
                return JourneyTrouble("${rideName(old)} at ${clock(old.scheduledStart)} cannot be reached any more: now the one at ${clock(new.start)}", ended = false)
            }
        }
        return null
    }

    // What the live data, the clock and the phone's place say against the rest of the route.
    private fun findTrouble(): JourneyTrouble? {
        val legs = route?.legs ?: return null
        if (arrived) return null
        val now = clock()
        // When the traveller can be at the next line's stop, once it depends on another line.
        var free: Long? = null
        var before: RouteLeg? = null
        for (index in leg until legs.size) {
            val ride = legs[index]
            if (!ride.mode.transit) {
                free = free?.plus(ride.duration)
                continue
            }
            val time = maps.directions.clockTime(ride.scheduledStart)
            val runs = !ride.cancelled && !ride.from.cancelled
            val aboard = index == leg && (atStop > 0 || (runs && now >= ride.start))
            if (!aboard) {
                if (ride.cancelled) return JourneyTrouble("${rideName(ride)} at $time is cancelled")
                if (ride.from.cancelled) return JourneyTrouble("${rideName(ride)} at $time does not stop at ${ride.from.name}")
                if (free != null && before != null && free - ride.start >= MISSED_MILLIS) {
                    return JourneyTrouble("${rideName(before)} is late: ${rideName(ride)} at $time will be gone")
                }
                // Still on the way to the stop: at it, the journey would have moved on.
                if (index == leg + 1 && maps.fix != null && now - ride.start >= MISSED_MILLIS) {
                    return JourneyTrouble("${rideName(ride)} at $time has left")
                }
            }
            if (ride.to.cancelled) return JourneyTrouble("${rideName(ride)} does not stop at ${ride.to.name}")
            before = ride
            free = ride.end
        }
        return switched
    }

    private fun rideName(ride: RouteLeg): String = listOfNotNull(ride.mode.label, ride.line).joinToString(" ")

    // The same lines, and the first of them leaving at the same time by the timetable: the
    // later ones may have moved with the first one's delay.
    private fun sameConnection(a: Itinerary, b: Itinerary): Boolean {
        val ridesA = a.rides
        val ridesB = b.rides
        return a.legs.size == b.legs.size && ridesA.size == ridesB.size && ridesA.zip(ridesB).all { (x, y) -> x.line == y.line } &&
            ridesA.firstOrNull()?.scheduledStart == ridesB.firstOrNull()?.scheduledStart
    }

    // ---- what the card says ----

    // The clock, read so that what depends on it is worked out again every minute.
    private val now: Long
        get() {
            minute
            return clock()
        }

    /**
     * What to do now, in a few words: "Walk to Town Hall", "towards Harbour" after the line's
     * badge, "You have arrived".
     */
    val headline: String
        get() {
            val leg = current ?: return ""
            if (arrived) return "You have arrived"
            return when {
                leg.mode.transit -> leg.headsign?.let { "towards $it" } ?: "to ${leg.to.name}"
                else -> "${verb(leg.mode)} to ${endName(this.leg)}"
            }
        }

    /**
     * The line under [headline]: when the ride leaves, or where to get off; for a walk, how
     * far it is. [late] says how late the time in it is, [boarding] where the ride leaves from.
     */
    val instruction: String
        get() {
            val leg = current ?: return ""
            if (arrived) return destination
            return when {
                !leg.mode.transit -> listOfNotNull(leg.distance?.takeIf { it > 0 }?.let(Directions::distance), Directions.duration(leg.duration)).joinToString(" · ")
                now < leg.start -> "Leaves ${maps.directions.clockTime(leg.start)}"
                else -> "Get off at ${leg.to.name}"
            }
        }

    /** Before a ride leaves, where from: "from Town Hall · Platform 4"; `null` once it left, and on foot. */
    val boarding: String?
        get() {
            val leg = current ?: return null
            if (arrived || !leg.mode.transit || now >= leg.start) return null
            // The platform's number never stands alone at the start of a line.
            return "from ${leg.from.name}" + (leg.from.track?.let { " · Platform\u00A0$it" } ?: "")
        }

    /** How many minutes late what [instruction] says leaves; 0 when on time. */
    val late: Int
        get() {
            val leg = current ?: return 0
            return if (!arrived && leg.mode.transit && now < leg.start) leg.delayMinutes else 0
        }

    /** On a ride, "4 stops left · arrives 21:14"; `null` elsewhere. */
    val stopsLeft: String?
        get() {
            val leg = current ?: return null
            if (arrived || !leg.mode.transit) return null
            val left = leg.stops.size + 1 - passed(leg)
            val stops = if (left == 1) "1 stop left" else "$left stops left"
            return "$stops · arrives ${maps.directions.clockTime(leg.end)}"
        }

    /** The ride after a walk, whose departure the card shows; `null` when the walk is the last leg. */
    val nextRide: RouteLeg?
        get() {
            val route = route ?: return null
            val leg = current ?: return null
            if (arrived || leg.mode.transit) return null
            return route.legs.getOrNull(this.leg + 1)?.takeIf { it.mode.transit }
        }

    /** What the operator says that may change the ride the traveller is on or walks to; the sheet has all of it. */
    val notice: ServiceAlert? get() = (nextRide ?: current)?.takeIf { !arrived }?.notices?.loud?.firstOrNull()

    /** "Arrive 21:32". */
    val arrival: String get() = route?.let { "Arrive ${maps.directions.clockTime(it.end)}" } ?: ""

    /** "12 min left · step 2 of 5"; empty once arrived. */
    val remaining: String
        get() {
            val route = route ?: return ""
            if (arrived) return ""
            val left = route.end - now
            val time = if (left <= 30_000L) "due now" else "${Directions.duration(left)} left"
            return "$time · step ${leg + 1} of ${route.legs.size}"
        }

    // How many of [ride]'s stops lie behind: by the phone's place, or by the timetable where
    // that says more.
    private fun passed(ride: RouteLeg): Int {
        val byTime = ride.stops.count { stop -> (stop.departure ?: stop.arrival)?.let { it < now } == true }
        return max(atStop, byTime)
    }

    // Works out where the traveller is, in words. Kept as a state of its own instead of being
    // worked out by the view from every fix: walking on by a few metres renders nothing.
    private fun look() {
        trouble = findTrouble()
        val leg = current
        place = when {
            leg == null -> null
            arrived -> JourneyPlace("At $destination", 0, aboard = false, seen = maps.fix != null)
            else -> {
                val behind = if (leg.mode.transit) passed(leg) else 0
                JourneyPlace(whereabouts(leg, maps.fix), behind, aboard = leg.mode.transit && (behind > 0 || clock() >= leg.start), seen = maps.fix != null)
            }
        }
        if (!getsOff) getsOff = nearsExit()
        val before = glance
        glance = glimpse()
        if (glance != before && before != null) maps.accompany()
    }

    // Whether it is time to get up. The phone's place says so best: past the stop before, and not
    // far from the exit. Where it says nothing (underground), the timetable has the word.
    private fun nearsExit(): Boolean {
        val ride = current ?: return false
        if (arrived || !ride.mode.transit || ride.cancelled || clock() < ride.start) return false
        if (passed(ride) < ride.stops.size) return false
        val soon = ride.end - clock() <= EXIT_MILLIS
        val fix = maps.fix?.takeIf { clock() - fixedAt < FRESH_MILLIS } ?: return soon
        val metres = fix.point.metresTo(ride.to.point)
        // A line that is late without saying so has passed its stops by the timetable only.
        val stretch = (ride.stops.lastOrNull() ?: ride.from).point.metresTo(ride.to.point)
        if (metres > stretch - min(RIDE_REACH, stretch / 4)) return false
        return metres <= EXIT_METRES || (soon && metres <= EXIT_FAR)
    }

    /** When to wake the phone, asleep in a pocket, to say that the exit is near; `null` for never. */
    internal val wakeAt: Long?
        get() {
            val ride = current?.takeIf { !arrived && !getsOff && it.mode.transit } ?: return null
            // Not before the last stop ahead of the exit is behind, as [nearsExit] has it.
            val last = ride.stops.lastOrNull()?.let { it.departure ?: it.arrival } ?: ride.start
            return max(ride.end - EXIT_MILLIS, last + 1L).takeIf { it > clock() }
        }

    // The card in two lines and a word: what the line's badge says there is written out.
    private fun glimpse(): JourneyGlance? {
        val leg = current ?: return null
        if (arrived) return JourneyGlance("You have arrived", destination, "", leg.color, arrived = true)
        val clock = maps.directions::clockTime
        fun late(ride: RouteLeg) = if (ride.delayMinutes > 0) " +${ride.delayMinutes}" else ""
        val ride = nextRide
        if (getsOff) {
            val next = route!!.legs.drop(this.leg + 1).firstOrNull { it.mode.transit }
            val words = listOfNotNull(leg.to.name, "arrives ${clock(leg.end)}", next?.let { "then ${rideName(it)} at ${clock(it.start)}${late(it)}" })
            return JourneyGlance("Get off at the next stop", words.joinToString(" · "), "Get off", leg.color, trouble?.words, getsOff = true)
        }
        val waits = leg.mode.transit && now < leg.start
        val title = if (leg.mode.transit) "${rideName(leg)} $headline" else headline
        val text = when {
            waits -> "$instruction${late(leg)} $boarding"
            leg.mode.transit -> "$instruction · $stopsLeft"
            ride != null -> "$instruction · then ${rideName(ride)} at ${clock(ride.start)}${late(ride)}"
            else -> "$instruction · $arrival"
        }
        val short = when {
            waits -> clock(leg.start)
            leg.mode.transit -> (leg.stops.size + 1 - passed(leg)).let { if (it == 1) "1 stop" else "$it stops" }
            else -> clock(ride?.start ?: route!!.end)
        }
        return JourneyGlance(title, text, short, (ride ?: leg).color, trouble?.words)
    }

    /**
     * How often the phone needs to say where it is while nobody looks at the map: often on foot
     * and near a stop that matters, seldom on a long ride.
     */
    internal val pace: Long
        get() {
            val leg = current ?: return PACE_REST
            val now = clock()
            val near = min(abs(leg.end - now), abs(leg.start - now))
            return if (!leg.mode.transit || near < PACE_NEAR) PACE_MILLIS else PACE_REST
        }

    /** The alarm of [wakeAt] went off. The words change before the phone may sleep again. */
    internal fun wake() {
        if (route == null) return
        look()
        beat()
    }

    // The phone sleeps while nobody looks, and [ticker] with it; a new place wakes it, and what
    // the ticker would have done meanwhile is done then.
    internal fun beat() {
        if (route != null && !arrived && clock() - ticked >= TICK_MILLIS) launch { tick() }
    }

    private fun whereabouts(leg: RouteLeg, fix: MapFix?): String {
        if (!leg.mode.transit) {
            val end = endName(this.leg)
            return if (fix == null) "On the way to $end" else "${away(fix, leg.to.point)} from $end"
        }
        val behind = passed(leg)
        if (now < leg.start && behind == 0) {
            return if (fix == null || near(fix, leg.from.point)) "At ${leg.from.name}" else "${away(fix, leg.from.point)} from ${leg.from.name}"
        }
        val last = if (behind == 0) leg.from else leg.stops[behind - 1]
        if (fix != null && near(fix, last.point)) return "At ${last.name}"
        val next = leg.stops.getOrNull(behind) ?: leg.to
        return "Between ${last.name} and ${next.name}"
    }

    private fun near(fix: MapFix, point: GeoPoint) =
        fix.point.metresTo(point) <= RIDE_REACH + min(fix.accuracy.toDouble(), MAX_DOUBT)

    // As the crow flies, to the next ten metres: finer than a phone knows, and calm enough to read.
    private fun away(fix: MapFix, point: GeoPoint): String =
        Directions.distance((fix.point.metresTo(point) / 10.0).roundToInt().coerceAtLeast(1) * 10.0)

    private fun verb(mode: LegMode): String = when (mode) {
        LegMode.Bike -> "Ride"
        LegMode.Car -> "Drive"
        else -> "Walk"
    }

    // The name of where leg [index] ends: the destination's own for the last one.
    private fun endName(index: Int): String {
        val legs = route?.legs ?: return ""
        val name = legs[index].to.name
        return if (index == legs.size - 1 || name.isEmpty() || name == "END") destination else name
    }

    override fun release() {
        ticker?.cancel()
        super.release()
    }

    companion object {
        /** How close to a walk's end counts as there, in metres. */
        const val WALK_REACH = 30.0

        /** How close to a stop counts as there on a ride: a platform's length. */
        const val RIDE_REACH = 80.0

        /** The most of the phone's own doubt that is added to the reach, in metres. */
        const val MAX_DOUBT = 50.0

        /** How often the card's times move on. */
        const val TICK_MILLIS = 15_000L

        /** How often a route with live data is asked for again when something is near. */
        const val REFRESH_MILLIS = 60_000L

        /** How often it is asked for again while nothing is. */
        const val REFRESH_REST = 5 * 60_000L

        // By how much a line is missed for sure: less may be made up on the way.
        private const val MISSED_MILLIS = 60_000L

        /** How often a journey nobody looks at asks the phone for its place, and how often on a long ride. */
        const val PACE_MILLIS = 5_000L
        const val PACE_REST = 30_000L

        // How long before and after a ride's ends the place is asked for often.
        private const val PACE_NEAR = 5 * 60_000L

        /** How long before a ride's end one is told to get off, and how close to it the phone is then. */
        const val EXIT_MILLIS = 2 * 60_000L
        const val EXIT_METRES = 700.0

        // Farther away than this, the timetable's two minutes are not to be believed.
        private const val EXIT_FAR = 5_000.0

        // For how long the phone's last place says something about where a line is.
        private const val FRESH_MILLIS = 60_000L

        /** The longest a journey is kept after its route's arrival: a train may be that late. */
        const val KEEP_MILLIS = 60 * 60_000L

        /** The shortest a journey is kept after its route's arrival, however short the way. */
        const val KEEP_LEAST = 15 * 60_000L

        // How many metres closer to a leg's end count as having come further: more than a phone
        // that lies still is wrong from one time to the next.
        private const val CLOSER = 100.0

        private const val ROUTE = "journey"
        private const val PROGRESS = "journey-at"
    }
}

/**
 * Where on a journey's route the traveller is: [words] ("Between Town Hall and Harbour",
 * "180 m from Town Hall"), how many [stops] of the current ride lie behind, and whether it has
 * left with them ([aboard]). [seen] says that the phone said so; else it is what the timetable
 * has.
 */
data class JourneyPlace(val words: String, val stops: Int, val aboard: Boolean, val seen: Boolean)

/**
 * Where a journey stands, for outside the app ([MapsPlatform.accompany]): what to do now in
 * [title] and [text], the one thing to keep an eye on in [short] (when the line leaves, how many
 * stops are left), few enough letters for a status bar, and the line's [color]. [trouble] says
 * why the journey will not go as planned ([JourneyTrouble]); with [getsOff] the next stop is the
 * one to get off at, which the user wants to feel and not only to read.
 */
data class JourneyGlance(
    val title: String,
    val text: String,
    val short: String,
    val color: Color,
    val trouble: String? = null,
    val arrived: Boolean = false,
    val getsOff: Boolean = false,
)

/** A journey that was left on the way, as it was: at leg [leg] of [route], [atStop] stops into it. */
class LeftJourney internal constructor(
    val route: Itinerary,
    val destination: String,
    internal val question: RouteRequest?,
    internal val leg: Int,
    internal val atStop: Int,
)

/** How far [other] is, in metres, along the earth's surface. */
internal fun GeoPoint.metresTo(other: GeoPoint): Double {
    val lat1 = latitude * PI / 180.0
    val lat2 = other.latitude * PI / 180.0
    val dLat = lat2 - lat1
    val dLon = (other.longitude - longitude) * PI / 180.0
    val a = sin(dLat / 2) * sin(dLat / 2) + cos(lat1) * cos(lat2) * sin(dLon / 2) * sin(dLon / 2)
    return 2 * EARTH_RADIUS * asin(sqrt(a.coerceIn(0.0, 1.0)))
}

private const val EARTH_RADIUS = 6_371_000.0
