package dev.kpui.examples.apps.weather

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import dev.kpui.examples.platform.IOException
import dev.kpui.examples.platform.queryEncoded
import dev.kpui.examples.platform.systemLanguage

/**
 * A place the weather is shown for: one the user found by name, or where the phone is
 * ([here]). [region] is what tells two places of one name apart ("Styria, Austria").
 */
data class Place(
    val name: String,
    val region: String,
    val latitude: Double,
    val longitude: Double,
    val here: Boolean = false,
) {
    /** The same place, whatever its name: its position to about a kilometre. */
    val id: String get() = if (here) HERE else rounded().let { "${it.latitude},${it.longitude}" }

    /**
     * The same place with its position to two decimals, about a kilometre: enough for its
     * weather, and all of it that leaves the device, however exactly the place is known.
     */
    fun rounded(): Place = copy(latitude = round2(latitude), longitude = round2(longitude))

    /** One line for the settings. */
    internal fun line(): String = listOf(name, region, latitude, longitude).joinToString("\t")

    companion object {
        /** The [id] of the place where the phone is, wherever that is. */
        const val HERE = "here"

        internal fun read(line: String): Place? {
            val parts = line.split('\t')
            if (parts.size != 4) return null
            return Place(parts[0], parts[1], parts[2].toDoubleOrNull() ?: return null, parts[3].toDoubleOrNull() ?: return null)
        }

        private fun round2(value: Double): Double = (value * 100).roundToInt() / 100.0
    }
}

/** The weather now: temperatures in °C, wind in km/h, precipitation in mm. */
data class Conditions(
    val time: Long,
    val temperature: Double,
    val feelsLike: Double,
    val humidity: Int,
    val wind: Double,
    val precipitation: Double,
    val kind: WeatherKind,
    val day: Boolean,
)

/** One hour of the forecast, starting at [time] (milliseconds since 1970); [rain] is a chance in percent. */
data class Hour(val time: Long, val temperature: Double, val kind: WeatherKind, val rain: Int?, val day: Boolean)

/** A quarter of an hour from [time] on: how much falls in it, in mm, and whether it is snow. */
data class RainStep(val time: Long, val amount: Double, val snow: Boolean) {
    /** Whether enough falls to get wet: the service counts in tenths of a millimetre. */
    val wet: Boolean get() = amount >= 0.05
}

/** One day of the forecast; [time] is its local midnight, [sunrise] and [sunset] are moments. */
data class Day(
    val time: Long,
    val kind: WeatherKind,
    val high: Double,
    val low: Double,
    val rain: Int?,
    val sunrise: Long,
    val sunset: Long,
    val uv: Double?,
)

/**
 * A place's weather as fetched at [fetched]: now, hour by hour and day by day. [offset] is the
 * place's distance from UTC in seconds, so its hours read as they do there, not on the phone.
 */
