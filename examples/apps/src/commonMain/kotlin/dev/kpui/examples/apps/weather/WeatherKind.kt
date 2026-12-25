package dev.kpui.examples.apps.weather

/**
 * The sky in a word, from the WMO weather codes that weather services report
 * (`weather_code`). [label] is what the app writes under the temperature.
 */
enum class WeatherKind(val label: String) {
    Clear("Clear"),
    MostlyClear("Mostly clear"),
    PartlyCloudy("Partly cloudy"),
    Overcast("Overcast"),
    Fog("Fog"),
    Drizzle("Drizzle"),
    Rain("Rain"),
    HeavyRain("Heavy rain"),
    FreezingRain("Freezing rain"),
    Showers("Showers"),
    Snow("Snow"),
    SnowShowers("Snow showers"),
    Thunder("Thunderstorm"),
    ;

    /** Whether it rains or snows: the app's hours show the chance of it. */
    val wet: Boolean get() = this >= Drizzle

    companion object {
        /** The kind of the WMO code [code]; codes it does not know count as overcast. */
        fun of(code: Int): WeatherKind = when (code) {
            0 -> Clear
            1 -> MostlyClear
            2 -> PartlyCloudy
            3 -> Overcast
            45, 48 -> Fog
            51, 53, 55 -> Drizzle
            56, 57, 66, 67 -> FreezingRain
            61, 63 -> Rain
            65 -> HeavyRain
            71, 73, 75, 77 -> Snow
            80, 81, 82 -> Showers
            85, 86 -> SnowShowers
            95, 96, 99 -> Thunder
            else -> Overcast
        }
    }
}
