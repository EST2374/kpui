package dev.kpui.examples.apps.weather

import dev.kpui.CalendarDate
import dev.kpui.examples.platform.IOException

/** How severe a warning is, in the colours Europe's weather services warn in. */
enum class WarningLevel(val label: String) {
    /** Be aware: the weather may be a nuisance. */
    Yellow("Yellow"),

    /** Be prepared: the weather is dangerous. */
    Orange("Orange"),

    /** Take action: the weather is very dangerous. */
    Red("Red"),
}

/** What a warning is about. */
enum class WarningKind(val label: String) {
    Wind("Wind"),
    Rain("Rain"),
    Snow("Snow"),
    BlackIce("Black ice"),
    Thunderstorm("Thunderstorms"),
    Heat("Heat"),
    Cold("Cold"),
    Other("Weather"),
}

/**
 * A weather service's warning for a place: [kind] and [level], in force from [start] to [end]
 * (milliseconds since 1970), with the service's [text] and, where it gave them, the [impacts]
 * to expect and its [advice].
 */
data class WeatherWarning(
    val kind: WarningKind,
    val level: WarningLevel,
    val start: Long,
    val end: Long,
    val text: String,
    val impacts: String = "",
    val advice: String = "",
) {
    /** Whether it is in force at [millis], or still to come. */
    fun activeOrComing(millis: Long): Boolean = end > millis

    /** Whether it is in force at [millis]. */
    fun inForce(millis: Long): Boolean = millis in start until end
}

/**
 * Where the warnings come from, beside the forecast's [WeatherService]: Open-Meteo has none.
 * [fetch] returns the text as the service sends it, so the app keeps it and reads it again
 * offline with [read].
 */
interface WarningService {
    /** The source as the app credits it under the warnings. */
    val credit: String

    /** Whether the service warns for [place] at all; for no other place is it asked. */
    fun covers(place: Place): Boolean

    /** The warnings for [place], as text. */
    suspend fun fetch(place: Place): String

    /** The warnings that [text] holds; throws for text that is not an answer of the service. */
    fun read(text: String): List<WeatherWarning>

    /** No warnings anywhere: the widgets, and a platform without a source. */
    object None : WarningService {
        override val credit: String = ""
        override fun covers(place: Place): Boolean = false
        override suspend fun fetch(place: Place): String = ""
        override fun read(text: String): List<WeatherWarning> = emptyList()
    }
}

/**
 * The warnings of [GeoSphere Austria](https://www.geosphere.at), Austria's weather service, for
 * the municipality at a place: wind, rain, snow, black ice, thunderstorms, heat and cold, in
 * yellow, orange and red. Its open warning API needs no account or key and its data is
 * CC BY 4.0, which [credit] honours; it covers Austria only (not the high Alps, where nobody
 * lives), so places elsewhere are not asked about. [get] fetches a URL and returns its body.
 * The texts are asked for in English, as every other text of the app is.
 */
class GeoSphereWarnings(private val get: suspend (url: String) -> String) : WarningService {
    override val credit: String = "Warnings by GeoSphere Austria (CC BY 4.0)"

    // Austria's outline, roughly: a box around it, which also takes in some of its neighbours'
    // edges; for a place there the service finds no municipality and the answer is an error.
    override fun covers(place: Place): Boolean = place.latitude in 46.3..49.1 && place.longitude in 9.4..17.2

    override suspend fun fetch(place: Place): String = get(url(place))

    override fun read(text: String): List<WeatherWarning> = parse(text)