data class Forecast(
    val fetched: Long,
    val offset: Int,
    val now: Conditions,
    val hours: List<Hour>,
    val days: List<Day>,
    /** Rain and snow by the quarter of an hour, for the next hours; empty for a forecast kept without it. */
    val quarters: List<RainStep> = emptyList(),
) {
    /**
     * The next two hours from [at] by the quarter, or nothing when they stay dry or the forecast
     * is too old to know at least an hour of them.
     */
    fun rainSoon(at: Long): List<RainStep> {
        val next = quarters.filter { it.time + QUARTER > at }.take(8)
        return if (next.size >= 4 && next.any { it.wet }) next else emptyList()
    }

    /**
     * What [steps] ([rainSoon]) bring, in a line: when it starts, or when it stops. A quarter of
     * an hour is as close as the forecast gets, hence "around".
     */
    fun rainLine(steps: List<RainStep>): String {
        val from = steps.indexOfFirst { it.wet }
        if (from < 0) return "Dry"
        val what = if (steps[from].snow) "Snow" else "Rain"
        if (from > 0) return "$what from around ${clock(steps[from].time)}"
        val dry = steps.indexOfFirst { !it.wet }
        if (dry < 0) return "$what until at least ${clock(steps.last().time + QUARTER)}"
        val again = steps.drop(dry).firstOrNull { it.wet }
        val stops = "$what stops around ${clock(steps[dry].time)}"
        return if (again == null) stops else "$stops, more from ${clock(again.time)}"
    }

    /**
     * When it most likely rains in [hours], in a line as read at [at], or `null` where that is
     * less likely than not. The hours reach into the next day, and one of those says so.
     */
    fun likelyRain(hours: List<Hour>, at: Long): String? {
        val wettest = hours.maxByOrNull { it.rain ?: 0 } ?: return null
        if ((wettest.rain ?: 0) < 50) return null
        val day = dayWord(wettest.time, at)
        return "Rain likely around ${clock(wettest.time)}" + if (day == "today") "" else " $day"
    }

    /** The day of [millis] in this place as one says it at [at]: "today", "tomorrow", else the weekday in full. */
    fun dayWord(millis: Long, at: Long): String {
        fun day(time: Long): Long = (time / 1000 + offset).floorDiv(86_400L)
        return when (day(millis) - day(at)) {
            0L -> "today"
            1L -> "tomorrow"
            // 1 January 1970 was a Thursday.
            else -> WEEKDAYS_IN_FULL[(day(millis) + 3).mod(7L).toInt()]
        }
    }

    /** The next [count] hours, from the one that is under way. */
    fun nextHours(count: Int = 24): List<Hour> = hours.filter { it.time > now.time - HOUR }.take(count)

    /** Today, as the place counts days. */
    val today: Day? get() = days.firstOrNull { it.time + DAY > now.time } ?: days.firstOrNull()

    /** The hour of the day at [millis] in this place: 0 to 23. */
    fun hourOf(millis: Long): Int = ((millis / 1000 + offset) / 3600).mod(24L).toInt()

    /** The minute of the day (0 to 1439) that [millis] is on this place's clock. */
    fun minuteOf(millis: Long): Int = ((millis / 1000 + offset) / 60).mod(24L * 60).toInt()

    /** [millis] as this place's clock shows it: "07:42". */
    fun clock(millis: Long): String {
        val minutes = ((millis / 1000 + offset) / 60).mod(24L * 60).toInt()
        return "${(minutes / 60).toString().padStart(2, '0')}:${(minutes % 60).toString().padStart(2, '0')}"
    }

    /** Whether [millis] is on a Saturday or a Sunday in this place. */
    fun weekendAt(millis: Long): Boolean =
        // 1 January 1970 was a Thursday, the fourth day of a week that begins on Monday.
        ((millis / 1000 + offset).floorDiv(86_400L) + 3).mod(7L) >= 5

    /** The weekday of [day] in this place, short: "Mon". */
    fun weekday(day: Day): String {
        val number = (day.time / 1000 + offset + 43_200).floorDiv(86_400L)
        // 1 January 1970 was a Thursday.
        return WEEKDAYS[(number + 3).mod(7L).toInt()]
    }

    companion object {
        const val QUARTER = 900_000L
        const val HOUR = 3_600_000L
        const val DAY = 86_400_000L
        private val WEEKDAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        private val WEEKDAYS_IN_FULL = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
    }
}

/** What the weather's servers are told of the program that asks them: its name and where it comes from. */
const val WEATHER_AGENT = "kpui-weather-example (+https://github.com/EST2374/kpui)"

/**
 * Where the weather comes from. [fetch] returns the forecast as the service sends it, so the
 * app can keep that text and read it again offline ([OpenMeteo.read]).
 */
interface WeatherService {
    /** The source as the app credits it. */
    val credit: String

    /** The forecast for [place], as text. */
    suspend fun fetch(place: Place): String

    /** Places whose name starts with [name], best first. */
    suspend fun search(name: String): List<Place>
}

