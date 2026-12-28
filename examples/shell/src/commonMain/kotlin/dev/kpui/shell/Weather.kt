package dev.kpui.shell

import kotlin.math.roundToInt

/** The weather now and to come; temperatures in °C, wind in km/h. */
data class Weather(
    val place: String,
    val code: Int,
    val day: Boolean,
    val temperature: Int,
    val feels: Int,
    val wind: Int,
    val windFrom: Int,
    val uv: Float,
    val elevation: Int,
    val sunrise: String,
    val sunset: String,
    val days: List<WeatherDay>,
    val hours: List<WeatherHour>,
)

data class WeatherDay(val weekday: Int, val code: Int, val low: Int, val high: Int)

data class WeatherHour(val time: String, val code: Int, val temperature: Int)

/** The place the settings keep as name, latitude and longitude between tabs; null for a line that is none, as a file written by hand may hold. */
fun savedPlace(text: String?): Triple<String, Float, Float>? {
    val parts = text?.split('\t')?.takeIf { it.size == 3 } ?: return null
    return Triple(parts[0], parts[1].toFloatOrNull()?.takeIf { it.isFinite() } ?: return null, parts[2].toFloatOrNull()?.takeIf { it.isFinite() } ?: return null)
}

/** Open-Meteo's answer (open-meteo.com) for [place], or null if it is none. [hour] is "2026-12-21T23". */
fun parseWeather(json: String, place: String, hour: String): Weather? {
    val all = parseJson(json) ?: return null
    val now = all.at("current") ?: return null
    fun list(part: String, name: String) = (all.at(part, name) as? List<*>).orEmpty()
    fun whole(value: Any?) = (value as? Double)?.roundToInt() ?: 0
    val dates = list("daily", "time").filterIsInstance<String>()
    val days = dates.mapIndexed { i, date ->
        val (year, month, day) = date.split('-').map { it.toIntOrNull() ?: 1 }.takeIf { it.size == 3 } ?: listOf(1970, 1, 1)
        WeatherDay(
            weekdayOf(year, month, day), whole(list("daily", "weather_code").getOrNull(i)),
            whole(list("daily", "temperature_2m_min").getOrNull(i)), whole(list("daily", "temperature_2m_max").getOrNull(i)),
        )
    }
    val times = list("hourly", "time").filterIsInstance<String>()
    val first = times.indexOfFirst { it >= hour }.coerceAtLeast(0)
    val hours = (first until minOf(first + 24, times.size)).map { i ->
        WeatherHour(times[i].substringAfter('T'), whole(list("hourly", "weather_code").getOrNull(i)), whole(list("hourly", "temperature_2m").getOrNull(i)))
    }
    return Weather(
        place, whole(now.at("weather_code")), now.at("is_day") != 0.0, whole(now.at("temperature_2m")), whole(now.at("apparent_temperature")),
        whole(now.at("wind_speed_10m")), whole(now.at("wind_direction_10m")), (list("daily", "uv_index_max").firstOrNull() as? Double)?.toFloat() ?: 0f,
        whole(all.at("elevation")), (list("daily", "sunrise").firstOrNull() as? String).orEmpty().substringAfter('T'),
        (list("daily", "sunset").firstOrNull() as? String).orEmpty().substringAfter('T'), days, hours,
    )
}

/** What the WMO's code for the weather says. */
fun weatherText(code: Int): String = when (code) {
    0 -> "Clear"
    1 -> "Mostly clear"
    2 -> "Partly cloudy"
    3 -> "Overcast"
    45, 48 -> "Fog"
    in 51..57 -> "Drizzle"
    in 61..67 -> "Rain"
    in 71..77 -> "Snow"
    in 80..82 -> "Showers"
    85, 86 -> "Snow showers"
    in 95..99 -> "Thunderstorm"
    else -> "Unknown"
}

fun weatherIcon(code: Int, day: Boolean = true): String = when (code) {
    0, 1 -> if (day) ShellIcons.Sun else ShellIcons.Moon
    2, 3 -> ShellIcons.Cloud
    45, 48 -> ShellIcons.Fog
    in 71..77, 85, 86 -> ShellIcons.Snow
    in 95..99 -> ShellIcons.Storm
    else -> ShellIcons.Rain
}

/** Where wind from [degrees] comes from: "NW". */
fun compass(degrees: Int): String = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[((degrees.mod(360) + 22.5f) / 45f).toInt() % 8]

/**
 * Where a time zone's city is, from the lines of /usr/share/zoneinfo/zone1970.tab: "+4813+01620"
 * for Europe/Vienna is 48°13' north and 16°20' east. The nearest thing to a place that the
 * machine knows without asking anybody.
 */
fun placeOfZone(table: String, zone: String): Triple<String, Float, Float>? {
    val line = table.lineSequence().firstOrNull { !it.startsWith("#") && it.split('\t').getOrNull(2) == zone } ?: return null
    val parts = Regex("([+-])(\\d+)([+-])(\\d+)").matchEntire(line.split('\t')[1])?.groupValues ?: return null
    fun degrees(sign: String, digits: String, whole: Int): Float {
        val minutes = digits.substring(whole, whole + 2).toFloat()
        return (digits.take(whole).toFloat() + minutes / 60f) * if (sign == "-") -1f else 1f
    }
    return Triple(zone.substringAfterLast('/').replace('_', ' '), degrees(parts[1], parts[2], 2), degrees(parts[3], parts[4], 3))
}
