package dev.kpui.examples.apps.maps

import dev.kpui.Entity
import dev.kpui.SettingsStore
import kotlinx.coroutines.CancellationException
import java.io.IOException
import kotlin.math.cos
import kotlin.math.roundToLong

/**
 * A route of [SavedRoutes.list], as much of it as its row says: to [destination], [origin] or
 * from wherever the phone was (`null`), by [lines] ("Tram 1, Bus 7") or, [direct], the one way
 * they name ("Walk"). The route itself is read when it is opened.
 */
class SavedRoute internal constructor(
    val id: String,
    val destination: String,
    val origin: String?,
    val lines: String,
    val direct: Boolean,
    val start: Long,
    val end: Long,
    val savedAt: Long,
) {
    internal fun line(): String =
        listOf(id, "$start", "$end", "$savedAt", if (direct) "1" else "0", lines, destination, origin.orEmpty()).joinToString("\t") { it.replace('\t', ' ') }

    internal companion object {
        fun ofLine(line: String): SavedRoute? {
            val parts = line.split('\t')
            if (parts.size != 8) return null
            return SavedRoute(
                parts[0], parts[6], parts[7].ifEmpty { null }, parts[5], parts[4] == "1",
                parts[1].toLongOrNull() ?: return null, parts[2].toLongOrNull() ?: return null, parts[3].toLongOrNull() ?: return null,
            )
        }
    }
}

/**
 * The routes the user saved to have them without a connection (W8 in APPS-ROADMAP.md): their
 * lines, times, platforms and way, in the app's settings, where they stay when the app ends or
 * the phone is restarted. The map around them is [OfflineMap]'s, in the cache.
 *
 * The list is read at once, a line for each; a route's thousands of points only when it is
 * opened. Their ways are kept to [THIN] metres, which nobody sees: a journey from Vienna
 * to Salzburg takes 15 KB instead of 37, and the settings are written whole with every change.
 */
class SavedRoutes internal constructor(private val settings: SettingsStore, private val clock: () -> Long) : Entity() {
    /** The routes, the one saved last first; one just [removed] keeps its place for "Undo". */
    var list: List<SavedRoute> by state(settings.lines(LIST).mapNotNull(SavedRoute::ofLine))
        private set

    /** The route of [list] that was taken out a moment ago, by its id: [undo] brings it back. */
    var removed: String? by state(null)
        private set

    private var removedText: String? = null

    /** Whether [route] is saved. */
    fun holds(route: Itinerary): Boolean {
        val id = idOf(route)
        return id != removed && list.any { it.id == id }
    }

    /** Saves [journey], in place of what was saved of the same connection before. */
    internal fun save(journey: SavedJourney) {
        forgetRemoved()
        val route = journey.route
        val now = clock()
        val saved = SavedRoute(
            idOf(route), journey.destination, journey.from?.takeIf { it.kind != PlaceKind.Here }?.name,
            if (route.direct) route.legs.maxBy { it.duration }.mode.label else route.rides.joinToString(", ") { "${it.mode.label} ${it.line.orEmpty()}".trim() },
            route.direct, route.start, route.end, now,
        )
        settings[ROUTE + saved.id] = journey.write(THIN)
        var routes = listOf(saved) + list.filter { it.id != saved.id }
        while (routes.size > MOST) {
            // One that has left long ago is no loss; else the one saved first.
            val gone = routes.drop(1).lastOrNull { !it.direct && it.end < now } ?: routes.last()
            settings.remove(ROUTE + gone.id)
            routes = routes.filter { it !== gone }
        }
        list = routes
        write()
    }

    /** The route saved as [id] with its ends and its question; `null` when it cannot be read. */
    internal fun read(id: String): SavedJourney? = settings[ROUTE + id]?.let(SavedJourney::read)

    /** Takes [id] out. Its row stays for [undo] until another one goes or the list is left. */
    fun remove(id: String) {
        forgetRemoved()
        if (list.none { it.id == id }) return
        removedText = settings[ROUTE + id]
        removed = id
        settings.remove(ROUTE + id)
        write()
    }

    /** Brings back the route [remove] took out last. */
    fun undo() {
        val id = removed ?: return
        settings[ROUTE + id] = removedText
        removed = null
        removedText = null
        write()
    }

    /** The list is left: what was taken out of it is gone. */
    internal fun forgetRemoved() {
        val id = removed ?: return
        list = list.filter { it.id != id }
        removed = null
        removedText = null
    }

    private fun write() = settings.setLines(LIST, list.filter { it.id != removed }.map { it.line() })