/**
 * [Open-Meteo](https://open-meteo.com): forecasts from the national weather services (DWD,
 * GeoSphere Austria, Météo-France, NOAA and others) without an account or a key, free for
 * non-commercial use under CC BY 4.0, which [credit] honours. [get] fetches a URL and returns
 * its body; the platform does that off the UI thread.
 */
class OpenMeteo(
    private val get: suspend (url: String) -> String,
    private val language: String = systemLanguage,
) : WeatherService {
    override val credit: String = "Weather data by Open-Meteo.com (CC BY 4.0)"

    override suspend fun fetch(place: Place): String = get(forecastUrl(place))

    override suspend fun search(name: String): List<Place> {
        if (name.isBlank()) return emptyList()
        val url = "https://geocoding-api.open-meteo.com/v1/search?name=" +
            queryEncoded(name.trim()) + "&count=10&format=json&language=$language"
        return readPlaces(get(url))
    }

    companion object {
        /**
         * The forecast's URL for [place], [rounded][Place.rounded]: ten days, times as Unix
         * seconds, in the place's time zone.
         */
        fun forecastUrl(place: Place): String =
            "https://api.open-meteo.com/v1/forecast?" + place.rounded().let { "latitude=${it.latitude}&longitude=${it.longitude}" } +
                "&current=temperature_2m,apparent_temperature,relative_humidity_2m,is_day,precipitation,weather_code,wind_speed_10m" +
                "&hourly=temperature_2m,weather_code,precipitation_probability,is_day" +
                // Four hours of quarters: a forecast half an hour old still knows the next two.
                "&minutely_15=precipitation,snowfall&forecast_minutely_15=16" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,sunrise,sunset,uv_index_max" +
                "&timezone=auto&timeformat=unixtime&forecast_days=10"

        /** Reads a forecast that [fetched] at the moment given; throws for text that is not one. */
        fun read(text: String, fetched: Long): Forecast {
            val root = Json.parse(text) as Map<*, *>
            val offset = (root["utc_offset_seconds"] as? Number)?.toInt() ?: 0
            val current = root["current"] as Map<*, *>
            val now = Conditions(
                time = current.seconds("time"),
                temperature = current.number("temperature_2m"),
                feelsLike = current.number("apparent_temperature"),
                humidity = current.number("relative_humidity_2m").roundToInt(),
                wind = current.number("wind_speed_10m"),
                precipitation = current.number("precipitation"),
                kind = WeatherKind.of(current.number("weather_code").toInt()),
                day = current.number("is_day") != 0.0,
            )
            val hourly = root["hourly"] as Map<*, *>
            val hourTimes = hourly.list("time")
            val hours = hourTimes.indices.map { i ->
                Hour(
                    time = hourTimes.millis(i),
                    temperature = hourly.list("temperature_2m").at(i),
                    kind = WeatherKind.of(hourly.list("weather_code").at(i).toInt()),
                    rain = hourly.list("precipitation_probability").maybe(i)?.roundToInt(),
                    day = hourly.list("is_day").maybe(i)?.let { it != 0.0 } ?: true,
                )
            }
            val daily = root["daily"] as Map<*, *>
            val dayTimes = daily.list("time")
            val days = dayTimes.indices.map { i ->
                Day(
                    time = dayTimes.millis(i),
                    kind = WeatherKind.of(daily.list("weather_code").at(i).toInt()),
                    high = daily.list("temperature_2m_max").at(i),
                    low = daily.list("temperature_2m_min").at(i),
                    rain = daily.list("precipitation_probability_max").maybe(i)?.roundToInt(),
                    sunrise = daily.list("sunrise").millis(i),
                    sunset = daily.list("sunset").millis(i),
                    uv = daily.list("uv_index_max").maybe(i),
                )
            }
            // Missing in the forecasts that were kept before the app asked for it.
            val quarterly = root["minutely_15"] as? Map<*, *> ?: emptyMap<Any?, Any?>()
            val quarterTimes = quarterly.list("time")
            val quarters = quarterTimes.indices.map { i ->
                RainStep(
                    // The service gives what fell in the quarter before its time.
                    time = quarterTimes.millis(i) - Forecast.QUARTER,
                    amount = quarterly.list("precipitation").at(i),
                    snow = quarterly.list("snowfall").at(i) > 0.0,
                )
            }
            return Forecast(fetched, offset, now, hours, days, quarters)
        }

        /** Reads the geocoding service's answer to a search. */
        fun readPlaces(text: String): List<Place> {
            val root = Json.parse(text) as? Map<*, *> ?: return emptyList()
            val results = root["results"] as? List<*> ?: return emptyList()
            return results.mapNotNull { item ->
                val place = item as? Map<*, *> ?: return@mapNotNull null
                val name = place["name"] as? String ?: return@mapNotNull null
                val region = listOfNotNull(place["admin1"] as? String, place["country"] as? String)
                    .filter { it != name }.distinct().joinToString(", ")
                Place(
                    name, region,
                    (place["latitude"] as? Number)?.toDouble() ?: return@mapNotNull null,
                    (place["longitude"] as? Number)?.toDouble() ?: return@mapNotNull null,
                )
            }
        }

        private fun Map<*, *>.number(key: String): Double = (this[key] as? Number)?.toDouble() ?: 0.0
        private fun Map<*, *>.seconds(key: String): Long = (number(key) * 1000).toLong()
        private fun Map<*, *>.list(key: String): List<*> = this[key] as? List<*> ?: emptyList<Any?>()
        private fun List<*>.at(i: Int): Double = (getOrNull(i) as? Number)?.toDouble() ?: 0.0
        private fun List<*>.maybe(i: Int): Double? = (getOrNull(i) as? Number)?.toDouble()
        private fun List<*>.millis(i: Int): Long = (at(i) * 1000).toLong()
    }
}

