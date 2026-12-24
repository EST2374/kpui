package dev.kpui.examples.apps.maps

import java.time.Instant
import java.time.format.DateTimeParseException

/**
 * What an operator says about a line or a stop beside its times (GTFS's service alerts, as
 * MOTIS hands them on): a strike, works, a lift out of order. [title] and [text] are the
 * operator's own words in the language they come in, [link] a page of theirs. It counts during
 * its [periods]; without any, always. A [quiet] one changes nothing about getting there: it is
 * at hand, but does not call out.
 */
class ServiceAlert(
    val title: String,
    val text: String? = null,
    val link: String? = null,
    val effect: String? = null,
    val periods: List<Period> = emptyList(),
) {
    /** From [start] to [end], in milliseconds since 1970; `null` for an open end. */
    class Period(val start: Long?, val end: Long?)

    val quiet: Boolean get() = effect in QUIET

    /** Whether it counts at any time between [from] and [until]. */
    fun during(from: Long, until: Long): Boolean =
        periods.isEmpty() || periods.any { (it.start ?: Long.MIN_VALUE) <= until && (it.end ?: Long.MAX_VALUE) >= from }

    /** As MOTIS sends it, for a journey that is kept ([Transitous.write]). */
    internal fun write(): Map<String, Any?> = buildMap {
        put("headerText", title)
        text?.let { put("descriptionText", it) }
        link?.let { put("url", it) }
        effect?.let { put("effect", it) }
        if (periods.isNotEmpty()) {
            put(
                "impactPeriod",
                periods.map { period ->
                    buildMap {
                        period.start?.let { put("start", Instant.ofEpochMilli(it).toString()) }
                        period.end?.let { put("end", Instant.ofEpochMilli(it).toString()) }
                    }
                },
            )
        }
    }

    companion object {
        /** The line does not run, or the stop is not served. */
        const val NO_SERVICE = "NO_SERVICE"

        private val QUIET = setOf("ACCESSIBILITY_ISSUE", "NO_EFFECT", "ADDITIONAL_SERVICE")

        // Longer than any notice worth reading on the way.
        private const val MAX_TEXT = 1_500

        /** Reads MOTIS's `alerts`; what is no alert, or says nothing, is left out. */
        internal fun read(value: Any?): List<ServiceAlert> = (value as? List<*>).orEmpty().mapNotNull { entry ->
            val alert = entry as? Map<*, *> ?: return@mapNotNull null
            val said = (alert["descriptionText"] as? String)?.let(::plain)?.take(MAX_TEXT)?.ifEmpty { null }
            val title = (alert["headerText"] as? String)?.let(::plain)?.ifEmpty { null } ?: said?.lineSequence()?.first() ?: return@mapNotNull null
            ServiceAlert(
                title,
                said?.takeIf { it != title },
                (alert["url"] as? String)?.takeIf { it.startsWith("https://") || it.startsWith("http://") },
                alert["effect"] as? String,
                (alert["impactPeriod"] as? List<*>).orEmpty().mapNotNull { period ->
                    (period as? Map<*, *>)?.let { Period(moment(it["start"]), moment(it["end"])) }
                },
            )
        }

        // An operator that names no end sends the year 1970.
        private fun moment(value: Any?): Long? = try {
            (value as? String)?.let { Instant.parse(it).toEpochMilli() }?.takeIf { it > 0L }
        } catch (e: DateTimeParseException) {
            null
        }

        private val BREAK = Regex("(?i)<br\\s*/?>|</(p|div|li|h[1-6])>")
        private val TAG = Regex("<[^<>]{1,2000}>")
        private val ENTITY = Regex("&(#\\d{1,7}|#[xX][0-9a-fA-F]{1,6}|[a-zA-Z]{2,8});")
        private val SPACES = Regex("[ \\t\\u00A0]+")
        private val NAMED = mapOf(
            "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
            "rsquo" to "’", "lsquo" to "‘", "laquo" to "«", "raquo" to "»", "ndash" to "–", "mdash" to "—", "hellip" to "…", "euro" to "€",
            "auml" to "ä", "ouml" to "ö", "uuml" to "ü", "Auml" to "Ä", "Ouml" to "Ö", "Uuml" to "Ü", "szlig" to "ß",
            "eacute" to "é", "egrave" to "è", "ecirc" to "ê", "agrave" to "à", "acirc" to "â", "ccedil" to "ç", "ocirc" to "ô", "icirc" to "î", "ucirc" to "û", "ugrave" to "ù",
        )

        /**
         * [text] without the web page's markup that some operators send in it: a line for each
         * of its paragraphs, and its letters instead of their codes.
         */
        fun plain(text: String): String {
            // The codes last, so that a "&lt;" in the words does not become a tag.
            val bare = TAG.replace(BREAK.replace(text, "\n"), "")
            val read = ENTITY.replace(bare) { match ->
                val code = match.groupValues[1]
                val number = when {
                    code.startsWith("#x") || code.startsWith("#X") -> code.drop(2).toIntOrNull(16)
                    code.startsWith("#") -> code.drop(1).toIntOrNull()
                    else -> null
                }
                when {
                    number != null && Character.isValidCodePoint(number) && number >= 32 -> String(Character.toChars(number))
                    else -> NAMED[code] ?: match.value
                }
            }
            return read.lineSequence().map { SPACES.replace(it, " ").trim() }.filter { it.isNotEmpty() }.joinToString("\n")
        }
    }
}

