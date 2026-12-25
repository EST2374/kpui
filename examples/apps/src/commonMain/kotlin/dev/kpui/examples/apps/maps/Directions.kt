package dev.kpui.examples.apps.maps

import dev.kpui.Entity
import dev.kpui.TimePart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import java.io.IOException
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The two ends of a route. */
enum class RouteEnd { From, To }

/**
 * The maps app's directions: from one place to another, by public transport first (W8 in
 * APPS-ROADMAP.md). The ends are places of the search, the phone's place or a point pressed on
 * the map; the routes come from [MapsModel.routes] (Transitous unless the settings say
 * otherwise). Routes are asked for only when something the user did changes the question,
 * never per key: the ends, the way of travelling, the time. The places for an end show while it
 * is typed, as in the map's search ([PlaceFinder]).
 *
 * What the user sees, in order: the two ends and how and when ([from], [to], [travel],
 * [timeMode]); the ways found ([plan], [options]); one of them in detail ([chosen]). The map
 * draws the one [shown] and fits itself around it. When a new question finds no answer, the
 * last routes stay with a [note] that says why and [keptAt] that says from when.
 */
class Directions internal constructor(
    private val maps: MapsModel,
    private val clock: () -> Long,
    private val zone: ZoneId,
) : Entity() {
    /** Whether the directions are shown instead of the search. */
    var open: Boolean by state(false)
        private set

    /** Where the route starts; `null` until chosen. A place of [PlaceKind.Here] is wherever the phone is. */
    var from: MapPlace? by state(null)
        private set

    /** Where it ends. */
    var to: MapPlace? by state(null)
        private set

    /** The words in the start's field. */
    var fromText: String by state("")
        private set

    /** The words in the end's field. */
    var toText: String by state("")
        private set

    /** The field being typed in, whose suggestions show; `null` for none. */
    var editing: RouteEnd? by state(null)
        private set

    // What was found for its words.
    private val finder = PlaceFinder(maps)

    /** Whether places for the field are on their way. */
    val searching: Boolean get() = finder.searching

    /** The places found for the field's words; `null` while there are none. */
    val results: List<MapPlace>? get() = finder.results

    /** Why there are none, in words. */
    val searchNote: String? get() = finder.note

    /** Whom [results] are owed to. */
    val searchCredit: String? get() = finder.credit

    /** How the route may go. */
    var travel: TravelMode by state(TravelMode.Transit)
        private set

    /** What [hour] and [minute] mean, or that the route leaves now. */
    var timeMode: TimeMode by state(TimeMode.Now)
        private set

    /** Today (0) or tomorrow (1), for a chosen time. */
    var day: Int by state(0)
        private set

    /** The hour of a chosen time, in [zone]. */
    var hour: Int by state(8)
        private set

    /** The minute of a chosen time. */
    var minute: Int by state(0)
        private set

    /** Whether the dialog for the time is open. */
    var timeOpen: Boolean by state(false)
        private set

    /** What the time dialog's dial shows. */
    var timePart: TimePart by state(TimePart.Hours)
        private set

    /** Whether routes are being asked for. */
    var planning: Boolean by state(false)
        private set

    /** Whether earlier or later connections are being asked for: [RouteEnd.From] for earlier, [RouteEnd.To] for later. */
    var paging: RouteEnd? by state(null)
        private set

    /** Whether the route waits for the phone to say where it is. */
    var waiting: Boolean by state(false)
        private set

    /** Whether the phone takes its time to say so: its location may be switched off. */
    var waitingLong: Boolean by state(false)
        private set

    /**
     * Whether the user was asked for the phone's place and did not give it, or closed the
     * question: the route from there is not looked for until [allowPlace] asks once more.
     */
    var placeRefused: Boolean by state(false)
        private set

    private var patience: Job? = null

    /** The routes found last; kept when a newer question finds no answer. */
    var plan: RoutePlan? by state(null)
        private set

    /** What went wrong, or that nothing was found, in plain words; `null` when all is well. */
    var note: String? by state(null)
        private set

    /** When [plan] came, while it answers an older question than the one asked last; `null` while it is the answer. */
    var keptAt: Long? by state(null)
        private set

    /** The route shown in detail, as an index into [options]; `null` for the list. */
    var chosen: Int? by state(null)
        private set

    /**
     * Whether the directions wait behind the card of one of the route's stops ([showStop]):
     * closing it leads back to them.
     */
    var parked: Boolean by state(false)
        private set

    /**
     * When the route in detail was saved, while its times are from then ([openSaved]); `null`
     * once the server has said how it runs now, and for a route found just now.
     */
    var savedAt: Long? by state(null)
        private set

    /** Whether the server is being asked how the saved route runs now. */
    var checking: Boolean by state(false)
        private set

    /** Why the saved route's times are still those of [savedAt], in words; `null` while nothing is wrong. */
    var savedNote: String? by state(null)
        private set

    /** Whether [save] was pressed for the route in detail: the view then says so. */
    var told: Boolean by state(false)
        private set

    /**
     * Whether the sheet of routes is down to its header, so that the map shows past it: a tap on
     * the map or a drag puts it there, a tap on its header or a drag up brings it back.
     */
    var collapsed: Boolean by state(false)
        private set

    /** The operators' notices that are shown in full, by the key the view gives them. */
    var opened: Set<String> by state(emptySet())
        private set

    /** The legs whose stops in between are shown, by their index in the chosen route. */
    var expanded: Set<Int> by state(emptySet())
        private set

    /** The ways found, transit first, then walking all the way or the drive. */
    val options: List<Itinerary> get() = plan?.all.orEmpty()

    /** The route the map draws: the one in detail, else the first of the list. */
    val shown: Itinerary? get() = if (!open) null else options.getOrNull(chosen ?: 0)

    /** Whom the routes are owed to. */
    val credit: String? get() = maps.routes?.credit

    // The question the routes shown answer, to ask for the page before or after it.
    private var asked: RouteRequest? = null
    private var planJob: Job? = null
    private var checkJob: Job? = null

    // Whether the one route there is was opened from the saved ones, not found by a search.
    private var alone = false

    // The place without a name that typing took out of its field, until something else is chosen.
    private var typedOver: Pair<RouteEnd, MapPlace>? = null

    // The place a field held before something else was typed there: the other end's, should the two change sides.
    private var replaced: Pair<RouteEnd, MapPlace>? = null
    private var answeredAt = 0L

    // -----------------------------------------------------------------------------------------
    // The ends
    // -----------------------------------------------------------------------------------------

    /**
     * Opens the directions to [destination] (the place on the card), or with no end chosen. The
     * start is the phone's place where the app may know it; the field left empty is the one
     * typed in first.
     */
    fun start(destination: MapPlace? = null) {
        open = true
        parked = false
        collapsed = false
        chosen = null
        expanded = emptySet()
        placeRefused = false
        if (destination != null) setEnd(RouteEnd.To, destination)
        if (from == null && maps.canLocate) setEnd(RouteEnd.From, HERE)
        editing = when {
            from == null -> RouteEnd.From
            to == null -> RouteEnd.To
            else -> null
        }
        finder.clear()
        plan()
    }

    /** Closes the directions; the ends stay for the next time. */
    fun close() {
        maps.journey.forgetLeft()
        open = false
        parked = false
        collapsed = false
        editing = null
        timeOpen = false
        chosen = null
        letGoOfSaved()
        maps.savedRoutes.forgetRemoved()
        planJob?.cancel()
        finder.stop()
        planning = false
        stopWaiting()
    }

    /** The field of [end] took the focus: its suggestions show. */
    fun edit(end: RouteEnd) {
        if (editing == end) return
        editing = end
        finder.clear()
        // Words left there half typed go on where they were.
        finder.type(typed(end))
    }

    /** Leaves the fields: the suggestions go. */
    fun stopEditing() {
        editing = null
        finder.stop()
    }

    /**
     * The words [end]'s field shows. A place that nobody finds by its name ("Your location", a
     * point on the map) leaves its field empty while that is typed in, so that what is typed
     * takes its place instead of being added to it; until then the place stays chosen.
     */
    fun words(end: RouteEnd): String = if (editing == end && unnamed(end) != null) "" else if (end == RouteEnd.From) fromText else toText

    /** The place that stays [end] while its field is empty, for the field to say so; `null` for none. */
    fun unnamed(end: RouteEnd): MapPlace? =
        (if (end == RouteEnd.From) from else to)?.takeIf { it.kind == PlaceKind.Here || it.kind == PlaceKind.Pin }

    /** What was typed into [end]'s field and names no place yet; empty while a place is chosen there. */
    fun typed(end: RouteEnd): String = if ((if (end == RouteEnd.From) from else to) != null) "" else words(end).trim()

    /**
     * The words of [end]'s field changed to [text]; the place chosen there goes when they no
     * longer name it. One that the field left out ([unnamed]) comes back when all of what was
     * typed instead is deleted: the field looks then as it did before.
     */
    fun type(end: RouteEnd, text: String) {
        // A keyboard that lets go of a word reports the text as it was: nobody typed.
        if (text == words(end)) return
        val before = typedOver?.takeIf { it.first == end }?.second
        val place = if (end == RouteEnd.From) from else to
        if (text.isEmpty() && before != null) {
            setEnd(end, before)
        } else {
            unnamed(end)?.let { typedOver = end to it }
            if (end == RouteEnd.From) fromText = text else toText = text
            if (place != null && text != place.name) {
                replaced = end to place
                if (end == RouteEnd.From) from = null else to = null
            }
        }
        editing = end
        finder.type(text)
    }

    /** Sends what [end]'s field says off to the search, as Enter in the map's field does. */
    fun submit(end: RouteEnd) {
        val words = words(end).trim()
        if (words.isEmpty()) return
        editing = end
        GeoLink.parse("geo:$words")?.point?.let { point ->
            pick(end, MapPlace("Coordinates", point.label(), point, kind = PlaceKind.Pin))
            return
        }
        finder.submit(words)
    }

    /**
     * Takes [place] as [end] and looks for routes once both ends are there. A place that is the
     * other end already changes sides, and that end becomes what [end] was: whoever chooses
     * "Your location" as the destination wants to go home, not nowhere.
     */
    fun pick(end: RouteEnd, place: MapPlace) {
        val other = if (end == RouteEnd.From) RouteEnd.To else RouteEnd.From
        if (placeOf(other)?.same(place) == true) setEnd(other, placeOf(end) ?: replaced?.takeIf { it.first == end }?.second)
        setEnd(end, place)
        if (place.kind == PlaceKind.Found || place.kind == PlaceKind.Stop) maps.remember(place)
        editing = null
        finder.clear()
        plan()
    }

    /** The phone's place as [end]. */
    fun useHere(end: RouteEnd) {
        placeRefused = false
        pick(end, HERE)
    }

    /** A point pressed on the map as the end being typed, or as the destination. */
    fun pickOnMap(point: GeoPoint) = pick(editing ?: RouteEnd.To, MapPlace("Point on the map", point.label(), point, kind = PlaceKind.Pin))

    /** The start becomes the end and the other way round. */
    fun swap() {
        val start = from
        val startText = fromText
        from = to
        fromText = toText
        to = start
        toText = startText
        typedOver = null
        editing = null
        plan()
    }

    private fun placeOf(end: RouteEnd): MapPlace? = if (end == RouteEnd.From) from else to

    private fun setEnd(end: RouteEnd, place: MapPlace?) {
        if (typedOver?.first == end) typedOver = null
        if (replaced?.first == end) replaced = null
        val text = place?.name.orEmpty()
        if (end == RouteEnd.From) {
            from = place
            fromText = text
        } else {
            to = place
            toText = text
        }
    }

    // -----------------------------------------------------------------------------------------
    // How and when
    // -----------------------------------------------------------------------------------------

    /** Routes by [mode] from now on. */
    fun chooseTravel(mode: TravelMode) {
        if (mode == travel) return
        travel = mode
        plan()
    }

    /** Opens the dialog for the time, at the time chosen or at the next five minutes from now. */
    fun openTime() {
        if (timeMode == TimeMode.Now) {
            val now = Instant.ofEpochMilli(clock()).atZone(zone).toLocalTime()
            val minutes = (now.hour * 60 + now.minute + 4) / 5 * 5
            hour = minutes / 60 % 24
            minute = minutes % 60
            day = if (minutes >= 24 * 60) 1 else 0
        }
        timePart = TimePart.Hours
        timeOpen = true
    }

    /** Closes the time dialog and looks for routes at the time it shows. */
    fun closeTime() {
        if (!timeOpen) return
        timeOpen = false
        plan()
    }

    /** The time dialog's choice between leaving now, departing at and arriving by. */
    fun chooseTimeMode(mode: TimeMode) {
        timeMode = mode
    }

    /** The day of a chosen time: 0 today, 1 tomorrow. */
    fun chooseDay(day: Int) {
        this.day = day.coerceIn(0, 1)
    }

    /** The time of day the dial shows. */
    fun chooseTime(hour: Int, minute: Int) {
        this.hour = hour
        this.minute = minute
    }

    /** What the dial shows. */
    fun choosePart(part: TimePart) {
        timePart = part
    }

    /** "Leave now", "Depart 09:15", "Arrive by 18:00 tomorrow": what the time's button says. */
    val timeLabel: String
        get() {
            val at = String.format(java.util.Locale.US, "%02d:%02d", hour, minute) + if (day == 1) " tomorrow" else ""
            return when (timeMode) {
                TimeMode.Now -> "Leave now"
                TimeMode.DepartAt -> "Depart $at"
                TimeMode.ArriveBy -> "Arrive by $at"
            }
        }

    // The moment the question is about, in milliseconds.
    private fun moment(): Long {
        if (timeMode == TimeMode.Now) return clock()
        val today = Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()
        return today.plusDays(day.toLong()).atTime(LocalTime.of(hour, minute)).atZone(zone).toInstant().toEpochMilli()
    }

    /** [millis] as the clock in [zone] shows it ("09:45"). */
    fun clockTime(millis: Long): String = TIME.format(Instant.ofEpochMilli(millis).atZone(zone))

    // -----------------------------------------------------------------------------------------
    // The routes
    // -----------------------------------------------------------------------------------------

    /**
     * Asks for the routes the ends, the way and the time name, once both ends are there. A
     * start or an end at the phone's place waits for the phone to say where it is.
     */
    fun plan() {
        if (!open) return
        val start = from ?: return
        val end = to ?: return
        val source = maps.routes
        if (source == null) {
            note = "Routes are switched off in the settings."
            return
        }
        val here = maps.fix?.point
        if ((start.kind == PlaceKind.Here || end.kind == PlaceKind.Here) && here == null) {
            // Once refused, a change of the time or of the way to travel does not ask again.
            if (!placeRefused) awaitPlace(openSettings = false)
            return
        }
        stopWaiting()
        placeRefused = false
        val request = RouteRequest(
            if (start.kind == PlaceKind.Here) here!! else start.point,
            if (end.kind == PlaceKind.Here) here!! else end.point,
            moment(), timeMode, travel,
        )
        planJob?.cancel()
        checkJob?.cancel()
        checking = false
        planning = true
        paging = null
        note = null
        planJob = launch {
            try {
                val found = source.plan(request)
                asked = request
                plan = found
                alone = false
                answeredAt = clock()
                keptAt = null
                chosen = null
                letGoOfSaved()
                expanded = emptySet()
                note = if (found.all.isEmpty()) nothingFound() else null
                found.all.firstOrNull()?.box?.let(maps::fitRoute)
            } catch (e: CancellationException) {
                throw e
            } catch (e: RouteException) {
                failed(e.message ?: "The route server refused.")
            } catch (e: IOException) {
                failed("No connection to the route server.")
            }
            planning = false
        }
    }

    private fun nothingFound(): String = when (travel) {
        TravelMode.Transit -> "No connection found at this time. Try another time, or check that both places are where trains or buses go."
        else -> "No ${travel.label.lowercase()} route found within an hour."
    }

    // A failure keeps what was found before: better an older answer than none, saying so.
    private fun failed(message: String) {
        note = message
        if (plan != null && keptAt == null) keptAt = answeredAt
    }

    // Asks for the phone's place, and is patient with it for a while.
    private fun awaitPlace(openSettings: Boolean) {
        note = null
        waiting = true
        waitingLong = false
        patience?.cancel()
        patience = launch {
            delay(PATIENCE_MILLIS)
            waitingLong = true
        }
        maps.locate(openSettings)
    }

    private fun stopWaiting() {
        waiting = false
        waitingLong = false
        patience?.cancel()
    }

    /** The phone said where it is: a route that waited for it is looked for now. */
    internal fun placeKnown() {
        if (waiting || placeRefused) plan()
    }

    /** The phone may not say where it is: nothing waits for it any longer. */
    internal fun placeDenied() {
        if (!waiting) return
        stopWaiting()
        placeRefused = true
    }

    /** Asks for the phone's place once more; refused for good, in the app's page of the settings. */
    fun allowPlace() {
        placeRefused = false
        awaitPlace(openSettings = true)
    }

    /** Whether there are connections before the ones listed to ask for. */
    val canPageEarlier: Boolean get() = plan?.earlier != null && plan?.transit?.isNotEmpty() == true && keptAt == null

    /** Whether there are connections after the ones listed to ask for. */
    val canPageLater: Boolean get() = plan?.later != null && plan?.transit?.isNotEmpty() == true && keptAt == null

    /** Asks for the connections before the ones listed and puts them in front: one request a tap. */
    fun earlier() = page(RouteEnd.From)

    /** Asks for the connections after the ones listed and puts them behind. */
    fun later() = page(RouteEnd.To)

    private fun page(side: RouteEnd) {
        val shown = plan ?: return
        val question = asked ?: return
        val source = maps.routes ?: return
        val cursor = (if (side == RouteEnd.From) shown.earlier else shown.later) ?: return
        if (planning || paging != null) return
        paging = side
        note = null
        planJob = launch {
            try {
                val found = source.plan(question.copy(cursor = cursor))
                val current = plan ?: shown
                // The pages may overlap at their edges: a connection already listed stays once.
                val known = current.transit.map(::sameness).toHashSet()
                val fresh = found.transit.filter { sameness(it) !in known }
                plan = if (side == RouteEnd.From) {
                    RoutePlan(fresh + current.transit, current.direct, found.earlier, current.later)
                } else {
                    RoutePlan(current.transit + fresh, current.direct, current.earlier, found.later)
                }
                // What is shown in detail keeps its place in the longer list.
                chosen?.let { if (side == RouteEnd.From) chosen = it + fresh.size }
                if (fresh.isEmpty()) note = if (side == RouteEnd.From) "No earlier connections found." else "No later connections found."
            } catch (e: CancellationException) {
                throw e
            } catch (e: RouteException) {
                note = e.message ?: "The route server refused."
            } catch (e: IOException) {
                note = "No connection to the route server."
            }
            paging = null
        }
    }

    // When a connection leaves and arrives, and by which lines: what tells two pages' copies of it apart from others.
    private fun sameness(route: Itinerary): String = "${route.start}-${route.end}-${route.rides.joinToString(",") { it.line.orEmpty() }}"

    /** Shows the route at [index] of [options] in detail, the map around it. */
    fun choose(index: Int) {
        val route = options.getOrNull(index) ?: return
        chosen = index
        told = false
        collapsed = false
        expanded = emptySet()
        route.box?.let(maps::fitRoute)
        maps.offline.look(route)
    }

    /** Starts travelling the route shown in detail: the map follows the phone along it ([Journey]). */
    fun startJourney() {
        val route = chosen?.let(options::getOrNull) ?: return
        editing = null
        timeOpen = false
        maps.journey.start(route, destinationOf(route), asked)
    }

    private fun destinationOf(route: Itinerary): String = to?.takeIf { it.kind != PlaceKind.Here }?.name
        ?: route.legs.last().to.name.takeIf { it.isNotEmpty() && it != "END" }
        ?: "Destination"

    // -----------------------------------------------------------------------------------------
    // Saved routes
    // -----------------------------------------------------------------------------------------

    /** Whether the route in detail is among the saved ones. */
    val isSaved: Boolean get() = chosen?.let(options::getOrNull)?.let(maps.savedRoutes::holds) == true

    /**
     * Saves the route in detail for where there is no connection, and the map along it where
     * its server allows that ([OfflineMap]).
     */
    fun save() {
        val route = chosen?.let(options::getOrNull) ?: return
        told = true
        // A saved one opened without a connection is no newer for being saved again.
        if (savedAt == null || !isSaved) keep(route)
        if (maps.offline.available) maps.offline.save()
    }

    private fun keep(route: Itinerary) = maps.savedRoutes.save(SavedJourney(route, destinationOf(route), asked, from, to))

    /**
     * Shows the route saved as [id] in detail, with the times it was saved with, and asks the
     * server how it runs now. A walk or a drive has no times: it starts now.
     */
    fun openSaved(id: String) {
        val entry = maps.savedRoutes.list.firstOrNull { it.id == id } ?: return
        val saved = maps.savedRoutes.read(id) ?: return maps.savedRoutes.remove(id)
        planJob?.cancel()
        planning = false
        stopWaiting()
        placeRefused = false
        finder.clear()
        val route = if (saved.route.direct) saved.route.startingAt(clock()) else saved.route
        // Another search from here looks at the time the route has, not at the one it was found at.
        val question = saved.question
        if (question != null && question.timeMode != TimeMode.Now && question.time > clock()) setTime(question.timeMode, question.time) else timeMode = TimeMode.Now
        restore(SavedJourney(route, saved.destination, question, saved.from, saved.to))
        answeredAt = entry.savedAt
        alone = true
        told = false
        savedNote = null
        route.box?.let(maps::fitRoute)
        if (route.direct) return
        savedAt = entry.savedAt
        if (route.end < clock()) savedNote = "This one ran ${dayOf(route.start).replaceFirstChar(Char::lowercase)}." else check()
    }

    /** Asks the server how the saved route runs now: one tap, one question. */
    fun check() {
        val route = chosen?.let(options::getOrNull) ?: return
        val question = asked
        val source = maps.routes
        if (savedAt == null || checking) return
        if (source == null || question == null) {
            savedNote = "Routes are switched off in the settings."
            return
        }
        checking = true
        savedNote = null
        checkJob?.cancel()
        checkJob = launch {
            try {
                val current = source.again(route, question)
                if (current == null) {
                    savedNote = "The timetable does not list this connection any more."
                } else {
                    plan = RoutePlan(listOf(current), emptyList())
                    answeredAt = clock()
                    if (maps.savedRoutes.holds(route)) keep(current)
                    letGoOfSaved()
                    maps.offline.look(current)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: RouteException) {
                savedNote = e.message ?: "The route server refused."
            } catch (e: IOException) {
                savedNote = "No connection to the route server."
            }
            checking = false
        }
    }

    /** Whether the saved route in detail has arrived long since: only another one helps. */
    val savedIsOver: Boolean get() = savedAt != null && (chosen?.let(options::getOrNull)?.end ?: Long.MAX_VALUE) < clock()

    /** Looks for routes between the saved route's ends that leave now. */
    fun lookAnew() {
        timeMode = TimeMode.Now
        plan()
    }

    private fun letGoOfSaved() {
        checkJob?.cancel()
        checking = false
        savedAt = null
        savedNote = null
        told = false
    }

    /** The day of [millis] as one says it: "Today", "Yesterday", "24 Dec". */
    fun dayOf(millis: Long): String {
        val date = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()
        return when (date.toEpochDay() - today.toEpochDay()) {
            0L -> "Today"
            1L -> "Tomorrow"
            -1L -> "Yesterday"
            else -> "${date.dayOfMonth} ${MONTHS[date.monthValue - 1]}"
        }
    }

    /** [millis] as [clockTime], with its day when that is not today: "09:45", "24 Dec, 09:45". */
    fun momentOf(millis: Long): String {
        val day = dayOf(millis)
        return if (day == "Today") clockTime(millis) else "${day.replaceFirstChar(Char::lowercase)}, ${clockTime(millis)}"
    }

    /**
     * The directions a kept journey was started from ([Journey.restore]): its two ends, and its
     * route as the only one found and the one in detail, so that the journey's end shows it.
     * Nothing is asked of the route server.
     */
    internal fun restore(saved: SavedJourney) {
        open = true
        parked = false
        collapsed = false
        editing = null
        saved.from?.let { setEnd(RouteEnd.From, it) }
        saved.to?.let { setEnd(RouteEnd.To, it) }
        saved.question?.let { travel = it.travel }
        asked = saved.question
        plan = if (saved.route.direct) RoutePlan(emptyList(), listOf(saved.route)) else RoutePlan(listOf(saved.route), emptyList())
        answeredAt = clock()
        keptAt = null
        note = null
        chosen = 0
        expanded = emptySet()
        maps.offline.look(saved.route)
    }

    /**
     * The list of routes after a journey was left ([Journey.leave]). It is asked for anew when
     * there is nothing to choose from, after a restart of the app say, or when it is an old
     * one: what left while the traveller was on the way is no choice any more.
     */
    internal fun choices() {
        chosen = null
        collapsed = false
        shown?.box?.let(maps::fitRoute)
        if (options.size <= 1 || clock() - answeredAt > OLD_MILLIS) plan()
    }

    /**
     * Looks for another way to the same destination ([Journey.replan]): from [stop], or from the
     * phone's place without one, at [time], or now. Asked for because the user pressed for it.
     */
    internal fun replan(stop: MapPlace?, time: Long?) {
        chosen = null
        collapsed = false
        setEnd(RouteEnd.From, stop ?: HERE)
        if (time == null || time <= clock()) timeMode = TimeMode.Now else setTime(TimeMode.DepartAt, time)
        // The old ways lead from where the traveller was.
        plan = null
        plan()
    }

    private fun setTime(mode: TimeMode, millis: Long) {
        val at = Instant.ofEpochMilli(millis).atZone(zone)
        timeMode = mode
        day = (at.toLocalDate().toEpochDay() - Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate().toEpochDay()).toInt().coerceIn(0, 1)
        hour = at.hour
        minute = at.minute
    }

    /** Puts the route of [journey] back into its details, where the journey's end leads to. */
    internal fun show(journey: LeftJourney) {
        planJob?.cancel()
        planning = false
        val known = options.indexOfFirst { sameness(it) == sameness(journey.route) }
        if (known >= 0) choose(known) else restore(SavedJourney(journey.route, journey.destination, journey.question, from, to))
    }

    /** Lowers the sheet of routes to its header; only while it shows, not while an end is typed. */
    fun collapse() {
        if (open && editing == null && !maps.journey.active) collapsed = true
    }

    /** Raises the sheet of routes again. */
    fun expand() {
        collapsed = false
    }

    /** Back from a route's details to the list. */
    fun unchoose() {
        // A saved one was opened by itself: the list is asked for now that somebody wants it.
        if (alone) choices() else chosen = null
    }

    /**
     * Shows what leaves [stop], one of the route in detail, from [time] on, when the route is
     * there: what else goes from a change, or after a line that was missed.
     */
    fun showStop(stop: RouteStop, time: Long) {
        if (!open || maps.routes == null) return
        open = false
        parked = true
        maps.showStop(MapPlace(stop.name, "Stop", stop.point, kind = PlaceKind.Stop), time)
    }

    /** The stop's card is closed: the route is there again as it was left. */
    internal fun unpark() {
        if (!parked) return
        parked = false
        open = true
        shown?.box?.let(maps::fitRoute)
    }

    /** Shows or hides the stops in between of the leg at [leg] of the chosen route. */
    fun toggleStops(leg: Int) {
        expanded = if (leg in expanded) expanded - leg else expanded + leg
    }

    /** Shows or hides the whole of the notice [key]. */
    fun toggleNotice(key: String) {
        opened = if (key in opened) opened - key else opened + key
    }

    /** Opens the page an operator names with its notice. */
    fun openNotice(alert: ServiceAlert) {
        alert.link?.let(maps::openPage)
    }

    /** Opens the page that names the timetables, as Transitous asks apps to link it. */
    fun openSources() {
        maps.routes?.sources?.let(maps::openPage)
    }

    /** One step back: the time dialog, the suggestions, a route's details, then the directions themselves. */
    fun back(): Boolean {
        // Behind a stop's card ([parked]) a step back is the card's.
        if (!open) return false
        when {
            timeOpen -> closeTime()
            editing != null -> stopEditing()
            chosen != null -> unchoose()
            else -> close()
        }
        return true
    }

    override fun release() {
        finder.release()
        super.release()
    }

    companion object {
        /** The start or end that is wherever the phone is. */
        val HERE = MapPlace("Your location", "", GeoPoint(0.0, 0.0), kind = PlaceKind.Here)

        /** How old the list of routes may be when a journey is left for it. */
        const val OLD_MILLIS = 5 * 60_000L

        /** How long the phone may take to say where it is before the user hears that it is late. */
        const val PATIENCE_MILLIS = 15_000L

        private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

        private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

        /** "2 h 42 min", "33 min", "under a minute". */
        fun duration(millis: Long): String {
            val minutes = ((millis + 30_000L) / 60_000L).toInt()
            return when {
                minutes < 1 -> "under a minute"
                minutes < 60 -> "$minutes min"
                minutes % 60 == 0 -> "${minutes / 60} h"
                else -> "${minutes / 60} h ${minutes % 60} min"
            }
        }

        /** "256 m", "7.2 km". */
        fun distance(metres: Double): String =
            if (metres < 1000) "${(metres / 10).toInt() * 10} m" else "%.1f km".format(java.util.Locale.US, metres / 1000)
    }
}
