package dev.kpui.examples.platform

import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.cinterop.toKString
import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt
import platform.linux.RADIXCHAR
import platform.linux.THOUSEP
import platform.linux.nl_langinfo_l
import platform.posix.LC_NUMERIC_MASK
import platform.posix.freelocale
import platform.posix.getenv
import platform.posix.newlocale

/** A zone with the rules kotlinx-datetime reads from the system's zone files, `/usr/share/zoneinfo`. */
actual abstract class Zone internal constructor(
    /** The zone's name. */
    internal val id: String,
) {
    /** The offset at [millis], asked of the library. */
    internal abstract fun asked(millis: Long): Int

    actual fun getOffset(millis: Long): Int = asked(millis)

    override fun equals(other: Any?): Boolean = other is Zone && other.id == id
    override fun hashCode(): Int = id.hashCode()
    override fun toString(): String = id
}

private class LibraryZone(id: String, private val zone: TimeZone) : Zone(id) {
    override fun asked(millis: Long): Int = zone.offsetAt(Instant.fromEpochMilliseconds(millis)).totalSeconds * 1000
}

actual val Zone.name: String get() = id

private val lock = Lock()

// Every zone asked for is read once: the world clock asks for each of its rows in every frame.
private val read = HashMap<String, Zone>()
private val utc: Zone = LibraryZone("UTC", TimeZone.UTC)

actual fun zoneNamed(name: String): Zone = kept(name) { libraryZone(name)?.let { LibraryZone(name, it) } ?: utc }

private inline fun kept(name: String, make: () -> Zone): Zone {
    lock.lock()
    try {
        return read.getOrPut(name, make)
    } finally {
        lock.unlock()
    }
}

// A name is a path below the zones' folder to the library, so one that leads out of it is none. A file
// that is no zone's, or a damaged one, is refused by the library in more than one way.
private fun libraryZone(name: String): TimeZone? {
    if (name.isEmpty() || name.startsWith("/") || ".." in name) return null
    return try {
        TimeZone.of(name)
    } catch (e: RuntimeException) {
        null
    }
}

// What the C library makes of TZ where that is no zone's name but a rule written out
// (CET-1CEST,M3.5.0,M10.5.0/3), as small systems without zone files have it: the library reads no
// rules, and the system's clock goes by the C library anyway.
private class SettingZone(id: String) : Zone(id) {
    override fun asked(millis: Long): Int = systemClock.offset(millis).toInt()
}

// The library reads the system's setting and the zone's file at every call, 44 µs on a desktop, and
// the clock asks many times in a frame: one answer serves for a second, while TZ says the same.
private var systemSetting: String? = null
private var systemAsked: TimeMark? = null
private var system: Zone = utc

actual val systemZone: Zone
    get() {
        // The C library goes by TZ before the system's setting, a name with a colon before it or without.
        val setting = getenv("TZ")?.toKString()?.removePrefix(":").orEmpty()
        lock.lock()
        try {
            val asked = systemAsked
            if (asked != null && setting == systemSetting && asked.elapsedNow() < 1.seconds) return system
        } finally {
            lock.unlock()
        }
        val zone = settingZone(setting)
        lock.lock()
        try {
            system = zone
            systemSetting = setting
            systemAsked = TimeSource.Monotonic.markNow()
        } finally {
            lock.unlock()
        }
        return zone
    }

private fun settingZone(setting: String): Zone {
    if (setting == "UTC") return utc
    if (setting.isNotEmpty()) {
        val named = libraryZone(setting) ?: return SettingZone(setting)
        return kept(setting) { LibraryZone(setting, named) }
    }
    val zone = try {
        TimeZone.currentSystemDefault()
    } catch (e: RuntimeException) {
        return utc
    }
    return kept(zone.id) { LibraryZone(zone.id, zone) }
}

actual val zoneNames: List<String> by lazy { (TimeZone.availableZoneIds + "UTC").sorted() }

actual val systemNumberSigns: NumberSigns by lazy {
    // A locale of its own: setting the program's would change how every library in it reads numbers.
    val locale = newlocale(LC_NUMERIC_MASK, "", null) ?: return@lazy NumberSigns('.', ',')
    try {
        val decimal = nl_langinfo_l(RADIXCHAR, locale)?.toKString()?.firstOrNull() ?: '.'
        // The "C" locale groups with nothing; what is grouped here is grouped with the other sign then.
        val group = nl_langinfo_l(THOUSEP, locale)?.toKString()?.firstOrNull() ?: if (decimal == ',') '.' else ','
        NumberSigns(decimal, group)
    } finally {
        freelocale(locale)
    }
}
