package java.util

/**
 * A moment as the clocks and calendars of a zone show it, by Java's name: the few fields the
 * apps use, counted as Java counts them (January is 0, Sunday is 1).
 */
class Calendar private constructor(private val zone: TimeZone, millis: Long) {
    /** The date and time shown, as milliseconds that would show it in UTC. */
    private var wall = millis + zone.getOffset(millis)

    /** Whether [wall] was set and may be a time the zone's clocks skip. */
    private var changed = false

    /** Only the lenient way is here: a time that does not exist moves on instead of failing. */
    var isLenient: Boolean = true

    var timeInMillis: Long = millis
        get() {
            if (changed) {
                field = momentOf(wall)
                wall = field + zone.getOffset(field)
                changed = false
            }
            return field
        }
        set(value) {
            field = value
            wall = value + zone.getOffset(value)
            changed = false
        }

    fun get(field: Int): Int {
        timeInMillis // Settles what was set.
        val day = wall.floorDiv(DAY)
        val inDay = wall.mod(DAY)
        return when (field) {
            YEAR -> date(day).first
            MONTH -> date(day).second
            DAY_OF_MONTH -> date(day).third
            // 1 January 1970 was a Thursday, 5.
            DAY_OF_WEEK -> (day + 4).mod(7) + 1
            HOUR_OF_DAY -> (inDay / HOUR).toInt()
            MINUTE -> (inDay / 60_000 % 60).toInt()
            SECOND -> (inDay / 1000 % 60).toInt()
            MILLISECOND -> (inDay % 1000).toInt()
            else -> throw IllegalArgumentException("Field $field is not here")
        }
    }

    /** Sets one field; several can be set before the time they make is asked for. */
    fun set(field: Int, value: Int) {
        val inDay = wall.mod(DAY)
        wall += when (field) {
            HOUR_OF_DAY -> (value - inDay / HOUR) * HOUR
            MINUTE -> (value - inDay / 60_000 % 60) * 60_000
            SECOND -> (value - inDay / 1000 % 60) * 1000
            MILLISECOND -> value - inDay % 1000
            else -> throw IllegalArgumentException("Field $field cannot be set here")
        }
        changed = true
    }

    /** Moves the date by [amount] days; the clock keeps its time. */
    fun add(field: Int, amount: Int) {
        require(field == DAY_OF_MONTH) { "Only days can be added here" }
        timeInMillis
        wall += amount * DAY
        changed = true
    }

    fun clone(): Any = Calendar(zone, timeInMillis)

    // An hour shown twice is the second one, an hour skipped the one after it: as Java has it.
    private fun momentOf(wall: Long): Long {
        val before = zone.getOffset(wall - DAY)
        val after = zone.getOffset(wall + DAY)
        return if (zone.getOffset(wall - after) == after) wall - after else wall - before
    }

    companion object {
        const val YEAR = 1
        const val MONTH = 2
        const val DAY_OF_MONTH = 5
        const val DAY_OF_WEEK = 7
        const val HOUR_OF_DAY = 11
        const val MINUTE = 12
        const val SECOND = 13
        const val MILLISECOND = 14

        private const val HOUR = 3_600_000L
        private const val DAY = 24 * HOUR

        /** Now, in [zone]. */
        fun getInstance(zone: TimeZone): Calendar = Calendar(zone, java.lang.System.currentTimeMillis())

        /** Year, month (from 0) and day of the month of a day counted from 1970 (Howard Hinnant's civil_from_days). */
        private fun date(day: Long): Triple<Int, Int, Int> {
            val z = day + 719_468
            val era = z.floorDiv(146_097L)
            val doe = z - era * 146_097
            val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
            val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
            val mp = (5 * doy + 2) / 153
            val month = (if (mp < 10) mp + 2 else mp - 10).toInt()
            return Triple((yoe + era * 400).toInt() + if (month < 2) 1 else 0, month, (doy - (153 * mp + 2) / 5 + 1).toInt())
        }
    }
}