    companion object {
        /** How many routes are kept. */
        const val MOST = 10

        /** How far a kept way may lie beside the real one, in metres: two pixels on the closest map. */
        internal const val THIN = 2.0

        private const val LIST = "savedRoutes"
        private const val ROUTE = "savedRoute."

        // The same connection has the same name, however late it runs: its lines, when the first
        // one leaves by the timetable, and its ends to a hundred metres. A walk has no time.
        internal fun idOf(route: Itinerary): String {
            fun near(point: GeoPoint) = "${(point.latitude * 1000).roundToLong()},${(point.longitude * 1000).roundToLong()}"
            val ways = route.rides.joinToString { "${it.mode} ${it.line}" }.ifEmpty { route.legs.joinToString { it.mode.name } }
            val words = "$ways|${route.rides.firstOrNull()?.scheduledStart}|${near(route.legs.first().from.point)}|${near(route.legs.last().to.point)}"
            return words.hashCode().toUInt().toString(16)
        }
    }
}

/**
 * [route] as the server has it now, from its leg [ahead] on: the same connection among the
 * answers to [question], or, when it is not one of them any more, what each of its lines says
 * for itself. That it is missing alone says nothing (a better one may have pushed it off the
 * list). `null` when the server knows nothing of it; throws [IOException] without an answer.
 */
internal suspend fun RouteSource.again(route: Itinerary, question: RouteRequest, ahead: Int = 0): Itinerary? {
    plan(question).transit.firstOrNull { it.sameConnection(route) }?.let { return it }
    val rides = HashMap<Int, RouteLeg>()
    for ((index, ride) in route.legs.withIndex()) {
        val trip = ride.trip
        if (index < ahead || trip == null) continue
        val run = try {
            trip(trip)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            null
        }
        run?.let(ride::updated)?.let { rides[index] = it }
    }
    return if (rides.isEmpty()) null else route.with(rides)
}

// The same lines, and the first of them leaving at the same time by the timetable: the later
// ones may have moved with the first one's delay.
private fun Itinerary.sameConnection(other: Itinerary): Boolean {
    val mine = rides
    val others = other.rides
    return legs.size == other.legs.size && mine.size == others.size && mine.zip(others).all { (x, y) -> x.line == y.line } &&
        mine.firstOrNull()?.scheduledStart == others.firstOrNull()?.scheduledStart
}

/** A way without a timetable, a walk or a drive, as if it began at [start]. */
internal fun Itinerary.startingAt(start: Long): Itinerary {
    val later = start - this.start
    return Itinerary(
        legs.map {
            RouteLeg(
                it.mode, it.from, it.to, it.start + later, it.end + later, it.scheduledStart + later, it.scheduledEnd + later,
                distance = it.distance, path = it.path,
            )
        },
        start, end + later, transfers,
    )
}

/**
 * The points of this line without which it would lie more than [metres] beside itself (Douglas
 * and Peucker's way): most of a railway's are not needed.
 */
internal fun List<GeoPoint>.thinned(metres: Double): List<GeoPoint> {
    if (metres <= 0.0 || size < 3) return this
    val keep = BooleanArray(size)
    keep[0] = true
    keep[size - 1] = true
    val open = ArrayList<IntArray>()
    open.add(intArrayOf(0, size - 1))
    while (open.isNotEmpty()) {
        val (first, last) = open.removeAt(open.size - 1)
        val from = this[first]
        val to = this[last]
        // Over a stretch between two points of a way the earth is flat enough.
        val east = METRES * cos(Math.toRadians(from.latitude))
        val dx = (to.longitude - from.longitude) * east
        val dy = (to.latitude - from.latitude) * METRES
        val length = dx * dx + dy * dy
        var farthest = metres * metres
        var at = -1
        for (index in first + 1 until last) {
            val x = (this[index].longitude - from.longitude) * east
            val y = (this[index].latitude - from.latitude) * METRES
            val along = if (length == 0.0) 0.0 else ((x * dx + y * dy) / length).coerceIn(0.0, 1.0)
            val away = (x - along * dx) * (x - along * dx) + (y - along * dy) * (y - along * dy)
            if (away > farthest) {
                farthest = away
                at = index
            }
        }
        if (at < 0) continue
        keep[at] = true
        open.add(intArrayOf(first, at))
        open.add(intArrayOf(at, last))
    }
    return filterIndexed { index, _ -> keep[index] }
}

// A degree of latitude, in metres.
private const val METRES = 111_320.0
