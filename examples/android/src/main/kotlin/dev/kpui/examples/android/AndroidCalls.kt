package dev.kpui.examples.android

import android.content.ContentResolver
import android.content.Context
import android.database.ContentObserver
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.CallLog.Calls
import dev.kpui.Subscription
import dev.kpui.examples.apps.phone.CallEntry
import dev.kpui.examples.apps.phone.CallSource
import dev.kpui.examples.apps.phone.CallType
import dev.kpui.examples.apps.phone.Dates
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The phone's call log from `CallLog.Calls` (needs `READ_CALL_LOG`), newest first, with the
 * contact's name the log keeps for each call.
 */
class AndroidCalls(context: Context) : CallSource {
    private val resolver = context.applicationContext.contentResolver

    override suspend fun calls(): List<CallEntry> = withContext(Dispatchers.IO) {
        val projection = arrayOf(
            Calls._ID, Calls.NUMBER, Calls.TYPE, Calls.DATE, Calls.DURATION, Calls.CACHED_NAME,
            Calls.NUMBER_PRESENTATION,
        )
        val order = "${Calls.DATE} DESC"
        // Years of calls are in the log; the list shows the latest, as the phone's own does.
        val cursor = if (Build.VERSION.SDK_INT >= 26) {
            val args = Bundle().apply {
                putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, order)
                putInt(ContentResolver.QUERY_ARG_LIMIT, LIMIT)
            }
            resolver.query(Calls.CONTENT_URI, projection, args, null)
        } else {
            resolver.query(Calls.CONTENT_URI, projection, null, null, "$order LIMIT $LIMIT")
        }
        val out = ArrayList<CallEntry>()
        cursor?.use { c ->
            while (c.moveToNext()) {
                // A hidden or unknown caller has no number to show or to call back.
                val number = if (c.getInt(6) == Calls.PRESENTATION_ALLOWED) c.getString(1).orEmpty() else ""
                out += CallEntry(
                    id = c.getLong(0),
                    number = number,
                    type = typeOf(c.getInt(2)),
                    at = c.getLong(3),
                    seconds = c.getInt(4),
                    name = c.getString(5)?.takeIf { it.isNotEmpty() },
                )
            }
        }
        out
    }

    override fun observe(onChange: () -> Unit): Subscription {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = onChange()
        }
        resolver.registerContentObserver(Calls.CONTENT_URI, true, observer)
        return Subscription { resolver.unregisterContentObserver(observer) }
    }

    private fun typeOf(type: Int): CallType = when (type) {
        Calls.OUTGOING_TYPE -> CallType.Outgoing
        Calls.MISSED_TYPE -> CallType.Missed
        Calls.VOICEMAIL_TYPE -> CallType.Voicemail
        Calls.REJECTED_TYPE -> CallType.Rejected
        Calls.BLOCKED_TYPE -> CallType.Blocked
        // Incoming, and answered on another device.
        else -> CallType.Incoming
    }

    private companion object {
        const val LIMIT = 500
    }
}

/**
 * [Dates] in the phone's time zone, with its 12- or 24-hour clock. Day names are English, as
 * the rest of the app's text is.
 */
class AndroidDates(context: Context) : Dates {
    private val context = context.applicationContext

    override fun now(): Long = System.currentTimeMillis()

    override fun day(millis: Long): Long = Math.floorDiv(millis + TimeZone.getDefault().getOffset(millis), DAY)

    override fun dayName(day: Long): String {
        val format = SimpleDateFormat("EEEE, d MMMM", Locale.ENGLISH)
        format.timeZone = TimeZone.getTimeZone("UTC")
        return format.format(Date(day * DAY))
    }

    override fun time(millis: Long): String = android.text.format.DateFormat.getTimeFormat(context).format(Date(millis))

    private companion object {
        const val DAY = 86_400_000L
    }
}