    companion object {
        /** The warnings' URL for [place], [rounded][Place.rounded]. */
        fun url(place: Place): String = place.rounded().let {
            "https://warnungen.zamg.at/wsapp/api/getWarningsForCoords?lon=${it.longitude}&lat=${it.latitude}&lang=en"
        }

        // "24.12.2026 18:00"
        private val LOCAL = Regex("""(\d\d)\.(\d\d)\.(\d{4}) (\d\d):(\d\d)""")

        /**
         * Reads an answer of `getWarningsForCoords`: a GeoJSON feature whose `properties` hold
         * the municipality and its `warnings`, each with `warntypid` (1 wind to 7 cold),
         * `warnstufeid` (1 yellow to 3 red), its times in `rawinfo` as Unix seconds (or as
         * Vienna's local time in `begin` and `end`), and the texts `text`, `auswirkungen` and
         * `empfehlungen`. A warning it cannot place in time is left out.
         */
        fun parse(text: String): List<WeatherWarning> {
            val root = Json.parse(text) as? Map<*, *> ?: error("not a warnings answer")
            if (root["type"] == "Error") error(root["msg"] as? String ?: "error")
            val properties = root["properties"] as? Map<*, *> ?: error("no properties")
            val warnings = properties["warnings"] as? List<*> ?: return emptyList()
            return warnings.mapNotNull { item ->
                val warning = (item as? Map<*, *>)?.get("properties") as? Map<*, *> ?: return@mapNotNull null
                val raw = warning["rawinfo"] as? Map<*, *>
                val start = seconds(raw?.get("start")) ?: local(warning["begin"]) ?: return@mapNotNull null
                val end = seconds(raw?.get("end")) ?: local(warning["end"]) ?: return@mapNotNull null
                WeatherWarning(
                    kind = when (number(warning["warntypid"])) {
                        1 -> WarningKind.Wind
                        2 -> WarningKind.Rain
                        3 -> WarningKind.Snow
                        4 -> WarningKind.BlackIce
                        5 -> WarningKind.Thunderstorm
                        6 -> WarningKind.Heat
                        7 -> WarningKind.Cold
                        else -> WarningKind.Other
                    },
                    level = when (number(warning["warnstufeid"])) {
                        3 -> WarningLevel.Red
                        2 -> WarningLevel.Orange
                        else -> WarningLevel.Yellow
                    },
                    start = start,
                    end = end,
                    text = clean(warning["text"]),
                    impacts = clean(warning["auswirkungen"]),
                    advice = clean(warning["empfehlungen"]),
                )
            }
        }

        // A number, or a number written as text ("1735000000").
        private fun number(value: Any?): Int? = (value as? Number)?.toInt() ?: (value as? String)?.trim()?.toIntOrNull()

        private fun seconds(value: Any?): Long? {
            val s = (value as? Number)?.toLong() ?: (value as? String)?.trim()?.toLongOrNull() ?: return null
            return s * 1000
        }

        private fun local(value: Any?): Long? {
            val (day, month, year, hour, minute) = LOCAL.matchEntire((value as? String)?.trim() ?: return null)?.destructured ?: return null
            val date = runCatching { CalendarDate(year.toInt(), month.toInt(), day.toInt()) }.getOrNull() ?: return null
            if (hour.toInt() > 23 || minute.toInt() > 59) return null
            return viennaMillis(date, hour.toInt() * 60 + minute.toInt())
        }

        /**
         * The moment Vienna's clocks show [minutes] of the day [date]. Central European time is an hour
         * ahead of UTC, and two from the last Sunday of March to that of October, changing at 1:00 UTC.
         * As Java has it, the hour that comes twice in October is its first time, and a time in the
         * one left out in March is as long after the change as it is into that hour.
         */
        internal fun viennaMillis(date: CalendarDate, minutes: Int): Long {
            fun change(month: Int): Long {
                val last = CalendarDate(date.year, month, 31).epochDay
                return (last - (last + 4).mod(7)) * 86_400_000L + 3_600_000
            }
            val winter = (date.epochDay * 1440L + minutes - 60) * 60_000
            val summer = winter - 3_600_000
            return if (summer >= change(3) && summer < change(10)) summer else winter
        }

        // The texts come with line breaks of their own and the odd list marker; one paragraph
        // per line, without empty ones.
        private fun clean(value: Any?): String = (value as? String).orEmpty()
            .replace("\r", "").lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
    }
}

/**
 * Made-up warnings for the desktop, the pictures and the tests, in GeoSphere's format: for
 * Graz an orange wind warning from an hour ago to tomorrow morning and a yellow one for black
 * ice from tonight to tomorrow noon; nothing elsewhere. They depend only on [now], so pictures do not change.
 */
class SampleWarnings(private val now: () -> Long) : WarningService {
    /** How many times [fetch] was asked. */
    var fetches = 0
        private set

    /** When set, [fetch] fails as without a connection. */
    var offline = false

    override val credit: String = "Sample warnings, made up"

    override fun covers(place: Place): Boolean = place.latitude in 46.3..49.1 && place.longitude in 9.4..17.2

    override suspend fun fetch(place: Place): String {
        if (offline) throw IOException("offline")
        fetches++
        return text(place, now())
    }

    override fun read(text: String): List<WeatherWarning> = GeoSphereWarnings.parse(text)

    companion object {
        /** The answer GeoSphere's service would give for [place] at [now]. */
        fun text(place: Place, now: Long): String {
            val graz = place.name == "Graz"
            val hour = now / 1000 / 3600 * 3600
            fun warning(type: Int, level: Int, start: Long, end: Long, text: String, impacts: String, advice: String) =
                "{\"type\":\"Feature\",\"properties\":{\"warnid\":${type * 10 + level},\"warntypid\":$type,\"warnstufeid\":$level," +
                    "\"rawinfo\":{\"wtype\":$type,\"wlevel\":$level,\"start\":\"$start\",\"end\":\"$end\"}," +
                    "\"text\":\"$text\",\"auswirkungen\":\"$impacts\",\"empfehlungen\":\"$advice\"}}"
            val warnings = if (!graz) "" else listOf(
                warning(
                    1, 2, hour - 3600, hour + 18 * 3600,
                    "Storm gusts of 80 to 100 km/h, on the ridges up to 120 km/h.",
                    "Branches may break off and loose objects be blown about.\\nDelays in traffic are possible.",
                    "Stay away from trees and scaffolding.\\nSecure loose objects outdoors.",
                ),
                warning(
                    4, 1, hour + 8 * 3600, hour + 24 * 3600,
                    "Black ice from freezing rain on roads and paths.",
                    "Roads and footpaths may be slippery.",
                    "Drive carefully and allow extra time.",
                ),
            ).joinToString(",")
            return "{\"type\":\"Feature\",\"properties\":{\"location\":{\"type\":\"Municipal\"," +
                "\"properties\":{\"gemeindenr\":60101,\"name\":\"${place.name}\"}},\"warnings\":[$warnings]}}"
        }
    }
}
