package dev.kpui.examples.apps.maps

/**
 * [departures] with every train once. A train that crosses a border is in the timetables of each
 * country it runs through, and Transitous reads them all: Vienna's main station had the REX 2540
 * to Bratislava as the Slovak "RRR 2540" too, Salzburg the EN 414 three times, once as the "62N".
 *
 * Two rows are one train when they leave at the same planned minute under the same number of the
 * railway, not the line's: two trains of the S80 may leave together. Within one timetable they
 * have to go to the same place as well, for a train that is parted on its way keeps its number.
 */
internal fun eachTrainOnce(departures: List<Departure>): List<Departure> {
    val trains = LinkedHashMap<Any, MutableList<Departure>>()
    for (departure in departures) {
        val number = departure.number
        val key: Any = if (number == null) departure else departure.scheduled / 60_000L to number
        val rows = trains.getOrPut(key) { ArrayList(1) }
        if (rows.isEmpty() || rows.any { it.timetable != departure.timetable || it.headsign == departure.headsign }) {
            rows.add(departure)
        } else {
            trains[departure] = arrayListOf(departure)
        }
    }
    return trains.values.map { if (it.size == 1) it[0] else oneOf(it) }
}

// The row that knows the most stays: whether the train is late, then where it leaves from. The
// others help it out with what it does not say.
private fun oneOf(rows: List<Departure>): Departure {
    val best = rows.maxBy { (if (it.realTime) 2 else 0) + (if (it.track != null) 1 else 0) }
    // People look for "EN 414", which one timetable calls "62N" and another a regional train.
    val named = rows.firstOrNull { it.mode in LONG_DISTANCE && it.line.orEmpty().contains(best.number.orEmpty()) } ?: best
    return Departure(
        mode = named.mode,
        line = named.line,
        // Germany's timetable calls Stuttgart's main station no more than "Hauptbahnhof".
        headsign = rows.map { it.headsign }.filter { it.endsWith(" ${best.headsign}") }.minByOrNull { it.length } ?: best.headsign,
        stop = best.stop,
        time = best.time,
        scheduled = best.scheduled,
        track = best.track ?: rows.firstNotNullOfOrNull { it.track },
        realTime = best.realTime,
        cancelled = best.cancelled,
        alerts = best.alerts.ifEmpty { rows.firstOrNull { it.alerts.isNotEmpty() }?.alerts.orEmpty() },
        trip = best.trip,
        number = best.number,
        lineColor = named.color,
        lineText = named.textColor,
    )
}

private val LONG_DISTANCE = setOf(LegMode.HighSpeedRail, LegMode.LongDistance, LegMode.NightRail)

private val RAILWAY = LONG_DISTANCE + LegMode.RegionalRail + LegMode.Suburban

/**
 * The railway's number of a train of [mode] that a timetable calls [shortName]: "28019" for
 * "S 28019", "414" for "000414". `null` where it names none; a bus's run has numbers of its own.
 */
internal fun trainNumber(mode: LegMode, shortName: String?): String? {
    if (mode !in RAILWAY || shortName == null) return null
    // In "S61 (Os 28251)" the longest is the train's.
    val digits = DIGITS.findAll(shortName).maxByOrNull { it.value.length }?.value ?: return null
    return digits.trimStart('0').takeIf { it.length > 1 }
}

private val DIGITS = Regex("\\d+")

// MOTIS names a run "20261225_00:56_sk-zsr_1943": the day, the time, the timetable, the run in it.
private val Departure.timetable: String? get() = trip?.split('_', limit = 4)?.getOrNull(2)
