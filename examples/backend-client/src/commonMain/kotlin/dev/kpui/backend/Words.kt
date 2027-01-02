package dev.kpui.backend

import dev.kpui.DateNames
import java.util.Calendar

// How the account's pages write days, sizes and ages. The apps that show these pages write them the
// same way (Dates.shortDate and formatSize in examples/apps); this module lies below them and cannot ask.

/** A day the server names, "2026-11-30" or a moment on it, short: "30 Nov", with its year when that is not the one of [now]. */
internal fun dayWords(iso: String, now: Long): String {
    val parts = iso.take(10).split('-').mapNotNull { it.toIntOrNull() }
    if (parts.size != 3 || parts[1] !in 1..12) return iso
    val (year, month, day) = parts
    val thisYear = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.YEAR)
    return "$day ${DateNames.English.shortMonths[month - 1]}" + if (year == thisYear) "" else " $year"
}

/** [bytes] in words: "830 B", "12 KB", "3.4 MB", "154 MB"; a kilobyte is 1000 bytes. */
internal fun sizeWords(bytes: Long): String {
    if (bytes < 1000) return "$bytes B"
    val units = listOf("KB", "MB", "GB", "TB")
    var value = bytes / 1000.0
    var unit = 0
    while (value >= 1000 && unit < units.lastIndex) {
        value /= 1000
        unit++
    }
    val text = if (value >= 100) value.toLong().toString() else ((value * 10).toLong() / 10.0).toString().removeSuffix(".0")
    return "$text ${units[unit]}"
}

/** How long ago [at] was: "just now", "25 min ago", "5 h ago", "3 days ago". */
internal fun agoWords(at: Long, now: Long): String {
    val minutes = ((now - at) / 60_000L).coerceAtLeast(0)
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 48 * 60 -> "${minutes / 60} h ago"
        else -> "${minutes / (24 * 60)} days ago"
    }
}
