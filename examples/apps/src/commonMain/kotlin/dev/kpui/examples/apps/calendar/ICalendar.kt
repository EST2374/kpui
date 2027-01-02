package dev.kpui.examples.apps.calendar

import dev.kpui.CalendarDate
import dev.kpui.examples.apps.clock.two
import dev.kpui.examples.platform.Zone
import dev.kpui.examples.platform.name
import dev.kpui.examples.platform.zoneNamed
import dev.kpui.examples.platform.zoneNames
import kotlin.math.abs

/**
 * One line of an iCalendar object (RFC 5545), unfolded: [head] is what is before the colon, the
 * name with its parameters as they were written (`DTSTART;TZID=Europe/Vienna`), [value] the rest.
 */
data class IcalLine(val head: String, val value: String) {
    /** The property's name, in upper case. */
    val name: String get() = head.substringBefore(';').uppercase()

    /** The value of the parameter [name], without its quotes, or `null`. */
    fun parameter(name: String): String? = split(head, ';').drop(1)
        .firstOrNull { it.substringBefore('=').trim().equals(name, ignoreCase = true) }
        ?.substringAfter('=', "")?.trim()?.removeSurrounding("\"")

    internal companion object {
        /** [text] cut at every [at] that is not between quotes. */
        fun split(text: String, at: Char): List<String> {
            if (at !in text) return listOf(text)
            val out = ArrayList<String>()
            var quoted = false
            var from = 0
            for (i in text.indices) {
                if (text[i] == '"') quoted = !quoted
                if (text[i] == at && !quoted) {
                    out += text.substring(from, i)
                    from = i + 1
                }
            }
            out += text.substring(from)
            return out
        }

        /** The line [text], or `null` when it has no colon that ends its name. */
        fun of(text: String): IcalLine? {
            val head = split(text, ':').first()
            return if (head.length == text.length || head.isBlank()) null else IcalLine(head, text.substring(head.length + 1))
        }
    }
}

/**
 * A part of an iCalendar object: the calendar itself, an event, an alarm, a time zone. It holds
 * every line, also those this app has no use for, so that an event another program wrote keeps
 * all it had when it is changed here.
 */
data class IcalComponent(val name: String, val lines: List<IcalLine>, val children: List<IcalComponent> = emptyList()) {
    /** The first line named [name], or `null`. */
    fun line(name: String): IcalLine? = lines.firstOrNull { it.name == name }

    /** Every line named [name]. */
    fun all(name: String): List<IcalLine> = lines.filter { it.name == name }

    /** The first line named [name] as text for people, its escapes undone. */
    fun text(name: String): String = line(name)?.let { ICalendar.unescape(it.value) }.orEmpty()

    /** It with [line] in the place of the lines of that name, or without them when [line] is `null`. */
    fun with(name: String, line: IcalLine?): IcalComponent {
        val at = lines.indexOfFirst { it.name == name }
        if (line == null) return if (at < 0) this else copy(lines = lines.filter { it.name != name })
        if (at < 0) return copy(lines = lines + line)
        return copy(lines = lines.filterIndexed { index, old -> index == at || old.name != name }.map { if (it.name == name) line else it })
    }

    /** It with the text [value] under [name]; an empty one takes the line away. */
    fun withText(name: String, value: String): IcalComponent =
        with(name, if (value.isEmpty()) null else IcalLine(name, ICalendar.escape(value)))

    /** It without the lines of these names. */
    fun without(vararg names: String): IcalComponent = copy(lines = lines.filter { it.name !in names })
}

/** Reading and writing iCalendar text, the format in which kpui-backend and every CalDAV server keep events. */
object ICalendar {
    /**
     * The one `VCALENDAR` in [text], or `null` when it is not that. A [lenient] reading passes over
     * lines that are none and what follows the end, as files on the web have them: for text that is
     * only read, since what is passed over is gone when it is written back.
     */
    fun parse(text: String, lenient: Boolean = false): IcalComponent? = read(text, lenient)?.takeIf { it.name == "VCALENDAR" }

