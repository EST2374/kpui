package dev.kpui.examples.messenger.web

import dev.kpui.Window
import dev.kpui.backend.SavePlace
import dev.kpui.examples.apps.Dates
import dev.kpui.examples.apps.SampleDates
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.TimeZone

/** Days and times where the browser is; their names are in English, as every text of the apps is. */
internal object BrowserDates : Dates {
    // [SampleDates] counts in UTC, so it is given the wall clock's time as if that were UTC.
    private fun wall(millis: Long) = millis + TimeZone.getDefault().getOffset(millis)
    private val names get() = SampleDates(wall(now()))

    override fun now(): Long = jsNow().toLong()
    override fun day(millis: Long): Long = names.day(wall(millis))
    override fun dayName(day: Long): String = names.dayName(day)
    override fun weekday(day: Long): String = names.weekday(day)
    override fun shortDate(day: Long): String = names.shortDate(day)
    override fun month(day: Long): String = names.month(day)
    override fun time(millis: Long): String {
        val time = names.time(wall(millis))
        if (jsHourCycle() in listOf("h23", "h24")) return time
        val hour = time.substringBefore(':').toInt()
        return "${(hour + 11) % 12 + 1}:${time.substringAfter(':')} ${if (hour < 12) "AM" else "PM"}"
    }
}

/** A file for the user is a download: the browser puts it where its downloads go, or asks where. */
internal object PageDownloads : SavePlace {
    override suspend fun save(window: Window, name: String, write: suspend (OutputStream) -> Unit): Boolean {
        // Whole in memory first: a download that fails halfway leaves nothing behind.
        val file = ByteArrayOutputStream()
        write(file)
        jsDownload(arrayOf(file.toByteArray()), name)
        return true
    }
}

private fun jsNow(): Double = js("Date.now()")

private fun jsHourCycle(): String = js("new Intl.DateTimeFormat(undefined, { hour: 'numeric' }).resolvedOptions().hourCycle || 'h23'")

private fun jsDownload(bytes: JsAny, name: String) {
    js(
        """{
            const address = URL.createObjectURL(new Blob([bytes]));
            const link = document.createElement('a');
            link.href = address;
            link.download = name;
            document.body.append(link);
            link.click();
            link.remove();
            setTimeout(() => URL.revokeObjectURL(address), 60000);
        }""",
    )
}
