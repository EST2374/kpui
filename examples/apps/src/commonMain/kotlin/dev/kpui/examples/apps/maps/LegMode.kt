package dev.kpui.examples.apps.maps

import dev.kpui.Color
import dev.kpui.rgb

/** What a leg of a route is travelled with: walking, a vehicle of one's own, or a line of public transport. */
enum class LegMode(val label: String, val transit: Boolean = true) {
    Walk("Walk", transit = false),
    Bike("Bike", transit = false),
    Car("Car", transit = false),
    HighSpeedRail("High-speed train"),
    LongDistance("Train"),
    NightRail("Night train"),
    RegionalRail("Regional train"),
    Suburban("Suburban train"),
    Subway("Underground"),
    Tram("Tram"),
    Bus("Bus"),
    Coach("Coach"),
    Ferry("Ferry"),
    Lift("Cable car"),
    Other("Line"),
    ;

    /** The colour of a line that names none: one per kind, calm enough to carry white type. */
    val color: Color
        get() = when (this) {
            Walk -> rgb(0x5F6B73)
            Bike -> rgb(0x2E7D5B)
            Car -> rgb(0x3B5BA9)
            HighSpeedRail, LongDistance, NightRail -> rgb(0x9A1B2F)
            RegionalRail, Suburban -> rgb(0x2C6FB0)
            Subway -> rgb(0x1D4F91)
            Tram -> rgb(0xC0392B)
            Bus, Coach -> rgb(0x6A3D9A)
            Ferry -> rgb(0x0E7C86)
            Lift, Other -> rgb(0x4E5A62)
        }

    /** What MOTIS calls this mode, where it has several names the plainest: [of] reads it back. */
    internal val motis: String
        get() = when (this) {
            Walk -> "WALK"
            Bike -> "BIKE"
            Car -> "CAR"
            HighSpeedRail -> "HIGHSPEED_RAIL"
            LongDistance -> "LONG_DISTANCE"
            NightRail -> "NIGHT_RAIL"
            RegionalRail -> "REGIONAL_RAIL"
            Suburban -> "SUBURBAN"
            Subway -> "SUBWAY"
            Tram -> "TRAM"
            Bus -> "BUS"
            Coach -> "COACH"
            Ferry -> "FERRY"
            Lift -> "AERIAL_LIFT"
            Other -> "OTHER"
        }

    companion object {
        /** The mode MOTIS names [name]; [Other] for one this app does not know. */
        fun of(name: String?): LegMode = when (name) {
            "WALK" -> Walk
            "BIKE", "BIKE_SHARING", "BIKE_TO_PARK", "SCOOTER_SHARING" -> Bike
            "CAR", "CAR_PARKING", "CAR_DROPOFF", "CAR_SHARING", "CAR_HAILING", "RIDE_SHARING", "FLEX", "ODM" -> Car
            "HIGHSPEED_RAIL" -> HighSpeedRail
            "LONG_DISTANCE", "RAIL" -> LongDistance
            "NIGHT_RAIL" -> NightRail
            "REGIONAL_FAST_RAIL", "REGIONAL_RAIL" -> RegionalRail
            "SUBURBAN", "METRO" -> Suburban
            "SUBWAY" -> Subway
            "TRAM", "CABLE_CAR" -> Tram
            "BUS", "TROLLEYBUS" -> Bus
            "COACH" -> Coach
            "FERRY" -> Ferry
            "AERIAL_LIFT", "FUNICULAR" -> Lift
            else -> Other
        }
    }
}