/**
 * Made-up weather in Open-Meteo's format for the desktop, the pictures and the tests: a few
 * places, and a forecast for each that depends only on the place and [now], so pictures do not
 * change between runs.
 */
class SampleWeather(private val now: () -> Long) : WeatherService {
    /** How many times [fetch] was asked. */
    var fetches = 0
        private set

    /** When set, [fetch] and [search] fail as without a connection. */
    var offline = false

    override val credit: String = "Sample weather, made up"

    override suspend fun fetch(place: Place): String {
        if (offline) throw IOException("offline")
        fetches++
        return forecastText(place, now())
    }

    override suspend fun search(name: String): List<Place> {
        if (offline) throw IOException("offline")
        val wanted = name.trim().lowercase()
        if (wanted.isEmpty()) return emptyList()
        return PLACES.filter { it.name.lowercase().startsWith(wanted) }
    }

    companion object {
        /** The places [search] finds. */
        val PLACES = listOf(
            Place("Vienna", "Vienna, Austria", 48.21, 16.37),
            Place("Graz", "Styria, Austria", 47.07, 15.44),
            Place("Innsbruck", "Tyrol, Austria", 47.26, 11.39),
            Place("Berlin", "Germany", 52.52, 13.41),
            Place("Lisbon", "Portugal", 38.72, -9.14),
            Place("London", "England, United Kingdom", 51.51, -0.13),
            Place("New York", "New York, United States", 40.71, -74.01),
        )

        private val CODES = intArrayOf(2, 3, 61, 1, 0, 80, 3, 71, 2, 45)

        /**
         * A forecast for [place] at [now], as Open-Meteo would send it. [rain] is what falls in
         * each quarter of an hour from [now] on, in mm; without it, what goes with the weather.
         */
        fun forecastText(place: Place, now: Long, rain: List<Double>? = null): String {
            val offset = (place.longitude / 15).roundToInt() * 3600
            val seed = (place.latitude * 7 + place.longitude * 3).roundToInt()
            val nowSeconds = now / 1000
            val midnight = (nowSeconds + offset).floorDiv(86_400L) * 86_400 - offset
            // Colder to the north, a day's swing of eight degrees, warmest at three.
            val base = 24 - place.latitude * 0.38
            fun temperatureAt(seconds: Long): Double {
                val hour = ((seconds + offset) / 3600).mod(24L).toDouble()
                val dayIndex = (seconds - midnight).floorDiv(86_400L)
                return base + 4 * sin((hour - 9) / 24 * 2 * PI) + 2 * cos((dayIndex + seed) * 1.3)
            }
            fun codeAt(dayIndex: Long, hour: Int): Int = CODES[(dayIndex + seed + hour / 8).mod(CODES.size.toLong()).toInt()]
            fun round(v: Double): Double = (v * 10).roundToInt() / 10.0
            val hourTimes = (0 until 240).map { midnight + it * 3600L }
            val dayTimes = (0 until 10).map { midnight + it * 86_400L }
            val nowHour = ((nowSeconds + offset) / 3600).mod(24L).toInt()
            val code = codeAt(0, nowHour)
            val sunrise = { d: Long -> d + 7 * 3600 + 25 * 60 }
            val sunset = { d: Long -> d + 16 * 3600 + 2 * 60 }
            val day = { s: Long -> val h = ((s + offset) / 3600).mod(24L); h in 7..15 }
            val temperature = round(temperatureAt(nowSeconds))
            // A shower that is over after an hour and a half, where it is wet now.
            val quarters = rain ?: List(16) { if (WeatherKind.of(code).wet && it < 6) round(0.3 + 0.9 * sin((it + 1) / 7.0 * PI)) else 0.0 }
            val quarterTimes = quarters.indices.map { (nowSeconds / 900 + it + 1) * 900 }
            val snows = WeatherKind.of(code) == WeatherKind.Snow
            return buildString {
                append("{\"latitude\":${place.latitude},\"longitude\":${place.longitude},\"utc_offset_seconds\":$offset,")
                append("\"current\":{\"time\":${nowSeconds / 900 * 900},\"temperature_2m\":$temperature,")
                append("\"apparent_temperature\":${round(temperature - 3.2)},\"relative_humidity_2m\":${70 + seed.mod(25)},")
                append("\"is_day\":${if (day(nowSeconds)) 1 else 0},\"precipitation\":${if (WeatherKind.of(code).wet) 0.4 else 0.0},")
                append("\"weather_code\":$code,\"wind_speed_10m\":${round(8 + seed.mod(17).toDouble())}},")
                append("\"hourly\":{\"time\":[${hourTimes.joinToString(",")}],")
                append("\"temperature_2m\":[${hourTimes.joinToString(",") { round(temperatureAt(it)).toString() }}],")
                append("\"weather_code\":[${hourTimes.mapIndexed { i, _ -> codeAt(i / 24L, i % 24) }.joinToString(",")}],")
                append("\"precipitation_probability\":[${hourTimes.mapIndexed { i, _ -> if (WeatherKind.of(codeAt(i / 24L, i % 24)).wet) 40 + (i * 7) % 50 else (i * 3) % 12 }.joinToString(",")}],")
                append("\"is_day\":[${hourTimes.joinToString(",") { if (day(it)) "1" else "0" }}]},")
                append("\"minutely_15\":{\"time\":[${quarterTimes.joinToString(",")}],\"precipitation\":[${quarters.joinToString(",")}],")
                append("\"snowfall\":[${quarters.joinToString(",") { if (snows) "${round(it * 0.7)}" else "0.0" }}]},")
                append("\"daily\":{\"time\":[${dayTimes.joinToString(",")}],")
                append("\"weather_code\":[${dayTimes.indices.joinToString(",") { codeAt(it.toLong(), 12).toString() }}],")
                append("\"temperature_2m_max\":[${dayTimes.joinToString(",") { round(temperatureAt(it + 15 * 3600)).toString() }}],")
                append("\"temperature_2m_min\":[${dayTimes.joinToString(",") { round(temperatureAt(it + 3 * 3600)).toString() }}],")
                append("\"precipitation_probability_max\":[${dayTimes.indices.joinToString(",") { if (WeatherKind.of(codeAt(it.toLong(), 12)).wet) "${60 + it * 3}" else "${it * 2}" }}],")
                append("\"sunrise\":[${dayTimes.joinToString(",") { sunrise(it).toString() }}],")
                append("\"sunset\":[${dayTimes.joinToString(",") { sunset(it).toString() }}],")
                append("\"uv_index_max\":[${dayTimes.indices.joinToString(",") { "${1 + it % 3}.0" }}]}}")
            }
        }
    }
}

