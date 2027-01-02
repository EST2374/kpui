@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package dev.kpui.examples.platform

/**
 * A zone whose rules the browser knows. It also answers to the names Java's `TimeZone` has
 * ([id], and [getTimeZone], [getDefault] and [getAvailableIDs] of its companion), for the apps in
 * examples/isle-web that still use Java's classes: their `java.util.TimeZone` is this class.
 */
actual abstract class Zone internal constructor(
    /** The zone's name. */
    val id: String,
) {
    /** The offset at [millis], asked of the browser. */
    internal abstract fun asked(millis: Long): Int

    actual fun getOffset(millis: Long): Int = asked(millis)

    override fun equals(other: Any?): Boolean = other is Zone && other.id == id
    override fun hashCode(): Int = id.hashCode()
    override fun toString(): String = id

    /** What Java's `TimeZone` has beside its zones. */
    companion object {
        /** [zoneNamed]. */
        fun getTimeZone(id: String): Zone = zoneNamed(id)

        /** [systemZone]. */
        fun getDefault(): Zone = systemZone

        /** [zoneNames]. */
        fun getAvailableIDs(): Array<String> = zoneNames.toTypedArray()
    }
}

private class BrowserZone(id: String) : Zone(id) {
    // Asking the browser takes some microseconds, and the clock and the calendar ask all the time.
    // Clocks change on a quarter of an hour, so one answer serves for the quarter it is in.
    private val offsets = HashMap<Long, Int>()
    private val format by lazy { zoneFormat(id) }

    override fun asked(millis: Long): Int {
        if (id == "UTC") return 0
        if (offsets.size > 10_000) offsets.clear()
        return offsets.getOrPut(millis.floorDiv(QUARTER)) { zoneOffset(format, millis.floorDiv(QUARTER) * QUARTER.toDouble()).toInt() }
    }

    private companion object {
        const val QUARTER = 900_000L
    }
}

actual val Zone.name: String get() = id

private val zones = HashMap<String, Zone>()

actual fun zoneNamed(name: String): Zone = zones.getOrPut(name) { BrowserZone(if (name == "GMT" || !isZone(name)) "UTC" else name) }

actual val systemZone: Zone get() = zoneNamed(ownZone())

actual val zoneNames: List<String> by lazy { (zoneIds().split(' ') + "UTC").distinct() }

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

actual val systemNumberSigns: NumberSigns
    get() = NumberSigns(numberPart("decimal").firstOrNull() ?: '.', numberPart("group").firstOrNull() ?: ',')

// What the browser puts into 12,345.6 for the part of the given type.
private fun numberPart(type: String): String =
    js("(new Intl.NumberFormat().formatToParts(12345.6).find(p => p.type === type) || { value: '' }).value")
