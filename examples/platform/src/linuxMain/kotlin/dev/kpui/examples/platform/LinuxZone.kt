package dev.kpui.examples.platform

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toKString
import platform.linux.RADIXCHAR
import platform.linux.THOUSEP
import platform.linux.nl_langinfo_l
import platform.posix.LC_NUMERIC_MASK
import platform.posix.freelocale
import platform.posix.getenv
import platform.posix.newlocale
import platform.posix.readlink

/** A zone with the rules of its file in `/usr/share/zoneinfo`, where a Linux keeps them. */
actual abstract class Zone internal constructor(
    /** The zone's name. */
    internal val id: String,
) {
    internal abstract val rules: ZoneRules

    actual fun getOffset(millis: Long): Int = rules.offset(millis)

    override fun equals(other: Any?): Boolean = other is Zone && other.id == id
    override fun hashCode(): Int = id.hashCode()
    override fun toString(): String = id
}

private class FileZone(id: String, override val rules: ZoneRules) : Zone(id)

actual val Zone.name: String get() = id

private val zones = PosixFolder("/usr/share/zoneinfo")
private val lock = Lock()

// Every zone asked for is read once: the world clock asks for each of its rows in every frame.
private val read = HashMap<String, Zone>()
private val utc: Zone = FileZone("UTC", ZoneRules.UTC)

actual fun zoneNamed(name: String): Zone {
    if (name == "UTC" || name.isEmpty() || name.startsWith("/") || ".." in name) return utc
    lock.lock()
    try {
        return read.getOrPut(name) { fileOf(zones, name)?.let { FileZone(name, it) } ?: utc }
    } finally {
        lock.unlock()
    }
}

private fun fileOf(folder: Folder, path: String): ZoneRules? = try {
    ZoneRules.read(folder.read(path))
} catch (e: IOException) {
    null
}

actual val systemZone: Zone
    get() {
        // As the C library reads it: a name, with a colon before it or without, or a rule written out.
        getenv("TZ")?.toKString()?.removePrefix(":")?.takeIf { it.isNotEmpty() }?.let { named ->
            if (zones.exists(named) && !named.startsWith("/") && ".." !in named) return zoneNamed(named)
            ZoneRules.ofRule(named)?.let { return FileZone(named, it) }
        }
        val name = linkTarget("/etc/localtime")?.substringAfter("zoneinfo/", "")?.takeIf { it.isNotEmpty() }
        if (name != null) return zoneNamed(name)
        // A file that is no link has no name to go by; its rules still count.
        return fileOf(PosixFolder("/etc"), "localtime")?.let { FileZone("Local", it) } ?: utc
    }

private fun linkTarget(path: String): String? = memScoped {
    val size = 4096
    val target = allocArray<ByteVar>(size)
    val length = readlink(path, target, (size - 1).convert()).toInt()
    if (length <= 0) null else target.toKString().take(length)
}

actual val zoneNames: List<String> by lazy {
    val found = ArrayList<String>()
    fun look(path: String) {
        for (entry in zones.list(path).orEmpty()) {
            // Zones begin with a capital letter; `posix`, `right` and the tables beside them do not.
            if (!entry.name[0].isUpperCase() || '.' in entry.name) continue
            val below = if (path.isEmpty()) entry.name else "$path/${entry.name}"
            if (entry.isFolder) look(below) else found += below
        }
    }
    look("")
    (found + "UTC").distinct().sorted()
}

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
