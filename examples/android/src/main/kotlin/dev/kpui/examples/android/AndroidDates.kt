package dev.kpui.examples.android

import android.content.Context
import dev.kpui.examples.apps.Dates
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * [Dates] in the phone's time zone, with its 12- or 24-hour clock. Day names are English, as
 * the rest of the app's text is.
 */
class AndroidDates(context: Context) : Dates {
    private val context = context.applicationContext

    override fun now(): Long = System.currentTimeMillis()

    override fun day(millis: Long): Long = Math.floorDiv(millis + TimeZone.getDefault().getOffset(millis), DAY)

    override fun dayName(day: Long): String = utc(if (sameYear(day)) "EEEE, d MMMM" else "EEEE, d MMMM yyyy").format(Date(day * DAY))

    override fun weekday(day: Long): String = utc("EEE").format(Date(day * DAY))

    override fun month(day: Long): String = utc("LLLL yyyy").format(Date(day * DAY))

    override fun shortDate(day: Long): String = utc(if (sameYear(day)) "d MMM" else "d MMM yyyy").format(Date(day * DAY))

    private fun sameYear(day: Long): Boolean {
        val year = utc("yyyy")
        return year.format(Date(day * DAY)) == year.format(Date(day(now()) * DAY))
    }

    // Day numbers are local days counted from 1970, so they are formatted as UTC.
    private fun utc(pattern: String) = SimpleDateFormat(pattern, Locale.ENGLISH).apply { timeZone = TimeZone.getTimeZone("UTC") }

    override fun time(millis: Long): String = android.text.format.DateFormat.getTimeFormat(context).format(Date(millis))

    private companion object {
        const val DAY = 86_400_000L
    }
}