    /** The one component in [text], of whatever name: vCards are written in the same lines. */
    fun read(text: String, lenient: Boolean = false): IcalComponent? {
        class Open(val name: String) {
            val lines = ArrayList<IcalLine>()
            val children = ArrayList<IcalComponent>()
        }
        val open = ArrayList<Open>()
        var root: IcalComponent? = null
        for (written in unfold(text)) {
            if (written.isBlank()) continue
            if (root != null) if (lenient) break else return null
            val line = IcalLine.of(written) ?: if (lenient) continue else return null
            when (line.name) {
                "BEGIN" -> if (open.size == MAX_DEPTH) return null else open += Open(line.value.trim().uppercase())
                "END" -> {
                    val done = open.removeLastOrNull()?.takeIf { it.name == line.value.trim().uppercase() } ?: return null
                    val component = IcalComponent(done.name, done.lines, done.children)
                    if (open.isEmpty()) root = component else open.last().children += component
                }
                else -> (open.lastOrNull() ?: return null).lines += line
            }
        }
        return root
    }

    private fun unfold(text: String): List<String> {
        val out = ArrayList<String>()
        val line = StringBuilder()
        var any = false
        for (raw in text.lineSequence()) {
            // `lineSequence` takes CRLF and LF alike.
            if (any && raw.isNotEmpty() && (raw[0] == ' ' || raw[0] == '\t')) {
                line.append(raw, 1, raw.length)
                continue
            }
            if (any) out += line.toString()
            line.setLength(0)
            line.append(raw)
            any = true
        }
        if (any) out += line.toString()
        return out
    }

    /** [component] as text, its lines folded at 75 bytes. */
    fun write(component: IcalComponent): String = StringBuilder().also { write(component, it) }.toString()

    private fun write(component: IcalComponent, out: StringBuilder) {
        fold("BEGIN:${component.name}", out)
        for (line in component.lines) fold(line.head + ":" + line.value, out)
        for (child in component.children) write(child, out)
        fold("END:${component.name}", out)
    }

    private fun fold(line: String, out: StringBuilder) {
        var bytes = 0
        var i = 0
        while (i < line.length) {
            // A character beyond the first 65,536 is two of Kotlin's, and four bytes.
            val two = line[i].isHighSurrogate() && i + 1 < line.length && line[i + 1].isLowSurrogate()
            val code = line[i].code
            val size = if (two) 4 else if (code < 0x80) 1 else if (code < 0x800) 2 else 3
            if (bytes + size > 75) {
                out.append("\r\n ")
                bytes = 1
            }
            out.append(line[i])
            if (two) out.append(line[i + 1])
            bytes += size
            i += if (two) 2 else 1
        }
        out.append("\r\n")
    }

    /** [text] as the value of a property that holds text. Characters that no iCalendar text may have are left out. */
    fun escape(text: String): String = buildString {
        for (c in text) when (c) {
            '\\', ';', ',' -> append('\\').append(c)
            '\n' -> append("\\n")
            '\t' -> append(c)
            else -> if (c >= ' ' && c != '\u007f') append(c)
        }
    }

    /** What the [value] of a text property says. */
    fun unescape(value: String): String {
        if ('\\' !in value) return value
        return buildString {
            var i = 0
            while (i < value.length) {
                val c = value[i++]
                if (c != '\\' || i == value.length) append(c) else {
                    val next = value[i++]
                    append(if (next == 'n' || next == 'N') '\n' else next)
                }
            }
        }
    }

    private const val MAX_DEPTH = 8
}

// ---------------------------------------------------------------------------------------------
// Times
// ---------------------------------------------------------------------------------------------

/** A time zone between moments and what a clock on the wall shows, both in seconds since 1970. */
internal interface IcalZone {
    /** The moment the clock shows [local]; as RFC 5545 has it for an hour that is skipped or comes twice. */
    fun utc(local: Long): Long

    /** What the clock shows at [utc]. */
    fun local(utc: Long): Long
}

internal object UtcZone : IcalZone {
    override fun utc(local: Long): Long = local
    override fun local(utc: Long): Long = utc
}

/** A zone the platform knows. */
internal class PlatformZone(val zone: Zone) : IcalZone {
    // As WallTime.millis, which counts minutes.
    override fun utc(local: Long): Long {
        val millis = local * 1000L
        val before = zone.getOffset(millis - 86_400_000L)
        val after = zone.getOffset(millis + 86_400_000L)
        val early = millis - before
        if (before == after || zone.getOffset(early) == before) return early.floorDiv(1000L)
        val late = millis - after
        return (if (zone.getOffset(late) == after) late else early).floorDiv(1000L)
    }

    override fun local(utc: Long): Long = utc + zone.getOffset(utc * 1000L) / 1000