/**
 * What is said about a ride: [loud] is what may change it, by its line, or a stop it leaves or
 * ends at that is not served; [quiet] is everything else about the two stops.
 */
class Notices(val loud: List<ServiceAlert>, val quiet: List<ServiceAlert>) {
    companion object {
        /** The notices that count while [leg] is travelled. */
        fun of(leg: RouteLeg): Notices {
            if (leg.alerts.isEmpty() && leg.from.alerts.isEmpty() && leg.to.alerts.isEmpty()) return NONE
            val line = leg.alerts.filter { it.during(leg.start, leg.end) }
            // Of a station, there is a word for every line that calls at it.
            val stops = (leg.from.alerts + leg.to.alerts).filter { it.during(leg.start, leg.end) }
            val loud = (line.filter { !it.quiet } + stops.filter { it.effect == ServiceAlert.NO_SERVICE }).distinctBy { it.title }
            val told = loud.mapTo(HashSet()) { it.title }
            return Notices(loud, (line + stops).distinctBy { it.title }.filter { it.title !in told })
        }

        private val NONE = Notices(emptyList(), emptyList())
    }
}

/**
 * Why a journey will not go as planned: [words] says it in a line, [ended] that the route as it
 * is leads nowhere any more; else it was already changed to a later connection of the same lines.
 */
data class JourneyTrouble(val words: String, val ended: Boolean = true)

/**
 * This ride as [trip], the whole run of its vehicle, has it now: its times, its platforms, and
 * whether it was cancelled. `null` when the run does not call at the ride's two stops.
 */
internal fun RouteLeg.updated(trip: RouteLeg): RouteLeg? {
    val calls = listOf(trip.from) + trip.stops + trip.to
    fun find(from: Int, name: String, planned: Long, time: (RouteStop) -> Long?): Int {
        // A line may call at a stop twice; the timetable's time tells the two apart.
        val named = calls.indices.filter { it >= from && calls[it].name == name }
        return named.firstOrNull { time(calls[it]) == planned } ?: named.firstOrNull() ?: -1
    }
    val board = find(0, this.from.name, scheduledStart) { it.scheduledDeparture }
    if (board < 0) return null
    val alight = find(board + 1, to.name, scheduledEnd) { it.scheduledArrival }
    if (alight < 0) return null
    val first = calls[board]
    val last = calls[alight]
    return RouteLeg(
        mode, first, last,
        start = first.departure ?: start,
        end = last.arrival ?: end,
        scheduledStart, scheduledEnd,
        realTime = trip.realTime,
        line, lineName, lineColor, lineText, headsign, agency, distance,
        stops = calls.subList(board + 1, alight),
        path = path,
        cancelled = trip.cancelled,
        trip = this.trip,
        alerts = trip.alerts.ifEmpty { alerts },
    )
}

/**
 * This route with [rides] in place of the legs of the same index: the ways between them start
 * when the ride before arrives, and the whole ends when its last leg does.
 */
internal fun Itinerary.with(rides: Map<Int, RouteLeg>): Itinerary {
    var arrival: Long? = null
    val legs = legs.mapIndexed { index, leg ->
        val now = rides[index] ?: leg
        val after = arrival
        val moved = if (now.mode.transit || after == null) now else now.startingAt(after)
        arrival = moved.end
        moved
    }
    return Itinerary(legs, legs.first().start, legs.last().end, transfers)
}

private fun RouteLeg.startingAt(time: Long): RouteLeg =
    if (time == start) this else RouteLeg(mode, from, to, time, time + duration, time, time + duration, realTime, distance = distance, path = path)