/** How temperatures are written: degrees Celsius or Fahrenheit. */
enum class TemperatureUnit(val label: String) {
    Celsius("°C"),
    Fahrenheit("°F"),
}

/** How wind speeds are written. */
enum class WindUnit(val label: String) {
    KilometresPerHour("km/h"),
    MetresPerSecond("m/s"),
    MilesPerHour("mph"),
    Knots("kn"),
}

/** How rain and snow are measured. */
enum class PrecipitationUnit(val label: String) {
    Millimetres("mm"),
    Inches("in"),
}

/**
 * The units the user reads the weather in (W5). The forecasts stay in the service's metric
 * units, as they were kept; only what is written changes, so a change shows at once, also
 * offline, and on the widgets the next time they are drawn.
 */
data class WeatherUnits(
    val temperature: TemperatureUnit = TemperatureUnit.Celsius,
    val wind: WindUnit = WindUnit.KilometresPerHour,
    val precipitation: PrecipitationUnit = PrecipitationUnit.Millimetres,
) {
    /** A temperature given in °C, in whole degrees of [temperature]: "−3°" with a real minus. */
    fun degrees(celsius: Double): String {
        val value = if (temperature == TemperatureUnit.Fahrenheit) celsius * 9.0 / 5.0 + 32.0 else celsius
        val whole = value.roundToInt()
        return if (whole < 0) "−${-whole}°" else "$whole°"
    }

    /** A wind speed given in km/h, in whole units of [wind]. */
    fun wind(kmh: Double): String {
        val value = when (wind) {
            WindUnit.KilometresPerHour -> kmh
            WindUnit.MetresPerSecond -> kmh / 3.6
            WindUnit.MilesPerHour -> kmh / 1.609344
            WindUnit.Knots -> kmh / 1.852
        }
        return "${value.roundToInt()} ${wind.label}"
    }

    /** An amount of rain or snow given in mm: tenths of a millimetre, or hundredths of an inch. */
    fun precipitation(mm: Double): String = when (precipitation) {
        PrecipitationUnit.Millimetres -> "${(mm * 10).roundToInt() / 10.0} mm"
        PrecipitationUnit.Inches -> {
            val hundredths = (mm / 25.4 * 100).roundToInt()
            "${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')} in"
        }
    }

    /** The units as one line of the settings. */
    fun line(): String = "${temperature.name},${wind.name},${precipitation.name}"

    companion object {
        /** The units a [line] holds; what it lacks, or does not know, stays metric. */
        fun read(line: String?): WeatherUnits {
            val parts = line?.split(",").orEmpty()
            return WeatherUnits(
                TemperatureUnit.entries.firstOrNull { it.name == parts.getOrNull(0) } ?: TemperatureUnit.Celsius,
                WindUnit.entries.firstOrNull { it.name == parts.getOrNull(1) } ?: WindUnit.KilometresPerHour,
                PrecipitationUnit.entries.firstOrNull { it.name == parts.getOrNull(2) } ?: PrecipitationUnit.Millimetres,
            )
        }
    }
}