    companion object {
        private val known: Set<String> by lazy { zoneNames.toHashSet() }

        /** The IANA zone [id] names, also behind the prefix of the program that wrote it (`/mozilla.org/.../Europe/Vienna`). */
        fun named(id: String): Zone? {
            var rest = id.trim().trim('/')
            while (true) {
                if (rest in known) return zoneNamed(rest)
                if ('/' !in rest) return null
                rest = rest.substringAfter('/')
            }
        }
    }
}

/** A zone as a `VTIMEZONE` describes it, for names only the program that wrote it knows ("W. Europe Standard Time"). */
internal class DescribedZone private constructor(private val parts: List<Part>) : IcalZone {
    private class Part(val start: Long, val before: Long, val offset: Long, val rule: RecurrenceRule?, val dates: List<Long>) {
        // The last time at or before [local] that this offset began.
        fun last(local: Long): Long? {
            if (local < start) return null
            val byRule = rule?.from(start, local - 800 * DAY, allDay = false)?.takeWhile { it != null && it <= local }?.lastOrNull()
            return (dates.filter { it <= local } + listOfNotNull(byRule, start)).max()
        }
    }

    // Which part holds at [at]: the one that began last, by its clock before it began.
    private fun begun(at: (Part) -> Long): Pair<Long, Part>? = parts.mapNotNull { part -> part.last(at(part))?.let { it to part } }.maxByOrNull { it.first - it.second.before }

    override fun utc(local: Long): Long {
        val (since, part) = begun { local } ?: return local - parts.minBy { it.start }.before
        // An hour that the change skips is counted as if it had not come yet.
        return local - if (local - since < part.offset - part.before) part.before else part.offset
    }

    override fun local(utc: Long): Long = utc + (begun { utc + it.before }?.second?.offset ?: parts.minBy { it.start }.before)

    companion object {
        private const val DAY = 86_400L

        fun of(component: IcalComponent): IcalZone? {
            val parts = component.children.mapNotNull { child ->
                val start = child.line("DTSTART")?.let { IcalTime.local(it.value.trim()) } ?: return@mapNotNull null
                val offset = child.line("TZOFFSETTO")?.let { offset(it.value) } ?: return@mapNotNull null
                Part(
                    start, child.line("TZOFFSETFROM")?.let { offset(it.value) } ?: offset, offset, child.line("RRULE")?.let { RecurrenceRule.parse(it.value) },
                    child.all("RDATE").flatMap { it.value.split(',') }.mapNotNull { IcalTime.local(it.trim().substringBefore('/')) },
                )
            }
            return if (parts.isEmpty()) null else DescribedZone(parts)
        }

        // "+0100", "-033000"
        private fun offset(text: String): Long? {
            val match = Regex("([+-])(\\d{2})(\\d{2})(\\d{2})?").matchEntire(text.trim()) ?: return null
            val (sign, hours, minutes, seconds) = match.destructured
            val size = hours.toLong() * 3600 + minutes.toLong() * 60 + (seconds.toLongOrNull() ?: 0L)
            return if (sign == "-") -size else size
        }
    }
}

/** How a time is written: a day, a moment in UTC, a time in a named zone, or one that means the clock wherever it is read. */
internal enum class TimeForm { Date, Utc, Zoned, Floating }

/**
 * A time of an event: [local] is what the clock shows in its [zone], in seconds since 1970; for
 * a day it is the day's midnight. [tzid] is the zone's name in the text when it has one.
 */
internal class IcalTime(val local: Long, val form: TimeForm, val zone: IcalZone, val tzid: String? = null) {
    val allDay: Boolean get() = form == TimeForm.Date

    /** The moment, or for a day its midnight as if it were in UTC. */
    val utc: Long by lazy(LazyThreadSafetyMode.PUBLICATION) { if (allDay) local else zone.utc(local) }

    /** The epoch day it is on, in its own zone. */
    val day: Long get() = local.floorDiv(86_400L)

    /** The same kind of time at [local]. */
    fun at(local: Long) = IcalTime(local, form, zone, tzid)

    /** The same kind of time at the moment [utc]. */
    fun atMoment(utc: Long) = at(if (allDay) utc else zone.local(utc))

    /** The minute the clock in [device] shows then; a day stays the day it is. */
    fun wall(device: IcalZone): Long = (if (allDay) local else device.local(utc)).floorDiv(60L)

    /** As iCalendar writes it: `20261222`, `20261222T140000`, with a `Z` in UTC. */
    fun text(): String = if (allDay) stamp(day) else moment(local) + if (form == TimeForm.Utc) "Z" else ""

