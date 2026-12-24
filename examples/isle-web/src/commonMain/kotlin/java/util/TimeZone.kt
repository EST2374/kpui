package java.util

/**
 * A time zone by its name, such as `Europe/Vienna`, by Java's name. The browser knows the zones
 * and their rules.
 */
class TimeZone private constructor(val id: String) {
    // Asking the browser takes some microseconds, and the clock and the calendar ask all the time.
    // Clocks change on a quarter of an hour, so one answer serves for the quarter it is in.
    private val offsets = HashMap<Long, Int>()
    private val format by lazy { zoneFormat(id) }

    /** How far the zone's clocks are ahead of UTC at [millis], in milliseconds. */
    fun getOffset(millis: Long): Int {
        if (id == "UTC") return 0
        if (offsets.size > 10_000) offsets.clear()
        return offsets.getOrPut(millis.floorDiv(QUARTER)) { zoneOffset(format, millis.floorDiv(QUARTER) * QUARTER.toDouble()).toInt() }
    }

    /** The offset without summer time: the smaller one of this winter and this summer. */
    val rawOffset: Int
        get() {
            val now = java.lang.System.currentTimeMillis()
            return minOf(getOffset(now), getOffset(now + HALF_YEAR))
        }

    override fun equals(other: Any?): Boolean = other is TimeZone && other.id == id
    override fun hashCode(): Int = id.hashCode()
    override fun toString(): String = id

    companion object {
        private const val QUARTER = 900_000L
        private const val HALF_YEAR = 183 * 86_400_000L

        private val zones = HashMap<String, TimeZone>()
        private val ids: Array<String> by lazy { (zoneIds().split(' ') + "UTC").distinct().toTypedArray() }

        /** The zone called [id]; UTC when the browser knows none of that name, as Java does. */
        fun getTimeZone(id: String): TimeZone = zones.getOrPut(id) { TimeZone(if (id == "GMT" || !isZone(id)) "UTC" else id) }

        /** The zone the computer is in. */
        fun getDefault(): TimeZone = getTimeZone(ownZone())

        /** The names of all zones. */
        fun getAvailableIDs(): Array<String> = ids.copyOf()
    }
}

private fun ownZone(): String = js("Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC'")

private fun zoneIds(): String = js("Intl.supportedValuesOf ? Intl.supportedValuesOf('timeZone').join(' ') : (Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC')")

private fun isZone(id: String): Boolean =
    js("(() => { try { new Intl.DateTimeFormat('en-US', { timeZone: id }); return true; } catch (e) { return false; } })()")

private fun zoneFormat(id: String): JsAny = js(
    """new Intl.DateTimeFormat('en-US', {
        timeZone: id, hourCycle: 'h23', year: 'numeric', month: 'numeric', day: 'numeric',
        hour: 'numeric', minute: 'numeric', second: 'numeric', era: 'short',
    })""",
)

// The zone's wall clock at that moment, read as if it were UTC, less the moment.
private fun zoneOffset(format: JsAny, millis: Double): Double = js(
    """(() => {
        const parts = {};
        for (const part of format.formatToParts(new Date(millis))) parts[part.type] = part.value;
        const year = parts.era === 'BC' ? 1 - Number(parts.year) : Number(parts.year);
        const wall = new Date(0);
        wall.setUTCFullYear(year, Number(parts.month) - 1, Number(parts.day));
        wall.setUTCHours(Number(parts.hour), Number(parts.minute), Number(parts.second));
        return wall.getTime() - millis;
    })()""",
)
