package dev.kpui.examples.apps.maps

import dev.kpui.*

// What a screen reader says where the eye takes several things in at once: a stop's row is a time,
// a second one struck through, a ring, a name and a platform. Read one by one they are five
// stations for a finger and make sense only to who sees them side by side.

/** Reads the element as one text, [words], instead of the texts in it. For what only shows. */
internal fun Div.readAs(words: String): Div = role(Role.Text).label(words)

/** [parts] one after the other, those that are `null` or empty left out. */
internal fun spoken(vararg parts: String?): String = parts.filter { !it.isNullOrEmpty() }.joinToString(", ")

/** "3 min late"; `null` when on time. */
internal fun spokenLate(minutes: Int): String? = if (minutes > 0) "$minutes min late" else null

/** "platform 4, not 2 as planned"; `null` where the timetable names none. */
internal fun RouteStop.spokenTrack(): String? = track?.let { if (trackChanged) "platform $it, not $scheduledTrack as planned" else "platform $it" }

/** "Tram 1". */
internal fun spokenLine(mode: LegMode, line: String?): String = listOfNotNull(mode.label, line).joinToString(" ")

/** "Tram 1 to Lighthouse"; "Tram 1" when nobody says where to. */
internal fun spokenLine(mode: LegMode, line: String?, headsign: String?): String =
    spokenLine(mode, line) + (headsign?.ifEmpty { null }?.let { " to $it" } ?: "")

/**
 * A route in the list: when, how long, what one rides, how often one changes, and what is wrong
 * with it. [clock] says a time.
 */
internal fun Itinerary.spoken(clock: (Long) -> String): String {
    val first = rides.firstOrNull()
    return spoken(
        "${clock(start)} to ${clock(end)}",
        Directions.duration(duration),
        if (cancelled) "a part of it is cancelled" else null,
        if (direct) legs.firstOrNull()?.mode?.label else rides.joinToString(", then ") { spokenLine(it.mode, it.line) },
        if (direct) legs.sumOf { it.distance ?: 0.0 }.takeIf { it > 0 }?.let(Directions::distance) else spokenChanges(),
        if (!direct && walkMinutes > 0) "$walkMinutes min walk" else null,
        first?.let { "from ${it.from.name} at ${clock(it.start)}" },
        first?.let { spokenLate(it.delayMinutes) },
        rides.flatMap { it.notices.loud }.distinctBy { it.title }.firstOrNull()?.title?.lineSequence()?.first(),
    )
}

/** "no change", "1 change", "2 changes". */
internal fun Itinerary.spokenChanges(): String = if (transfers == 0) "no change" else if (transfers == 1) "1 change" else "$transfers changes"

/**
 * The stops drawn on the map as buttons for a screen reader, each where its mark is. The map is
 * one picture otherwise, and a tap on a stop needs eyes. They draw nothing, and a finger goes
 * through them to the map, which knows better what it meant. How far away they are is left out:
 * the whole map would be laid out again with every step of the phone.
 */
internal fun Div.stopsOnMap(model: MapsModel, camera: MapCamera, width: Float, height: Float, names: List<MapLabel>) {
    val stops = ArrayList<Triple<MapLabel, Float, Float>>()
    val shown = model.place
    // What lies under the card is not there for a finger either.
    val beside = DirectionsPanels.beside(width, height)
    val bottom = height / 2f - if (shown != null && !beside) MapsModel.stopCard(height) else 0f
    val left = -width / 2f + if (shown != null && beside) DirectionsPanels.column(width) + 12f else 0f
    val world = Mercator.worldSize(camera.zoom)
    for (name in names) {
        if (name.transit == null) continue
        val east = ((name.x - camera.x) * world).toFloat()
        val south = ((name.y - camera.y) * world).toFloat()
        val x = camera.screenX(east, south)
        val y = camera.screenY(east, south)
        if (x < left || x > width / 2f || y < -height / 2f || y > bottom) continue
        if (name.text == shown?.name) continue
        stops.add(Triple(name, x, y))
    }
    // The nearest to the middle first: that is what the map was moved to. A city's map has a
    // hundred, which nobody goes through one by one.
    stops.sortBy { it.second * it.second + it.third * it.third }
    for ((stop, x, y) in stops.take(MOST_STOPS)) {
        val place = stop.place()
        div {
            id("stop-${place.key}"); absolute(); left((x - REACH).px); top((y - REACH).px); size((REACH * 2f).px)
            role(Role.Button); label(spoken(place.name, place.detail))
            onAccessibilityAction(AccessibilityAction.Default) { model.openStop(place) }
        }
    }
}

/** A stop on the map as the place its card shows. */
internal fun MapLabel.place(): MapPlace = MapPlace(text, what, Mercator.point(x, y), kind = PlaceKind.Stop)

private const val MOST_STOPS = 20

// Half the side of a stop's button: a fingertip's, for who feels their way over the map.
private const val REACH = 22f