    /** The property [name] with it. */
    fun line(name: String): IcalLine = IcalLine(name + parameters, text())

    /** What names its form in a property. */
    val parameters: String
        get() = when (form) {
            TimeForm.Date -> ";VALUE=DATE"
            TimeForm.Zoned -> ";TZID=" + if (tzid!!.any { it in ":;," }) "\"$tzid\"" else tzid
            else -> ""
        }

    companion object {
        /** `20261222` for an epoch day. */
        fun stamp(day: Long): String = CalendarDate.ofEpochDay(day).let { it.year.toString().padStart(4, '0') + two(it.month) + two(it.day) }

        /** `20261222T140000` for a local second. */
        fun moment(local: Long): String {
            val second = local.mod(86_400L).toInt()
            return stamp(local.floorDiv(86_400L)) + "T" + two(second / 3600) + two(second / 60 % 60) + two(second % 60)
        }

        /** The local second that `20261222` or `20261222T140000`, with or without a `Z`, names; `null` when it is neither. */
        fun local(text: String): Long? {
            if (text.length < 8 || (0 until 8).any { !text[it].isDigit() }) return null
            val month = text.substring(4, 6).toInt()
            val day = text.substring(6, 8).toInt()
            if (month !in 1..12 || day < 1) return null
            val first = CalendarDate(text.substring(0, 4).toInt(), month, 1)
            if (day > first.lengthOfMonth) return null
            val midnight = (first.epochDay + day - 1) * 86_400L
            if (text.length == 8) return midnight
            if (text.length !in 15..16 || text[8] != 'T' || (9 until 15).any { !text[it].isDigit() } || text.length == 16 && text[15] != 'Z') return null
            val hour = text.substring(9, 11).toInt()
            val minute = text.substring(11, 13).toInt()
            // A leap second counts as the one before it.
            val second = text.substring(13, 15).toInt().coerceAtMost(59)
            return if (hour > 23 || minute > 59) null else midnight + hour * 3600L + minute * 60L + second
        }
    }
}

/** The time zones of one iCalendar object by the names it gives them; times without one are in [device]. */
internal class IcalZones(private val root: IcalComponent, val device: IcalZone) {
    private val found = HashMap<String, IcalZone>()

    private fun zone(id: String): IcalZone = found.getOrPut(id) {
        val described = root.children.firstOrNull { it.name == "VTIMEZONE" && it.line("TZID")?.value?.trim() == id }
        (PlatformZone.named(id) ?: described?.line("X-LIC-LOCATION")?.let { PlatformZone.named(it.value) })?.let(::PlatformZone)
            ?: described?.let(DescribedZone::of) ?: device
    }

    /** The time [text] in a property with the zone [tzid]. */
    fun time(text: String, tzid: String?): IcalTime? {
        val local = IcalTime.local(text) ?: return null
        return when {
            text.length == 8 -> IcalTime(local, TimeForm.Date, UtcZone)
            text.endsWith('Z') -> IcalTime(local, TimeForm.Utc, UtcZone)
            tzid != null -> IcalTime(local, TimeForm.Zoned, zone(tzid), tzid)
            else -> IcalTime(local, TimeForm.Floating, device)
        }
    }

    /** The time of a property such as `DTSTART`. */
    fun time(line: IcalLine?): IcalTime? = line?.let { time(it.value.trim(), it.parameter("TZID")) }

    /** Every time of a property that takes several (`EXDATE`, `RDATE`); of a period its beginning. */
    fun times(line: IcalLine): List<IcalTime> {
        val tzid = line.parameter("TZID")
        return line.value.split(',').mapNotNull { time(it.trim().substringBefore('/'), tzid) }
    }
}

/** A length of time as iCalendar writes it (`PT1H30M`, `-P1D`): days of the calendar, and seconds. */
internal class IcalDuration(val days: Long, val seconds: Long) {
    /** All of it in seconds, a day as 24 hours. */
    val total: Long get() = days * 86_400L + seconds

