package dev.kpui.examples.platform

/**
 * A time zone by its name, such as `Europe/Vienna`, with the rules of its clocks: summer time, and
 * what its country changed over the years. On the JVM's desktop and on Android it is Java's own
 * `TimeZone`, so that the apps which still use Java's classes can hand theirs over as it is; on
 * Linux it is kotlinx-datetime's, which reads the system's zone files, and in a browser it asks the
 * browser. No rules of clocks are written here.
 *
 * There is nothing to construct: [zoneNamed], [systemZone] and [utcZone] give zones.
 */
expect abstract class Zone {
    /**
     * How far the zone's clocks are ahead of UTC at [millis] (milliseconds since 1970), in
     * milliseconds, summer time included. By the name Java's `TimeZone` has for it, since that
     * is this class on the JVM.
     */
    fun getOffset(millis: Long): Int
}

/** The zone's name, as the time zone database has it: `Europe/Vienna`, `UTC`. */
expect val Zone.name: String

/** The zone called [name]; UTC when there is none of that name, as Java has it. */
expect fun zoneNamed(name: String): Zone

/** The zone the device is in. Asked again each time, since a phone travels. */
expect val systemZone: Zone

/** The names of all zones this system knows. */
expect val zoneNames: List<String>

/** The zone without an offset. */
val utcZone: Zone get() = zoneNamed("UTC")

/** What the zone's clocks show at [millis], as if that were a moment in UTC: the wall time, to take year, day and hour from. */
fun Zone.wall(millis: Long): Long = millis + getOffset(millis)

/**
 * The moment at which the zone's clocks show the wall time [wall] (see [Zone.wall]). Where summer
 * time ends an hour is shown twice, and the second one is meant; where it begins an hour is
 * skipped, and a time in it is moved on by that hour, 2:30 to 3:30. Java's lenient calendars do
 * the same, which the apps counted with before.
 */
fun Zone.moment(wall: Long): Long {
    // A day on either side is past any change of the clocks next to this time.
    val before = getOffset(wall - DAY)
    val after = getOffset(wall + DAY)
    return if (getOffset(wall - after) == after) wall - after else wall - before
}

private const val DAY = 86_400_000L

/**
 * How numbers are written where the user lives: the sign before the fraction (`,` in Austria) and
 * the one between groups of three digits.
 */
data class NumberSigns(val decimal: Char, val group: Char)

/** The signs of the system's language and country. */
expect val systemNumberSigns: NumberSigns
