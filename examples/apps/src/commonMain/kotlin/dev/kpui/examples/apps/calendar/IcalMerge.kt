package dev.kpui.examples.apps.calendar

/**
 * Two versions of one iCalendar object put together, as kpui-backend's contract asks for
 * (`CalendarItemPayload`): part by part and property by property against the version both were
 * made from, a changed time of a series being known by its `RECURRENCE-ID`.
 */
internal object IcalMerge {
    /** [local] and [remote], both made from [base], in one; `null` where both changed the same thing, or one of them cannot be read. */
    fun merge(base: String, local: String, remote: String): String? {
        if (local == remote || local == base) return remote
        if (remote == base) return local
        val merged = component(ICalendar.parse(base) ?: return null, ICalendar.parse(local) ?: return null, ICalendar.parse(remote) ?: return null)
        return merged?.let(ICalendar::write)
    }

    private fun component(base: IcalComponent, local: IcalComponent, remote: IcalComponent): IcalComponent? {
        if (local == remote || local == base) return remote
        if (remote == base) return local
        // The lines of the server's version stay where they are; what is new here comes after them.
        val lines = LinkedHashMap<String, List<IcalLine>>()
        val b = base.lines.groupBy(::group)
        val l = local.lines.groupBy(::group)
        val r = remote.lines.groupBy(::group)
        for (name in r.keys + l.keys) {
            lines[name] = lines(name, b[name].orEmpty(), l[name].orEmpty(), r[name].orEmpty()) ?: return null
        }
        val children = LinkedHashMap<String, List<IcalComponent>>()
        val bc = base.children.groupBy(::key)
        val lc = local.children.groupBy(::key)
        val rc = remote.children.groupBy(::key)
        for (key in rc.keys + lc.keys) {
            val was = bc[key].orEmpty()
            val here = lc[key].orEmpty()
            val there = rc[key].orEmpty()
            children[key] = when {
                here == there || here == was -> there
                there == was -> here
                // Alarms have no name to know them by: they are one list.
                key == ALARMS || was.size != 1 || here.size != 1 || there.size != 1 -> return null
                else -> listOf(component(was[0], here[0], there[0]) ?: return null)
            }
        }
        return IcalComponent(remote.name, lines.values.flatten(), children.values.flatten())
    }

    private fun lines(name: String, base: List<IcalLine>, local: List<IcalLine>, remote: List<IcalLine>): List<IcalLine>? = when {
        local == remote || local == base -> remote
        remote == base -> local
        // Written anew with every change: the later one is right for both.
        name in STAMPS -> listOf(maxOf(local.lastOrNull() ?: return remote, remote.lastOrNull() ?: return local, compareBy { it.value.trim().padStart(20, '0') }))
        // When it was made, where the program that made it did not say: any will do.
        name == "CREATED" -> remote
        // Ticked off on both devices, a minute apart: done is done.
        name == "STATUS" && local.any { it.name == "COMPLETED" } && remote.any { it.name == "COMPLETED" } -> remote
        // Each of the two took times out of the series: all of them are out.
        name == "EXDATE" -> {
            val was = base.flatMap(::dates)
            val here = local.flatMap(::dates)
            val there = remote.flatMap(::dates)
            (there.filter { it in here || it !in was } + here.filter { it !in was && it !in there }).map { IcalLine(it.first, it.second) }
        }
        else -> null
    }

    private fun dates(line: IcalLine): List<Pair<String, String>> = line.value.split(',').map { line.head to it.trim() }

    // What belongs together: when an event is and how it repeats make sense only as one.
    private fun group(line: IcalLine): String = if (line.name in TIMES) "DTSTART" else if (line.name in DONE) "STATUS" else line.name

    private fun key(component: IcalComponent): String = when (component.name) {
        "VALARM" -> ALARMS
        "VTIMEZONE" -> "VTIMEZONE " + component.line("TZID")?.value?.trim()
        else -> component.name + " " + component.line("RECURRENCE-ID")?.let { it.head + it.value.trim() }.orEmpty()
    }

    private const val ALARMS = "VALARM"
    private val STAMPS = setOf("DTSTAMP", "LAST-MODIFIED", "SEQUENCE")
    private val TIMES = setOf("DTSTART", "DTEND", "DUE", "DURATION", "RRULE", "RDATE")
    private val DONE = setOf("STATUS", "COMPLETED", "PERCENT-COMPLETE")
}