    companion object {
        private val DURATION = Regex("([+-])?P(?:(\\d{1,6})W)?(?:(\\d{1,6})D)?(?:T(?:(\\d{1,6})H)?(?:(\\d{1,6})M)?(?:(\\d{1,9})S)?)?")

        fun parse(text: String): IcalDuration? {
            val match = DURATION.matchEntire(text.trim().uppercase()) ?: return null
            val sign = if (match.groupValues[1] == "-") -1L else 1L
            fun part(index: Int) = (match.groupValues[index].toLongOrNull() ?: 0L) * sign
            return IcalDuration(part(2) * 7 + part(3), part(4) * 3600 + part(5) * 60 + part(6))
        }

        /** [minutes] before the start, as the trigger of an alarm. */
        fun before(minutes: Int): String {
            val size = if (minutes < 0) -minutes else minutes
            val sign = if (minutes > 0) "-" else ""
            return when {
                size == 0 -> "PT0S"
                size % 1440 == 0 -> "${sign}P${size / 1440}D"
                size % 60 == 0 -> "${sign}PT${size / 60}H"
                else -> "${sign}PT${size}M"
            }
        }
    }
}

/**
 * The `VTIMEZONE` of a zone the platform knows, which an object that names the zone has to carry
 * (RFC 5545, 3.6.5): the offsets around [year], with a yearly rule for each when its changes
 * follow one, and the changes of the years to come one by one when they do not.
 */
internal fun describeZone(zone: Zone, year: Int): IcalComponent {
    // Every change from the year before on, as the moment and the offsets before and after.
    class Change(val at: Long, val before: Int, val after: Int)
    val changes = ArrayList<Change>()
    var day = CalendarDate(year - 1, 1, 1).epochDay * 86_400_000L
    val end = CalendarDate(year + 8, 1, 1).epochDay * 86_400_000L
    val first = day
    while (day < end) {
        val before = zone.getOffset(day)
        val after = zone.getOffset(day + 86_400_000L)
        if (before != after) {
            var low = day
            var high = day + 86_400_000L
            while (high - low > 1000L) {
                val middle = (low + high) / 2000L * 1000L
                if (zone.getOffset(middle) == before) low = middle else high = middle
            }
            changes += Change(high, before, after)
        }
        day += 86_400_000L
    }
    fun offset(millis: Int): String {
        val seconds = abs(millis / 1000)
        return (if (millis < 0) "-" else "+") + two(seconds / 3600) + two(seconds / 60 % 60) + if (seconds % 60 == 0) "" else two(seconds % 60)
    }
    val usual = (changes.map { it.before } + zone.getOffset(first)).min()
    fun part(start: Long, before: Int, after: Int, rule: String?, dates: List<Long>): IcalComponent {
        val lines = arrayListOf(
            IcalLine("DTSTART", IcalTime.moment(start)), IcalLine("TZOFFSETFROM", offset(before)), IcalLine("TZOFFSETTO", offset(after)),
        )
        if (rule != null) lines += IcalLine("RRULE", rule)
        if (dates.isNotEmpty()) lines += IcalLine("RDATE", dates.joinToString(",", transform = IcalTime::moment))
        return IcalComponent(if (after > usual) "DAYLIGHT" else "STANDARD", lines)
    }
    val parts = if (changes.isEmpty()) {
        val offset = zone.getOffset(first)
        listOf(part(0L, offset, offset, null, emptyList()))
    } else {
        changes.groupBy { it.before to it.after }.map { (offsets, same) ->
            // When the clock changed, by the clock before the change.
            val locals = same.map { (it.at + it.before) / 1000L }
            part(locals.first(), offsets.first, offsets.second, yearlyRule(locals), emptyList()).let { described ->
                if (described.line("RRULE") != null || locals.size == 1) described
                else part(locals.first(), offsets.first, offsets.second, null, locals.drop(1))
            }
        }
    }
    return IcalComponent("VTIMEZONE", listOf(IcalLine("TZID", zone.name)), parts)
}

// The rule changes that come every year on the same weekday of the same month follow, or null.
private fun yearlyRule(locals: List<Long>): String? {
    if (locals.size < 8) return null
    val dates = locals.map { CalendarDate.ofEpochDay(it.floorDiv(86_400L)) }
    val first = dates.first()
    if (dates.withIndex().any { (index, date) -> date.year != first.year + index || date.month != first.month || date.dayOfWeek != first.dayOfWeek }) return null
    if (locals.any { it.mod(86_400L) != locals.first().mod(86_400L) }) return null
    val weekday = Repeat.DAYS[first.dayOfWeek - 1]
    val nth = (1..4).firstOrNull { n -> dates.all { (it.day - 1) / 7 + 1 == n } } ?: if (dates.all { it.day + 7 > it.lengthOfMonth }) -1 else return null
    return "FREQ=YEARLY;BYMONTH=${first.month};BYDAY=$nth$weekday"
}
