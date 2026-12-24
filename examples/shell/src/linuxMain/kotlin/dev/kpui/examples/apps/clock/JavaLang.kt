package dev.kpui.examples.apps.clock

// What the calendar's code takes from the clock's, whose files need the rest of that app.

internal val WEEKDAY_SHORT = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

internal fun two(n: Int): String = if (n < 10) "0$n" else "$n"
