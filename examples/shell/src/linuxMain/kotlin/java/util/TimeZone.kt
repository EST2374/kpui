package java.util

import dev.kpui.shell.environment
import kotlin.concurrent.AtomicReference
import kotlin.time.Instant
import kotlinx.datetime.offsetAt

/**
 * A time zone by its name, such as `Europe/Vienna`, by Java's name, for the calendar's code. The
 * rules are kotlinx-datetime's, which reads the system's own in `/usr/share/zoneinfo`: the changes
 * there were, and for later years the rule at a file's end.
 */
class TimeZone private constructor(
    val id: String,
    private val zone: kotlinx.datetime.TimeZone,
) {
    /** How far the zone's clocks are ahead of UTC at [millis], in milliseconds. */
    fun getOffset(millis: Long): Int = zone.offsetAt(Instant.fromEpochMilliseconds(millis)).totalSeconds * 1000

    override fun equals(other: Any?): Boolean = other is TimeZone && other.id == id
    override fun hashCode(): Int = id.hashCode()
    override fun toString(): String = id

    companion object {
        private val UTC = TimeZone("UTC", kotlinx.datetime.TimeZone.UTC)

        private val ids: Array<String> by lazy { (kotlinx.datetime.TimeZone.availableZoneIds + "UTC").sorted().toTypedArray() }

        // Every event of a calendar names its zone, and the library reads the zone's file each time it is
        // asked: a zone read once is kept. The calendars are read on a thread of their own.
        private val read = AtomicReference<Map<String, TimeZone>>(emptyMap())

        /** The zone called [id]; UTC when there is none of that name, as Java does. */
        fun getTimeZone(id: String): TimeZone {
            read.value[id]?.let { return it }
            val zone = named(id) ?: UTC
            while (true) {
                val before = read.value
                if (read.compareAndSet(before, before + (id to zone))) return zone
            }
        }

        // A name is a path below the zones' folder to the library, so one that leads out of it is none.
        private fun named(id: String): TimeZone? {
            if (id.isEmpty() || id.startsWith("/") || ".." in id) return null
            return try {
                TimeZone(id, kotlinx.datetime.TimeZone.of(id))
            } catch (e: RuntimeException) {
                null
            }
        }

        /** The zone the computer is in. */
        fun getDefault(): TimeZone {
            // The C library goes by TZ before the system's setting, which the library does not look at.
            environment("TZ")?.removePrefix(":")?.let { set -> named(set)?.let { return it } }
            return try {
                kotlinx.datetime.TimeZone.currentSystemDefault().let { TimeZone(it.id, it) }
            } catch (e: RuntimeException) {
                UTC
            }
        }

        /** The names of all zones. */
        fun getAvailableIDs(): Array<String> = ids.copyOf()
    }
}
